package com.fss.lab.consumer.api;

import com.fss.lab.consumer.persistence.OrderEffectRepository;
import com.fss.lab.consumer.persistence.ProcessedMessageRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/control/idempotency")
@ConditionalOnProperty(name = "lab.scenarios-enabled", havingValue = "true")
@Tag(name = "Lab Control", description = "Chỉ profile lab, cần header X-Lab-Token")
public class IdempotencyControlController {

    private final ProcessedMessageRepository processed;
    private final OrderEffectRepository effects;

    public IdempotencyControlController(ProcessedMessageRepository processed, OrderEffectRepository effects) {
        this.processed = processed;
        this.effects = effects;
    }

    @Operation(summary = "Dọn processed_message cũ hơn N giây (thử cơ chế dọn; job nền dùng retention 24h)")
    @org.springframework.web.bind.annotation.PostMapping("/cleanup")
    public java.util.Map<String, Object> cleanup(@org.springframework.web.bind.annotation.RequestParam(defaultValue = "86400") long olderThanSeconds,
                                                  @RequestHeader("X-Lab-Token") String token) {
        return java.util.Map.of("deleted", processed.deleteOlderThan(java.time.Duration.ofSeconds(Math.max(1, olderThanSeconds))));
    }

    @Operation(summary = "Xóa toàn bộ dữ liệu idempotency (reset trước testcase)")
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reset(@RequestHeader("X-Lab-Token") String token) {
        effects.deleteAll();
        processed.deleteAll();
    }
}
