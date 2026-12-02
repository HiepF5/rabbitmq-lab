package com.fss.lab.producer.common.exception;

import java.time.Instant;
import java.util.List;

/**
 * Cấu trúc lỗi thống nhất trả về cho client.
 *
 * @param timestamp     thời điểm lỗi (UTC)
 * @param status        HTTP status code
 * @param code          mã lỗi ổn định, dùng cho test/automation
 * @param message       mô tả ngắn, không chứa stacktrace hay dữ liệu nhạy cảm
 * @param correlationId correlation ID của request để tra log
 * @param details       chi tiết (ví dụ lỗi validate từng field)
 */
public record ApiError(
        Instant timestamp,
        int status,
        String code,
        String message,
        String correlationId,
        List<String> details) {
}
