package com.fss.lab.producer.application;

import com.fss.lab.producer.api.dto.BatchPublishRequest;
import com.fss.lab.producer.api.dto.BatchPublishResponse;
import com.fss.lab.producer.api.dto.PublishRequest;
import com.fss.lab.producer.api.dto.PublishResponse;
import com.fss.lab.producer.common.MdcKeys;
import com.fss.lab.producer.messaging.ExchangeNames;
import com.fss.lab.producer.messaging.MessageEnvelope;
import com.fss.lab.producer.messaging.MessagePublisher;
import com.fss.lab.producer.messaging.PublishState;
import com.fss.lab.producer.messaging.PublishTracker;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Tầng nghiệp vụ: dựng envelope + định danh message, ủy thác gửi cho tầng messaging, chờ confirm khi được yêu cầu. */
@Service
public class PublishService {

    private static final Logger log = LoggerFactory.getLogger(PublishService.class);

    private final MessagePublisher publisher;
    private final PublishTracker tracker;
    private final long confirmWaitMs;
    private final long batchWaitMs;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper;
    private static final int MAX_PAYLOAD_BYTES = 64 * 1024;
    private static final long MAX_BATCH_BYTES = 16L * 1024 * 1024;
    private final int maxConcurrentBatches;
    private final java.util.concurrent.Semaphore batchPermits;

    public PublishService(MessagePublisher publisher, PublishTracker tracker,
                          @Value("${lab.publish.confirm-wait-ms:5000}") long confirmWaitMs,
                          @Value("${lab.publish.batch-wait-ms:60000}") long batchWaitMs,
                          com.fasterxml.jackson.databind.ObjectMapper mapper,
                          @Value("${lab.publish.max-concurrent-batches:2}") int maxConcurrentBatches) {
        this.maxConcurrentBatches = Math.max(1, maxConcurrentBatches);
        this.batchPermits = new java.util.concurrent.Semaphore(this.maxConcurrentBatches);
        this.mapper = mapper;
        this.publisher = publisher;
        this.tracker = tracker;
        this.confirmWaitMs = confirmWaitMs;
        this.batchWaitMs = batchWaitMs;
    }

    public PublishResponse publish(String exchange, PublishRequest req, boolean waitConfirm) {
        checkPayloadSize(req.payload());
        String messageId = req.messageId() != null ? req.messageId() : UUID.randomUUID().toString();
        String correlationId = currentCorrelationId();
        String routingKey = req.routingKey() == null ? "" : req.routingKey();
        MessageEnvelope envelope = new MessageEnvelope(messageId, correlationId, req.type(), Instant.now(),
                req.payload() == null ? Map.of() : req.payload());

        MDC.put(MdcKeys.MESSAGE_ID, messageId);
        MDC.put(MdcKeys.EXCHANGE, exchange);
        MDC.put(MdcKeys.ROUTING_KEY, routingKey);
        try {
            CorrelationData c = publisher.send(exchange, routingKey, envelope, req.headers(), req.persistentOrDefault(), req.expirationMs(), req.priority());
            if (!waitConfirm) {
                log.info("Published (async) type={}", req.type());
                return new PublishResponse(messageId, correlationId, exchange, routingKey, PublishState.PENDING, null);
            }
            PublishState state = awaitConfirm(c);
            String detail = tracker.find(messageId).map(PublishTracker.Status::detail).orElse(null);
            if (state == PublishState.UNROUTABLE && detail == null && c.getReturned() != null) {
                detail = "basic.return " + c.getReturned().getReplyCode() + " " + c.getReturned().getReplyText();
            }
            log.info("Published type={} state={}", req.type(), state);
            return new PublishResponse(messageId, correlationId, exchange, routingKey, state, detail);
        } finally {
            MDC.remove(MdcKeys.MESSAGE_ID);
            MDC.remove(MdcKeys.EXCHANGE);
            MDC.remove(MdcKeys.ROUTING_KEY);
        }
    }

    /** Batch: gửi toàn bộ rồi chờ confirm của tất cả. Dùng cho test throughput và hành vi confirm hàng loạt. */
    /** Giới hạn số batch chạy đồng thời (mỗi batch giữ 1 thread HTTP tới 60s): quá giới hạn ⇒ HTTP 429. */
    public BatchPublishResponse publishBatch(BatchPublishRequest req) {
        if (!batchPermits.tryAcquire()) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.TOO_MANY_REQUESTS, "quá nhiều batch đồng thời (tối đa " + maxConcurrentBatches + ")");
        }
        try {
            return doPublishBatch(req);
        } finally {
            batchPermits.release();
        }
    }

    private BatchPublishResponse doPublishBatch(BatchPublishRequest req) {
        long totalBytes = (long) checkPayloadSize(req.payload()) * req.count();
        if (totalBytes > MAX_BATCH_BYTES) {   // count x payload: chặn đẩy GB vào broker (RAM 1g)
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE, "batch tối đa " + MAX_BATCH_BYTES + " byte tổng");
        }
        String exchange = switch (req.exchange()) {
            case DIRECT -> ExchangeNames.DIRECT;
            case FANOUT -> ExchangeNames.FANOUT;
            case TOPIC -> ExchangeNames.TOPIC;
            case HEADERS -> ExchangeNames.HEADERS;
        };
        String routingKey = req.routingKey() == null ? "" : req.routingKey();
        String type = req.type() == null || req.type().isBlank() ? "BATCH" : req.type();
        String correlationId = currentCorrelationId();

        List<CompletableFuture<CorrelationData.Confirm>> futures = new ArrayList<>(req.count());
        List<String> ids = new ArrayList<>(req.count());
        List<CorrelationData> corrs = new ArrayList<>(req.count());
        long start = System.nanoTime();
        int sent = 0;
        try {
            for (int i = 1; i <= req.count(); i++) {
                Map<String, Object> payload = new HashMap<>(req.payload() == null ? Map.of() : req.payload());
                payload.put("seq", i);
                String id = UUID.randomUUID().toString();
                MessageEnvelope env = new MessageEnvelope(id, correlationId, type, Instant.now(), payload);
                CorrelationData c = publisher.send(exchange, routingKey, env, req.headers(), req.persistentOrDefault(), req.expirationMs(), req.priority());
                futures.add(c.getFuture());
                corrs.add(c);
                ids.add(id);
                sent++;
            }
        } finally {
            // nếu giữa chừng mất kết nối, các message đã gửi vẫn được chờ confirm; exception tiếp tục ném lên
            long sendMillis = (System.nanoTime() - start) / 1_000_000;
            if (sent < req.count()) {
                log.warn("Batch dừng giữa chừng sent={}/{} sau {}ms", sent, req.count(), sendMillis);
            }
        }
        long sendMillis = (System.nanoTime() - start) / 1_000_000;
        try {
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).get(batchWaitMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            ids.forEach(id -> tracker.markTimeout(id, Duration.ofMillis(batchWaitMs)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException ignored) {
            // trạng thái từng message đã ghi trong tracker
        }
        long totalMillis = (System.nanoTime() - start) / 1_000_000;

        Map<PublishState, Long> states = new EnumMap<>(PublishState.class);
        for (PublishState s : PublishState.values()) {
            states.put(s, 0L);
        }
        // Trạng thái lấy từ chính kết quả confirm (future + returned), KHÔNG đọc tracker: callback cập nhật tracker
        // có thể chạy trễ hơn thời điểm future hoàn tất → thống kê từng bỏ sót message cuối (PENDING).
        for (CorrelationData c : corrs) {
            states.merge(finalState(c), 1L, Long::sum);
        }
        double rate = totalMillis == 0 ? sent : sent * 1000.0 / totalMillis;
        log.info("Batch exchange={} rk={} requested={} sent={} states={} totalMs={}", exchange, routingKey,
                req.count(), sent, states, totalMillis);
        return new BatchPublishResponse(req.count(), sent, states, sendMillis, totalMillis,
                Math.round(rate * 10) / 10.0, ids.isEmpty() ? null : ids.get(0));
    }

    private PublishState awaitConfirm(CorrelationData c) {
        String id = c.getId();
        try {
            CorrelationData.Confirm confirm = c.getFuture().get(confirmWaitMs, TimeUnit.MILLISECONDS);
            if (c.getReturned() != null) {
                return PublishState.UNROUTABLE;
            }
            return confirm.isAck() ? PublishState.CONFIRMED : PublishState.NACKED;
        } catch (TimeoutException e) {
            tracker.markTimeout(id, Duration.ofMillis(confirmWaitMs));
            return PublishState.TIMEOUT;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return PublishState.TIMEOUT;
        } catch (ExecutionException e) {
            return PublishState.NACKED;
        }
    }

    /** Giới hạn kích thước payload (chống OOM/DoS: consumer giữ lịch sử trong bộ nhớ, batch nhân bản tới 10 000 lần). */
    /** Trạng thái cuối của 1 message suy ra từ CorrelationData (không phụ thuộc thời điểm callback cập nhật tracker). */
    private static PublishState finalState(CorrelationData c) {
        CorrelationData.Confirm confirm = c.getFuture().getNow(null);
        if (confirm == null) {
            return PublishState.TIMEOUT;
        }
        if (c.getReturned() != null) {
            return PublishState.UNROUTABLE;
        }
        return confirm.isAck() ? PublishState.CONFIRMED : PublishState.NACKED;
    }

    private int checkPayloadSize(Map<String, Object> payload) {
        if (payload == null) {
            return 0;
        }
        try {
            int n = mapper.writeValueAsBytes(payload).length;
            if (n > MAX_PAYLOAD_BYTES) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE, "payload tối đa " + MAX_PAYLOAD_BYTES + " byte");
            }
            return n;
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "payload không hợp lệ");
        }
    }

    private static String currentCorrelationId() {
        String cid = MDC.get(MdcKeys.CORRELATION_ID);
        return cid != null ? cid : UUID.randomUUID().toString();
    }
}
