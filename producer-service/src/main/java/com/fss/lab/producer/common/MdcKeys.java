package com.fss.lab.producer.common;

/**
 * Khóa MDC dùng chung cho mọi log message (xem logback-spring.xml).
 * Giá trị được gán từ Phase 3 khi publish/consume.
 */
public final class MdcKeys {

    public static final String MESSAGE_ID = "messageId";
    public static final String CORRELATION_ID = "correlationId";
    public static final String EXCHANGE = "exchange";
    public static final String ROUTING_KEY = "routingKey";
    public static final String QUEUE = "queue";
    public static final String RETRY_COUNT = "retryCount";
    public static final String CONSUMER = "consumer";
    public static final String DURATION_MS = "durationMs";
    public static final String ACK_STATUS = "ackStatus";

    private MdcKeys() {
    }
}
