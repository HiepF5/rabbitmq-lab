package com.fss.lab.producer.messaging;

import java.util.Date;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * Tầng messaging: đóng gói AMQP properties và gắn confirm/return callback.
 * <pre>
 * mandatory=true + publisher-returns : không có queue khớp → broker basic.return TRƯỚC khi ack
 * publisher-confirm-type=correlated  : broker ack/nack từng message theo CorrelationData(id = messageId)
 * </pre>
 */
@Component
public class MessagePublisher {

    private static final Logger log = LoggerFactory.getLogger(MessagePublisher.class);

    private final RabbitTemplate rabbitTemplate;
    private final PublishTracker tracker;

    /** Header điều khiển consumer (fault injection): chỉ được chuyển tiếp khi lab.scenarios-enabled=true. */
    private static final java.util.Set<String> SCENARIO_HEADERS = java.util.Set.of("x-test-scenario", "x-process-ms", "x-fail-times");
    /** Header nội bộ của consumer: không bao giờ nhận từ client (chống giả mạo số lần retry). */
    private static final java.util.Set<String> INTERNAL_HEADERS = java.util.Set.of("x-retry-count", "x-original-routing-key");

    private final boolean scenariosEnabled;

    public MessagePublisher(RabbitTemplate rabbitTemplate, PublishTracker tracker,
                            @org.springframework.beans.factory.annotation.Value("${lab.scenarios-enabled:false}") boolean scenariosEnabled) {
        this.scenariosEnabled = scenariosEnabled;
        this.rabbitTemplate = rabbitTemplate;
        this.tracker = tracker;
        rabbitTemplate.setConfirmCallback(this::onConfirm);
        rabbitTemplate.setReturnsCallback(this::onReturn);
    }

    /** Gửi bất đồng bộ; kết quả cuối cùng qua {@link PublishTracker} hoặc {@code CorrelationData#getFuture()}. */
    public CorrelationData send(String exchange, String routingKey, MessageEnvelope envelope,
                                Map<String, String> headers, boolean persistent,
                                Long expirationMs, Integer priority) {
        CorrelationData correlation = new CorrelationData(envelope.messageId());
        tracker.register(envelope.messageId(), exchange, routingKey);
        try {
            rabbitTemplate.convertAndSend(exchange, routingKey, envelope, message -> {
                MessageProperties p = message.getMessageProperties();
                p.setMessageId(envelope.messageId());
                p.setCorrelationId(envelope.correlationId());
                // PERSISTENT: ghi đĩa. Chỉ sống qua restart nếu queue cũng durable.
                p.setDeliveryMode(persistent ? MessageDeliveryMode.PERSISTENT : MessageDeliveryMode.NON_PERSISTENT);
                p.setTimestamp(Date.from(envelope.occurredAt()));
                p.setType(envelope.type());
                if (expirationMs != null) {
                    p.setExpiration(String.valueOf(expirationMs));   // per-message TTL
                }
                if (priority != null) {
                    p.setPriority(priority);
                }
                if (headers != null) {
                    headers.forEach((k, v) -> {
                        String key = k.toLowerCase(java.util.Locale.ROOT);
                        if (INTERNAL_HEADERS.contains(key) || key.startsWith("x-death") || key.startsWith("x-first-death") || key.startsWith("x-last-death")
                                || (SCENARIO_HEADERS.contains(key) && !scenariosEnabled)) {
                            return;   // bỏ qua âm thầm
                        }
                        p.setHeader(k, v);
                    });
                }
                return message;
            }, correlation);
        } catch (RuntimeException e) {
            // Không gửi được (mất kết nối, broker down) → không có confirm nào sẽ tới
            tracker.onConfirm(envelope.messageId(), false, e.getClass().getSimpleName() + ": " + e.getMessage());
            throw e;
        }
        return correlation;
    }

    private void onConfirm(CorrelationData correlation, boolean ack, String cause) {
        if (correlation == null) {
            return;
        }
        tracker.onConfirm(correlation.getId(), ack, cause);
        if (!ack) {
            log.warn("Publisher NACK id={} cause={}", correlation.getId(), cause);
        }
    }

    private void onReturn(ReturnedMessage returned) {
        String id = returned.getMessage().getMessageProperties().getMessageId();
        tracker.onReturned(id, returned.getReplyCode(), returned.getReplyText());
        log.warn("Unroutable id={} exchange={} routingKey={} reply={} {}", id, returned.getExchange(),
                returned.getRoutingKey(), returned.getReplyCode(), returned.getReplyText());
    }
}
