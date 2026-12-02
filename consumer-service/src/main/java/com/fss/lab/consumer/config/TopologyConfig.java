package com.fss.lab.consumer.config;

import static com.fss.lab.consumer.messaging.TopologyNames.*;

import com.fss.lab.consumer.messaging.RetryPolicy;
import java.util.Map;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.FanoutExchange;
import org.springframework.amqp.core.HeadersExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Consumer là owner của topology (ADR-03). RabbitAdmin (Spring Boot) declare lại mỗi khi
 * connection được tạo/khôi phục — nên topology tự phục hồi sau khi broker restart.
 * Phase 3: 4 loại exchange + 4 queue cơ bản. Retry/DLQ (Phase 6), TTL/priority... (Phase 9) bổ sung sau.
 */
@Configuration
public class TopologyConfig {

    public static final String DLQ_ROUTING_KEY = "lab.dlq";

    @Bean
    public Declarables labTopology() {
        DirectExchange direct = ExchangeBuilder.directExchange(DIRECT_EXCHANGE).durable(true).build();
        FanoutExchange fanout = ExchangeBuilder.fanoutExchange(FANOUT_EXCHANGE).durable(true).build();
        TopicExchange topic = ExchangeBuilder.topicExchange(TOPIC_EXCHANGE).durable(true).build();
        HeadersExchange headers = ExchangeBuilder.headersExchange(HEADERS_EXCHANGE).durable(true).build();

        // order: classic durable, dead-letter sang DLX (DLQ được khai báo ở Phase 6)
        Queue order = QueueBuilder.durable(ORDER_QUEUE)
                .deadLetterExchange(DLX_EXCHANGE).deadLetterRoutingKey(DLQ_ROUTING_KEY).build();
        // payment: quorum queue — replicated, hỗ trợ x-delivery-limit chống poison message lặp vô hạn
        Queue payment = QueueBuilder.durable(PAYMENT_QUEUE).quorum().deliveryLimit(5)
                .deadLetterExchange(DLX_EXCHANGE).deadLetterRoutingKey(DLQ_ROUTING_KEY).build();
        Queue notification = QueueBuilder.durable(NOTIFICATION_QUEUE)
                .deadLetterExchange(DLX_EXCHANGE).deadLetterRoutingKey(DLQ_ROUTING_KEY).build();
        Queue audit = QueueBuilder.durable(AUDIT_QUEUE)
                .deadLetterExchange(DLX_EXCHANGE).deadLetterRoutingKey(DLQ_ROUTING_KEY).build();
        Queue ackAuto = QueueBuilder.durable(ACK_AUTO_QUEUE).build();
        Queue ackNone = QueueBuilder.durable(ACK_NONE_QUEUE).build();

        // DLX + DLQ: đích dead-letter cuối cùng (broker-side, có header x-death)
        DirectExchange dlx = ExchangeBuilder.directExchange(DLX_EXCHANGE).durable(true).build();
        Queue dlq = QueueBuilder.durable(DLQ_QUEUE).build();

        // Retry: republish → lab.retry.exchange (retry.N) → retry queue N (TTL) → hết hạn dead-letter về
        // lab.direct.exchange với key "order" → quay lại lab.order.queue. (Retry chỉ áp dụng cho order queue.)
        DirectExchange retryEx = ExchangeBuilder.directExchange(RETRY_EXCHANGE).durable(true).build();
        java.util.List<Declarable> retry = new java.util.ArrayList<>();
        retry.add(retryEx);
        for (int n = 1; n <= RetryPolicy.MAX_RETRIES; n++) {
            Queue rq = QueueBuilder.durable(RetryPolicy.queueName(n))
                    .ttl((int) RetryPolicy.delayMs(n))
                    .deadLetterExchange(DIRECT_EXCHANGE).deadLetterRoutingKey("order").build();
            retry.add(rq);
            retry.add(BindingBuilder.bind(rq).to(retryEx).with(RetryPolicy.routingKey(n)));
        }

        java.util.List<Declarable> all = new java.util.ArrayList<>(java.util.List.of(
                (Declarable) direct, fanout, topic, headers, dlx,
                order, payment, notification, audit, ackAuto, ackNone, dlq,
                BindingBuilder.bind(dlq).to(dlx).with(DLQ_ROUTING_KEY),
                BindingBuilder.bind(ackAuto).to(direct).with("ack.auto"),
                BindingBuilder.bind(ackNone).to(direct).with("ack.none"),
                // direct: khớp chính xác routing key
                BindingBuilder.bind(order).to(direct).with("order"),
                BindingBuilder.bind(payment).to(direct).with("payment"),
                // fanout: bỏ qua routing key, mọi queue bind đều nhận
                BindingBuilder.bind(notification).to(fanout),
                BindingBuilder.bind(audit).to(fanout),
                // topic: * = đúng 1 từ, # = 0..n từ
                BindingBuilder.bind(notification).to(topic).with("order.*.created"),
                BindingBuilder.bind(audit).to(topic).with("#.audit"),
                BindingBuilder.bind(order).to(topic).with("order.#"),
                // headers: x-match=all (mọi header phải khớp) / any (khớp 1 là đủ)
                headersAll(order, headers, Map.of("type", "order", "region", "vn")),
                headersAny(notification, headers, Map.of("vip", "true", "channel", "sms"))));
        all.addAll(retry);
        DirectExchange replayEx = ExchangeBuilder.directExchange(REPLAY_EXCHANGE).durable(true).build();
        all.add(replayEx);
        for (Queue q : java.util.List.of(order, payment, notification, audit)) {
            all.add(BindingBuilder.bind(q).to(replayEx).with(q.getName()));
        }
        all.addAll(propertyQueues(direct));
        return new Declarables(all);
    }

    /** Phase 9: các queue minh họa thuộc tính (TTL, priority, max-length, durable/transient/auto-delete/exclusive). */
    private static java.util.List<Declarable> propertyQueues(DirectExchange direct) {
        // Message TTL 5s; hết hạn → dead-letter sang DLX → DLQ (reason=expired). Không có consumer.
        Queue ttl = QueueBuilder.durable(TTL_QUEUE).ttl(5_000)
                .deadLetterExchange(DLX_EXCHANGE).deadLetterRoutingKey(DLQ_ROUTING_KEY).build();
        // Queue TTL: queue tự biến mất sau 20s không có consumer/không được redeclare.
        Queue queueTtl = QueueBuilder.durable(QUEUE_TTL_QUEUE).expires(20_000).build();
        // Priority: 0..10, message ưu tiên cao được giao trước
        Queue priority = QueueBuilder.durable(PRIORITY_QUEUE).maxPriority(10).build();
        // Max length 5, drop-head (mặc định): đầy thì bỏ message CŨ NHẤT → dead-letter sang DLX (reason=maxlen)
        Queue maxLen = QueueBuilder.durable(MAX_LENGTH_QUEUE).maxLength(5)
                .deadLetterExchange(DLX_EXCHANGE).deadLetterRoutingKey(DLQ_ROUTING_KEY).build();
        // Max length 5, reject-publish: đầy thì từ chối message MỚI → publisher nhận NACK
        Queue maxLenReject = QueueBuilder.durable(MAX_LENGTH_REJECT_QUEUE).maxLength(5)
                .overflow(QueueBuilder.Overflow.rejectPublish).build();
        // Non-durable: biến mất khi broker restart (kể cả message persistent trong đó)
        Queue transientQ = QueueBuilder.nonDurable(TRANSIENT_QUEUE).build();
        // Auto-delete: broker xóa queue khi consumer cuối cùng hủy đăng ký
        Queue autoDelete = QueueBuilder.nonDurable(AUTO_DELETE_QUEUE).autoDelete().build();
        // Exclusive: chỉ connection tạo ra nó dùng được; bị xóa khi connection đóng
        Queue exclusive = QueueBuilder.nonDurable(EXCLUSIVE_QUEUE).exclusive().build();

        return java.util.List.of(
                ttl, queueTtl, priority, maxLen, maxLenReject, transientQ, autoDelete, exclusive,
                BindingBuilder.bind(ttl).to(direct).with("ttl"),
                BindingBuilder.bind(queueTtl).to(direct).with("queue-ttl"),
                BindingBuilder.bind(priority).to(direct).with("priority"),
                BindingBuilder.bind(maxLen).to(direct).with("maxlen"),
                BindingBuilder.bind(maxLenReject).to(direct).with("maxlen.reject"),
                BindingBuilder.bind(transientQ).to(direct).with("transient"),
                BindingBuilder.bind(autoDelete).to(direct).with("auto-delete"),
                BindingBuilder.bind(exclusive).to(direct).with("exclusive"));
    }

    private static Binding headersAll(Queue q, HeadersExchange ex, Map<String, Object> m) {
        return BindingBuilder.bind(q).to(ex).whereAll(m).match();
    }

    private static Binding headersAny(Queue q, HeadersExchange ex, Map<String, Object> m) {
        return BindingBuilder.bind(q).to(ex).whereAny(m).match();
    }
}
