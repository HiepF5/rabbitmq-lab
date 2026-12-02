package com.fss.lab.consumer.application;

import java.util.Locale;

/**
 * Kịch bản lỗi/hành vi điều khiển bằng header {@code x-test-scenario} (chỉ hiệu lực khi lab.scenarios-enabled=true).
 * Header đi kèm: {@code x-process-ms} (giả lập xử lý chậm), {@code x-fail-times} (số lần đầu bị lỗi, mặc định 1).
 */
public enum Scenario {
    /** Xử lý bình thường → ACK. */
    OK,
    /** Ngủ x-process-ms rồi ACK. */
    SLOW,
    /** basicNack(requeue=true) trong x-fail-times lần đầu, sau đó ACK. */
    NACK_REQUEUE,
    /** basicReject(requeue=true) trong x-fail-times lần đầu, sau đó ACK. */
    REJECT_REQUEUE,
    /** basicNack(requeue=false) → dead-letter. */
    NACK_DROP,
    /** basicReject(requeue=false) → dead-letter. */
    REJECT_DROP,
    /** Xử lý + COMMIT DB nhưng không ACK trong x-fail-times lần đầu; lần giao lại → duplicate bị phát hiện (Phase 7). */
    PROCESS_NO_ACK,
    /** Không ACK/NACK: message ở trạng thái unacked tới khi channel đóng, rồi redeliver. */
    NO_ACK,
    /** Lỗi tạm thời trong x-fail-times lần đầu (Phase 6: retry backoff). */
    FAIL,
    /** Lỗi vĩnh viễn, luôn thất bại (Phase 6: → DLQ). */
    POISON,
    /** Runtime.halt() trước khi xử lý/ACK ở lần giao đầu (redelivered=false). Docker restart policy dựng lại container. */
    CRASH,
    /** Xử lý + COMMIT DB rồi Runtime.halt() trước ACK ở lần giao đầu → redelivery → idempotency bỏ qua. */
    CRASH_AFTER_COMMIT;

    public static Scenario parse(Object header) {
        if (header == null) {
            return OK;
        }
        try {
            return valueOf(header.toString().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return OK;
        }
    }
}
