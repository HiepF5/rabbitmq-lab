package com.fss.lab.consumer.messaging;

import java.time.Instant;
import java.util.Map;

/**
 * Message contract JSON giữa producer và consumer (ADR-02: không dùng thư viện chung).
 * messageId/correlationId cũng nằm trong AMQP properties; bản trong body để tiện debug.
 */
public record MessageEnvelope(
        String messageId,
        String correlationId,
        String type,
        Instant occurredAt,
        Map<String, Object> payload) {
}
