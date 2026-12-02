package com.fss.lab.producer.api.dto;

import com.fss.lab.producer.messaging.PublishState;

/**
 * @param status trạng thái tại thời điểm trả lời: PENDING (async, chưa có confirm) hoặc kết quả cuối khi waitConfirm=true
 * @param detail mô tả (ví dụ lý do UNROUTABLE/NACKED)
 */
public record PublishResponse(String messageId, String correlationId, String exchange, String routingKey,
                              PublishState status, String detail) {
}
