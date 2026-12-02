package com.fss.lab.consumer.api;

import com.fss.lab.consumer.messaging.OrderMessageListener;
import com.fss.lab.consumer.persistence.OrderEffectRepository;
import com.fss.lab.consumer.persistence.ProcessedMessageRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Idempotency", description = "Quan sát bảng processed_message / order_effect trong PostgreSQL")
public class IdempotencyController {

    private final ProcessedMessageRepository processed;
    private final OrderEffectRepository effects;

    public IdempotencyController(ProcessedMessageRepository processed, OrderEffectRepository effects) {
        this.processed = processed;
        this.effects = effects;
    }

    @Operation(summary = "Tổng số dòng processed_message và order_effect")
    @GetMapping("/idempotency/stats")
    public Map<String, Object> stats() {
        return Map.of("processedMessages", processed.count(), "orderEffects", effects.count());
    }

    @Operation(summary = "Một messageId đã xử lý chưa, và hiệu ứng nghiệp vụ đã áp dụng bao nhiêu lần (đúng = 1)")
    @GetMapping("/idempotency/messages/{messageId}")
    public Map<String, Object> message(@PathVariable String messageId) {
        return Map.of("messageId", messageId,
                "processed", processed.exists(messageId, OrderMessageListener.CONSUMER_NAME),
                "effectCount", effects.countFor(messageId));
    }
}
