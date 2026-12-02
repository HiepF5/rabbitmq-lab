package com.fss.lab.consumer.application;

import com.fss.lab.consumer.persistence.OrderEffectRepository;
import org.springframework.stereotype.Service;

/** Nghiệp vụ xử lý order (lab): ghi 1 dòng order_effect, bảo vệ bởi idempotency. */
@Service
public class OrderProcessingService {

    private final IdempotentProcessor idempotent;
    private final com.fss.lab.consumer.persistence.ProcessedMessageRepository processed;
    private final OrderEffectRepository effects;

    public OrderProcessingService(IdempotentProcessor idempotent, OrderEffectRepository effects,
                                  com.fss.lab.consumer.persistence.ProcessedMessageRepository processed) {
        this.processed = processed;
        this.idempotent = idempotent;
        this.effects = effects;
    }

    /** Chốt chặn "chỉ lần đầu" bền vững (dùng cho kịch bản crash, không dựa vào cờ redelivered). true = lần đầu. */
    public boolean firstTime(String messageId, String marker) {
        return processed.tryInsert(messageId, marker) == 1;
    }

    public IdempotentProcessor.Outcome process(String messageId, String consumer) {
        return idempotent.process(messageId, consumer, () -> effects.insert(messageId));
    }
}
