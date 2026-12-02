package com.fss.lab.consumer.application;

import static com.fss.lab.consumer.messaging.TopologyNames.*;

import com.rabbitmq.client.GetResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.support.DefaultMessagePropertiesConverter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Replay message từ DLQ về ĐÚNG queue đã làm nó chết.
 *
 * <ul>
 *   <li><b>Đích whitelist:</b> queue lấy từ {@code x-death} nhưng chỉ chấp nhận 4 queue nghiệp vụ; replay đi qua
 *       {@code lab.replay.exchange} (direct, binding theo tên queue) nên KHÔNG fan-out sang queue khác và không thể
 *       trỏ tới exchange tùy ý do header giả mạo.</li>
 *   <li><b>Không mất message:</b> {@code basic.get} không auto-ack; republish mandatory + CHỜ confirm và kiểm tra
 *       không bị return (unroutable); chỉ khi đó mới ACK khỏi DLQ. Lỗi/không rõ đích ⇒ giữ lại (nack requeue sau vòng lặp).</li>
 *   <li><b>Chỉ 1 replay tại một thời điểm</b> (409 nếu đang chạy) và tối đa {@value #MAX_PER_CALL} message/lần.</li>
 * </ul>
 * Header {@code x-death*}, {@code x-retry-count} bị xóa để message bắt đầu vòng đời mới.
 */
@Service
@ConditionalOnProperty(name = "lab.scenarios-enabled", havingValue = "true")
public class DlqReplayService {

    private static final Logger log = LoggerFactory.getLogger(DlqReplayService.class);
    public static final int MAX_PER_CALL = 200;
    private static final Set<String> REPLAYABLE = Set.of(ORDER_QUEUE, PAYMENT_QUEUE, NOTIFICATION_QUEUE, AUDIT_QUEUE);
    private static final List<String> SCENARIO_HEADERS = List.of("x-test-scenario", "x-process-ms", "x-fail-times");
    private static final long CONFIRM_WAIT_SEC = 5;

    public record Result(int replayed, int failed, int skippedNoOrigin) {
    }

    private final RabbitTemplate template;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final DefaultMessagePropertiesConverter propsConverter = new DefaultMessagePropertiesConverter();

    public DlqReplayService(RabbitTemplate template) {
        this.template = template;
    }

    /**
     * @param max           số message tối đa (bị chặn ở {@value #MAX_PER_CALL})
     * @param stripScenario true: bỏ header x-test-scenario... (mô phỏng "đã sửa nguyên nhân lỗi" trước khi replay)
     */
    public Result replay(int max, boolean stripScenario) {
        if (!running.compareAndSet(false, true)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Đang có một replay chạy");
        }
        try {
            int limit = Math.max(1, Math.min(max, MAX_PER_CALL));
            return template.execute(channel -> {
                int ok = 0;
                int failed = 0;
                int noOrigin = 0;
                // Giữ unacked tới hết vòng lặp rồi mới trả lại (requeue ngay sẽ bị basicGet lại chính nó)
                List<Long> toRequeue = new ArrayList<>();
                for (int i = 0; i < limit; i++) {
                    GetResponse r = channel.basicGet(DLQ_QUEUE, false);
                    if (r == null) {
                        break;
                    }
                    long tag = r.getEnvelope().getDeliveryTag();
                    try {
                        MessageProperties props = propsConverter.toMessageProperties(r.getProps(), r.getEnvelope(), "UTF-8");
                        String target = targetQueue(props.getHeaders());
                        if (target == null) {
                            noOrigin++;
                            toRequeue.add(tag);
                            continue;
                        }
                        props.getHeaders().keySet().removeIf(k -> k.startsWith("x-death") || k.startsWith("x-first-death")
                                || k.startsWith("x-last-death") || k.equals("x-retry-count") || k.equals("x-original-routing-key"));
                        if (stripScenario) {
                            SCENARIO_HEADERS.forEach(props.getHeaders()::remove);
                        }
                        props.setExpiration(null);
                        Message msg = MessageBuilder.withBody(r.getBody()).andProperties(props).build();
                        CorrelationData correlation = new CorrelationData(String.valueOf(props.getMessageId()));
                        template.send(REPLAY_EXCHANGE, target, msg, correlation);
                        CorrelationData.Confirm confirm = correlation.getFuture().get(CONFIRM_WAIT_SEC, TimeUnit.SECONDS);
                        if (!confirm.isAck() || correlation.getReturned() != null) {
                            throw new IllegalStateException("không được confirm hoặc bị trả lại (unroutable)");
                        }
                        channel.basicAck(tag, false);   // an toàn: broker đã nhận và có queue đích
                        ok++;
                    } catch (Exception e) {
                        if (e instanceof InterruptedException) {
                            Thread.currentThread().interrupt();
                        }
                        log.error("Replay thất bại, trả lại DLQ: {}", e.toString());
                        toRequeue.add(tag);
                        failed++;
                    }
                }
                for (long t : toRequeue) {
                    if (channel.isOpen()) {
                        channel.basicNack(t, false, true);
                    }
                }
                log.info("DLQ replay: ok={} failed={} noOrigin={}", ok, failed, noOrigin);
                return new Result(ok, failed, noOrigin);
            });
        } finally {
            running.set(false);
        }
    }

    /**
     * Queue nghiệp vụ gần nhất đã làm message chết, từ {@code x-death} (RabbitMQ đặt entry MỚI NHẤT lên đầu).
     * Chỉ trả queue thuộc whitelist; retry queue/dlq/queue lạ bị bỏ qua. null = không rõ đích → giữ lại trong DLQ.
     */
    private static String targetQueue(Map<String, Object> headers) {
        if (!(headers.get("x-death") instanceof List<?> deaths)) {
            return null;
        }
        for (Object d : deaths) {
            if (d instanceof Map<?, ?> m && m.get("queue") != null) {
                String q = m.get("queue").toString();
                if (REPLAYABLE.contains(q)) {
                    return q;
                }
            }
        }
        return null;
    }
}
