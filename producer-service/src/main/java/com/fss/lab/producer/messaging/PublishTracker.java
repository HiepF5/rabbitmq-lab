package com.fss.lab.producer.messaging;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Theo dõi trạng thái publish in-memory, có giới hạn (ADR-08: producer không có DB, mất khi restart).
 * Thread-safe: callback confirm/return chạy trên thread của RabbitMQ client.
 */
@Component
public class PublishTracker {

    public static final int CAPACITY = 20_000;

    public record Status(String messageId, String exchange, String routingKey, PublishState state,
                         String detail, Instant createdAt, Instant updatedAt) {
    }

    private final Map<String, Status> items = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Status> eldest) {
            return size() > CAPACITY;
        }
    });

    public void register(String messageId, String exchange, String routingKey) {
        Instant now = Instant.now();
        items.put(messageId, new Status(messageId, exchange, routingKey, PublishState.PENDING, null, now, now));
    }

    public void onReturned(String messageId, int replyCode, String replyText) {
        update(messageId, PublishState.UNROUTABLE, "basic.return " + replyCode + " " + replyText, false);
    }

    public void onConfirm(String messageId, boolean ack, String cause) {
        if (ack) {
            update(messageId, PublishState.CONFIRMED, null, true);   // không ghi đè UNROUTABLE
        } else {
            update(messageId, PublishState.NACKED, cause, false);
        }
    }

    /** Đánh dấu TIMEOUT các message PENDING quá hạn. Trả số lượng đã đánh dấu. */
    public int expirePending(Duration timeout) {
        Instant limit = Instant.now().minus(timeout);
        int n = 0;
        synchronized (items) {
            for (Map.Entry<String, Status> e : new ArrayList<>(items.entrySet())) {
                Status s = e.getValue();
                if (s.state() == PublishState.PENDING && s.createdAt().isBefore(limit)) {
                    items.put(e.getKey(), with(s, PublishState.TIMEOUT, "không nhận confirm trong " + timeout.toSeconds() + "s"));
                    n++;
                }
            }
        }
        return n;
    }

    public void markTimeout(String messageId, Duration waited) {
        synchronized (items) {
            Status s = items.get(messageId);
            if (s != null && s.state() == PublishState.PENDING) {
                items.put(messageId, with(s, PublishState.TIMEOUT, "không nhận confirm trong " + waited.toMillis() + "ms"));
            }
        }
    }

    public Optional<Status> find(String messageId) {
        return Optional.ofNullable(items.get(messageId));
    }

    /** Mới nhất trước, lọc theo state (null = tất cả). */
    public List<Status> list(PublishState state, int limit) {
        List<Status> all;
        synchronized (items) {
            all = new ArrayList<>(items.values());
        }
        Collections.reverse(all);
        return all.stream().filter(s -> state == null || s.state() == state).limit(limit).toList();
    }

    public Map<PublishState, Long> counts() {
        Map<PublishState, Long> m = new java.util.EnumMap<>(PublishState.class);
        for (PublishState s : PublishState.values()) {
            m.put(s, 0L);
        }
        synchronized (items) {
            items.values().forEach(s -> m.merge(s.state(), 1L, Long::sum));
        }
        return m;
    }

    public void clear() {
        items.clear();
    }

    private void update(String messageId, PublishState state, String detail, boolean keepUnroutable) {
        if (messageId == null) {
            return;
        }
        synchronized (items) {
            Status s = items.get(messageId);
            if (s == null) {
                return;
            }
            if (keepUnroutable && s.state() == PublishState.UNROUTABLE) {
                return;
            }
            items.put(messageId, with(s, state, detail != null ? detail : s.detail()));
        }
    }

    private static Status with(Status s, PublishState state, String detail) {
        return new Status(s.messageId(), s.exchange(), s.routingKey(), state, detail, s.createdAt(), Instant.now());
    }
}
