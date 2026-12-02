package com.fss.lab.consumer.messaging;

/**
 * Chính sách retry (ADR-06): 3 tầng, backoff mũ 1s → 4s → 16s (x4).
 * Mỗi tầng là 1 queue riêng với x-message-ttl cố định: RabbitMQ chỉ expire message ở ĐẦU queue,
 * nên trộn TTL khác nhau trong 1 queue sẽ làm message 16s chặn message 1s phía sau.
 */
public final class RetryPolicy {

    public static final int MAX_RETRIES = 3;
    public static final long[] DELAYS_MS = {1_000, 4_000, 16_000};
    public static final String H_RETRY_COUNT = "x-retry-count";
    public static final String H_ORIGINAL_ROUTING_KEY = "x-original-routing-key";

    /** Routing key tới retry queue của lần retry thứ attempt (1-based). */
    public static String routingKey(int attempt) {
        return "retry." + attempt;
    }

    public static String queueName(int attempt) {
        return TopologyNames.RETRY_QUEUE_PREFIX + attempt;
    }

    public static long delayMs(int attempt) {
        return DELAYS_MS[attempt - 1];
    }

    private RetryPolicy() {
    }
}
