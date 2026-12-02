package com.fss.lab.consumer.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;
import org.springframework.stereotype.Component;

/** Bộ nhớ vòng (bounded, in-memory) ghi lại mỗi lần consumer nhận message, để API kiểm thử xác minh. Mất khi restart. */
@Component
public class ReceivedMessageStore {

    public static final int CAPACITY = 1000;

    /**
     * @param ackAction hành động consumer đã thực hiện với delivery này (ACK, NACK_REQUEUE, NACK_DROP, REJECT_DROP,
     *                  REJECT_REQUEUE, NO_ACK, AUTO_ACK, AUTO_NACK_REQUEUE, NONE_AUTOACK...)
     * @param thread    tên thread xử lý — quan sát concurrency
     */
    public record Received(
            String queue, String messageId, String correlationId, String type,
            String exchange, String routingKey, boolean redelivered, String ackAction, String thread,
            Map<String, Object> headers, Map<String, Object> payload, Instant receivedAt) {
    }

    private final ConcurrentLinkedDeque<Received> items = new ConcurrentLinkedDeque<>();

    public void add(Received r) {
        items.addFirst(r);
        while (items.size() > CAPACITY) {
            items.pollLast();
        }
    }

    /** Mới nhất trước. */
    public List<Received> list(String queue, int limit) {
        List<Received> out = new ArrayList<>();
        for (Received r : items) {
            if (queue == null || queue.equals(r.queue())) {
                out.add(r);
                if (out.size() >= limit) {
                    break;
                }
            }
        }
        return Collections.unmodifiableList(out);
    }

    public long count(String queue) {
        return items.stream().filter(r -> queue == null || queue.equals(r.queue())).count();
    }

    public void clear() {
        items.clear();
    }
}
