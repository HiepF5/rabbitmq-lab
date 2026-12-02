package com.fss.lab.producer.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;

@Schema(description = "Yêu cầu publish 1 message. Chỉ dùng dữ liệu synthetic.")
public record PublishRequest(
        @Schema(description = "Routing key (direct/topic bắt buộc; fanout/headers bỏ qua)", example = "order")
        @Size(max = 255) @Pattern(regexp = "^[A-Za-z0-9_.-]*$", message = "chỉ gồm chữ, số, '_', '.', '-'")
        String routingKey,

        @Schema(description = "Loại nghiệp vụ", example = "ORDER_CREATED")
        @NotBlank @Size(max = 64) @Pattern(regexp = "^[A-Za-z0-9_.-]+$")
        String type,

        @Schema(description = "Payload synthetic", example = "{\"orderId\":\"SYN-0001\",\"amount\":1000000}")
        @Size(max = 50) Map<String, Object> payload,

        @Schema(description = "AMQP header bổ sung (headers exchange dùng để match; x-test-scenario điều khiển consumer ở profile lab)",
                example = "{\"type\":\"order\",\"region\":\"vn\"}")
        @Size(max = 20) Map<@Size(max = 64) String, @Size(max = 256) String> headers,

        @Schema(description = "true (mặc định) = delivery_mode 2 (ghi đĩa); false = transient", defaultValue = "true")
        Boolean persistent,

        @Schema(description = "Tuỳ chọn: ép messageId (UUID) để gửi TRÙNG message — test idempotency. Bỏ trống = tự sinh.")
        @Pattern(regexp = "^[0-9a-fA-F-]{36}$", message = "phải là UUID") String messageId,

        @Schema(description = "Message TTL (AMQP expiration, ms). Hiệu lực = min(TTL message, TTL queue)", example = "2000")
        @Min(1) @Max(86_400_000) Long expirationMs,

        @Schema(description = "Priority 0..10 (chỉ có tác dụng với queue có x-max-priority, vd lab.priority.queue)", example = "5")
        @Min(0) @Max(10) Integer priority) {

    public boolean persistentOrDefault() {
        return persistent == null || persistent;
    }
}
