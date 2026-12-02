package com.fss.lab.producer.api.dto;

import com.fss.lab.producer.messaging.PublishState;
import java.util.Map;

/** Kết quả batch sau khi chờ confirm của toàn bộ message (hoặc hết hạn chờ). */
public record BatchPublishResponse(int requested, int sent, Map<PublishState, Long> states,
                                   long sendMillis, long totalMillis, double msgPerSecond, String firstMessageId) {
}
