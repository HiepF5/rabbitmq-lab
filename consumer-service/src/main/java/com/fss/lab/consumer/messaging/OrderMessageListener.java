package com.fss.lab.consumer.messaging;

import static com.fss.lab.consumer.messaging.TopologyNames.ORDER_QUEUE;

import com.fss.lab.consumer.application.FailCounter;
import com.fss.lab.consumer.application.IdempotentProcessor;
import com.fss.lab.consumer.application.OrderProcessingService;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import com.fss.lab.consumer.application.ScenarioDirective;
import com.rabbitmq.client.Channel;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

/**
 * MANUAL ACK cho lab.order.queue. Prefetch/concurrency lấy từ lab.consumer.order.* (ListenerFactoryConfig).
 * Phase 6 bổ sung retry/DLQ; Phase 7 bổ sung idempotency.
 */
@Component
public class OrderMessageListener {

    private static final Logger log = LoggerFactory.getLogger(OrderMessageListener.class);

    private final MessageRecorder recorder;
    private final ScenarioDirective directive;
    private final FailCounter failCounter;
    private final RetryPublisher retryPublisher;
    private final OrderProcessingService orderProcessing;

    /** Tên consumer — nửa sau của khóa idempotency (message_id, consumer). */
    public static final String CONSUMER_NAME = "order-listener";

    public OrderMessageListener(MessageRecorder recorder, ScenarioDirective directive, FailCounter failCounter,
                                RetryPublisher retryPublisher, OrderProcessingService orderProcessing) {
        this.recorder = recorder;
        this.directive = directive;
        this.failCounter = failCounter;
        this.retryPublisher = retryPublisher;
        this.orderProcessing = orderProcessing;
    }

    @RabbitListener(id = "order-listener", queues = ORDER_QUEUE, containerFactory = "manualAckFactory")
    public void onOrder(@Payload MessageEnvelope env, Message raw, Channel channel) throws IOException {
        long tag = raw.getMessageProperties().getDeliveryTag();
        String id = raw.getMessageProperties().getMessageId();
        var d = directive.from(raw.getMessageProperties().getHeaders());
        try (MdcScope mdc = new MdcScope(raw)) {
            if (id == null || id.isBlank() || id.length() > 64) {
                // Không có khóa idempotency hợp lệ → không thể xử lý an toàn → DLQ (không requeue)
                channel.basicNack(tag, false, false);
                recorder.record(env, raw, "DLQ_INVALID_MESSAGE_ID");
                log.error("Message thiếu/không hợp lệ messageId → DLQ");
                return;
            }
            if (d.processMs() > 0) {
                try {
                    Thread.sleep(d.processMs());   // chỉ khi lab.scenarios-enabled (ADR-16)
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    channel.basicNack(tag, false, true);
                    recorder.record(env, raw, "NACK_REQUEUE(interrupted)");
                    return;
                }
            }
            int hit = failCounter.hit(id);
            boolean failNow = hit <= d.failTimes();
            String action;
            try {
            switch (d.scenario()) {
                case NACK_REQUEUE -> {
                    if (failNow) {
                        channel.basicNack(tag, false, true);
                        action = "NACK_REQUEUE";
                    } else {
                        action = finish(raw, channel, tag, id);
                    }
                }
                case REJECT_REQUEUE -> {
                    if (failNow) {
                        channel.basicReject(tag, true);
                        action = "REJECT_REQUEUE";
                    } else {
                        action = finish(raw, channel, tag, id);
                    }
                }
                case NACK_DROP -> {
                    channel.basicNack(tag, false, false);
                    failCounter.forget(id);
                    action = "NACK_DROP";
                }
                case REJECT_DROP -> {
                    channel.basicReject(tag, false);
                    failCounter.forget(id);
                    action = "REJECT_DROP";
                }
                case FAIL -> action = failNow ? onFailure(raw, channel, tag, id, false) : finish(raw, channel, tag, id);
                case POISON -> action = onFailure(raw, channel, tag, id, true);
                case PROCESS_NO_ACK -> action = failNow ? processWithoutAck(id) : finish(raw, channel, tag, id);
                case CRASH -> {
                    // marker bền vững trong DB: chỉ crash ở lần đầu, kể cả khi cờ redelivered không đáng tin
                    if (orderProcessing.firstTime(id, "crash-marker")) {
                        crash("trước khi xử lý");
                    }
                    action = finish(raw, channel, tag, id);
                }
                case CRASH_AFTER_COMMIT -> {
                    // Crash chỉ khi lần xử lý này là lần đầu (kết quả từ DB, không dựa vào cờ redelivered)
                    if (orderProcessing.process(id, CONSUMER_NAME) == IdempotentProcessor.Outcome.PROCESSED) {
                        crash("sau COMMIT, trước ACK");
                    }
                    action = finish(raw, channel, tag, id);
                }
                case NO_ACK -> action = "NO_ACK";   // cố ý để unacked
                default -> action = finish(raw, channel, tag, id);
            }
            } catch (DataAccessException | TransactionException e) {
                // lỗi DB ở bất kỳ nhánh nào: không để message kẹt unacked → vào luồng retry/backoff
                log.error("Lỗi DB khi xử lý: {}", e.getClass().getSimpleName());
                action = onFailure(raw, channel, tag, id, false);
            }
            mdc.ack(action);
            recorder.record(env, raw, action);
            log.info("Processed scenario={} action={} redelivered={}", d.scenario(), action,
                    raw.getMessageProperties().getRedelivered());
        }
    }

    /**
     * Xử lý lỗi: poison → DLQ ngay; lỗi tạm thời → republish retry queue (confirm trước, ACK sau);
     * hết số lần retry → DLQ. DLQ = basicNack(requeue=false) để broker dead-letter (có header x-death).
     */
    private String onFailure(Message raw, Channel channel, long tag, String id, boolean permanent) throws IOException {
        int count = retryCount(raw);
        if (permanent) {
            channel.basicNack(tag, false, false);
            failCounter.forget(id);
            log.error("Poison message → DLQ (không retry)");
            return "DLQ_POISON";
        }
        if (count >= RetryPolicy.MAX_RETRIES) {
            channel.basicNack(tag, false, false);
            failCounter.forget(id);
            log.error("Hết {} lần retry → DLQ", RetryPolicy.MAX_RETRIES);
            return "DLQ_EXHAUSTED";
        }
        int attempt = count + 1;
        if (retryPublisher.publishRetry(raw, attempt)) {
            channel.basicAck(tag, false);   // retry đã được broker confirm → an toàn để ACK bản gốc
            log.warn("Lỗi tạm thời → retry #{} sau {}ms", attempt, RetryPolicy.delayMs(attempt));
            return "RETRY_SCHEDULED_" + attempt;
        }
        channel.basicNack(tag, false, true);   // không republish được → giữ message trong queue, không mất
        return "NACK_REQUEUE(retry-publish-failed)";
    }

    private static int retryCount(Message raw) {
        Object v = raw.getMessageProperties().getHeaders().get(RetryPolicy.H_RETRY_COUNT);
        return v instanceof Number n ? n.intValue() : 0;
    }

    /**
     * Thành công nghiệp vụ: ghi processed_message + hiệu ứng nghiệp vụ trong 1 DB transaction, COMMIT, rồi mới ACK.
     * Trùng messageId → bỏ qua nghiệp vụ nhưng vẫn ACK. Lỗi DB → coi là lỗi tạm thời, đi vào luồng retry.
     */
    private String finish(Message raw, Channel channel, long tag, String id) throws IOException {
        try {
            var outcome = orderProcessing.process(id, CONSUMER_NAME);
            channel.basicAck(tag, false);
            failCounter.forget(id);
            return outcome == IdempotentProcessor.Outcome.DUPLICATE ? "ACK_DUPLICATE_SKIPPED" : "ACK";
        } catch (DataAccessException | TransactionException e) {
            log.error("Lỗi DB khi xử lý: {}", e.getClass().getSimpleName());
            return onFailure(raw, channel, tag, id, false);
        }
    }

    /**
     * Mô phỏng process chết đột ngột (kill -9): halt() bỏ qua shutdown hook nên không có ACK/đóng channel êm.
     * Chỉ chạy khi lab.scenarios-enabled=true (ScenarioDirective). Docker restart policy tự dựng lại container.
     */
    private static void crash(String when) {
        log.error("CRASH có chủ đích ({}) — Runtime.halt(137)", when);
        try {
            Thread.sleep(300);   // cho log kịp flush
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        Runtime.getRuntime().halt(137);
    }

    /** Xử lý + COMMIT nhưng cố ý KHÔNG ACK — mô phỏng crash giữa "commit" và "ACK". */
    private String processWithoutAck(String id) {
        orderProcessing.process(id, CONSUMER_NAME);
        return "PROCESSED_NO_ACK";
    }
}
