package com.fss.lab.consumer.messaging;

/**
 * Tên exchange/queue do consumer-service sở hữu (ADR-03).
 *
 * <p>Phase 1 chỉ định nghĩa tên. Việc declare (Declarables) và binding được triển khai
 * ở Phase 3 (cơ bản), Phase 6 (retry/DLX) và Phase 9 (TTL/priority/max-length/quorum).
 * Xem bảng thiết kế tại docs/ARCHITECTURE.md §5.</p>
 */
public final class TopologyNames {

    // Exchanges
    public static final String DIRECT_EXCHANGE = "lab.direct.exchange";
    public static final String FANOUT_EXCHANGE = "lab.fanout.exchange";
    public static final String TOPIC_EXCHANGE = "lab.topic.exchange";
    public static final String HEADERS_EXCHANGE = "lab.headers.exchange";
    public static final String RETRY_EXCHANGE = "lab.retry.exchange";
    public static final String DLX_EXCHANGE = "lab.dlx.exchange";
    /** Đích replay DLQ: direct, binding theo TÊN queue → replay chỉ vào đúng queue đã lỗi (không fan-out). */
    public static final String REPLAY_EXCHANGE = "lab.replay.exchange";

    // Queues
    public static final String ORDER_QUEUE = "lab.order.queue";
    public static final String PAYMENT_QUEUE = "lab.payment.queue";
    public static final String NOTIFICATION_QUEUE = "lab.notification.queue";
    public static final String AUDIT_QUEUE = "lab.audit.queue";
    /** Tiền tố retry queue theo tầng delay: lab.retry.queue.1 / .2 / .3 (đã chốt: 3 tầng TTL 1s/4s/16s). */
    public static final String RETRY_QUEUE_PREFIX = "lab.retry.queue.";
    public static final String DLQ_QUEUE = "lab.dlq.queue";
    /** Queue minh họa Spring AUTO ack / RabbitMQ autoAck (Spring NONE). */
    public static final String ACK_AUTO_QUEUE = "lab.ack.auto.queue";
    public static final String ACK_NONE_QUEUE = "lab.ack.none.queue";
    public static final String TTL_QUEUE = "lab.ttl.queue";
    public static final String PRIORITY_QUEUE = "lab.priority.queue";
    public static final String MAX_LENGTH_QUEUE = "lab.maxlength.queue";
    /** Queue non-durable (deprecated feature ở RabbitMQ 4.x, được permit trong rabbitmq.conf của lab). */
    public static final String TRANSIENT_QUEUE = "lab.transient.queue";
    public static final String AUTO_DELETE_QUEUE = "lab.auto-delete.queue";
    public static final String EXCLUSIVE_QUEUE = "lab.exclusive.queue";
    /** Queue có x-expires: tự bị xóa nếu không dùng trong 20s (Queue TTL, khác Message TTL). */
    public static final String QUEUE_TTL_QUEUE = "lab.queue-ttl.queue";
    /** overflow=reject-publish: đầy thì broker NACK publisher. */
    public static final String MAX_LENGTH_REJECT_QUEUE = "lab.maxlength.reject.queue";

    private TopologyNames() {
    }
}
