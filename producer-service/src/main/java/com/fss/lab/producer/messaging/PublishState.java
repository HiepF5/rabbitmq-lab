package com.fss.lab.producer.messaging;

/**
 * Trạng thái publish của 1 message — ba khái niệm khác nhau:
 * <ul>
 *   <li>CONFIRMED  : broker ack — đã nhận trách nhiệm (đã vào queue; persistent thì đã ghi đĩa). KHÔNG có nghĩa consumer đã xử lý.</li>
 *   <li>UNROUTABLE : broker ack nhưng không có queue nào khớp (mandatory + basic.return). Message bị bỏ.</li>
 *   <li>NACKED     : broker từ chối (lỗi nội bộ, hoặc exchange không tồn tại).</li>
 *   <li>TIMEOUT    : không nhận được confirm trong thời hạn (broker chết/mất kết nối) — trạng thái KHÔNG XÁC ĐỊNH, có thể đã tới broker.</li>
 * </ul>
 */
public enum PublishState {
    PENDING, CONFIRMED, UNROUTABLE, NACKED, TIMEOUT
}
