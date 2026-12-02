package com.fss.lab.consumer.application;

import com.fss.lab.consumer.persistence.ProcessedMessageRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Xử lý đúng-một-lần ở mức hiệu ứng (effectively-once) trên nền at-least-once delivery.
 *
 * <pre>
 * BEGIN
 *   INSERT processed_message(message_id, consumer)   -- unique
 *   (đã tồn tại?) → ROLLBACK/return DUPLICATE
 *   business()                                        -- cùng transaction
 * COMMIT
 * → caller mới basicAck
 * </pre>
 * Chết SAU commit, TRƯỚC ack → redelivery → INSERT conflict → DUPLICATE → ACK (nghiệp vụ không chạy lại).
 * Chết TRƯỚC commit → rollback cả hai → xử lý lại từ đầu.
 */
@Service
public class IdempotentProcessor {

    public enum Outcome { PROCESSED, DUPLICATE }

    private final ProcessedMessageRepository processed;

    public IdempotentProcessor(ProcessedMessageRepository processed) {
        this.processed = processed;
    }

    @Transactional
    public Outcome process(String messageId, String consumer, Runnable business) {
        if (processed.tryInsert(messageId, consumer) == 0) {
            return Outcome.DUPLICATE;
        }
        business.run();
        return Outcome.PROCESSED;
    }
}
