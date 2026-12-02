package com.fss.lab.producer.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;

@Schema(description = "Publish hàng loạt: count message cùng cấu hình, mỗi message có messageId riêng và payload.seq")
public record BatchPublishRequest(
        @NotNull ExchangeKind exchange,
        @Min(1) @Max(10_000) int count,
        @Size(max = 255) @Pattern(regexp = "^[A-Za-z0-9_.-]*$") String routingKey,
        @Size(max = 64) @Pattern(regexp = "^[A-Za-z0-9_.-]*$") String type,
        @Size(max = 50) Map<String, Object> payload,
        @Size(max = 20) Map<@Size(max = 64) String, @Size(max = 256) String> headers,
        Boolean persistent,
        @Min(1) @Max(86_400_000) Long expirationMs,
        @Min(0) @Max(10) Integer priority) {

    public enum ExchangeKind { DIRECT, FANOUT, TOPIC, HEADERS }

    public boolean persistentOrDefault() {
        return persistent == null || persistent;
    }
}
