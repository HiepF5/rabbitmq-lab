package com.fss.lab.consumer.application;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Đếm số lần delivery theo messageId để kịch bản "lỗi N lần đầu rồi thành công".
 * In-memory có giới hạn kích thước; mất khi restart (chỉ phục vụ lab).
 */
@Component
public class FailCounter {

    private static final int MAX_ENTRIES = 10_000;
    private final Map<String, Integer> counts = new ConcurrentHashMap<>();

    /** Tăng và trả số lần đã thấy messageId này (1 = lần đầu). */
    public int hit(String messageId) {
        if (counts.size() > MAX_ENTRIES) {
            counts.clear();
        }
        return counts.merge(messageId == null ? "?" : messageId, 1, Integer::sum);
    }

    public void forget(String messageId) {
        if (messageId != null) {
            counts.remove(messageId);
        }
    }
}
