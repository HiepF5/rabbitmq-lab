package com.fss.lab.producer.messaging;

import java.time.Instant;
import java.util.Map;

/** Message contract JSON (khớp với consumer-service; ADR-02: không dùng thư viện chung). */
public record MessageEnvelope(
        String messageId,
        String correlationId,
        String type,
        Instant occurredAt,
        Map<String, Object> payload) {
}
