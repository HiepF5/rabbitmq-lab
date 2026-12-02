package com.fss.lab.producer.messaging;

/**
 * Tên exchange mà producer được phép publish tới.
 *
 * <p>Đây là một phần của message contract giữa 2 service (ADR-02: không dùng thư viện
 * chung). Tên phải khớp với topology do consumer-service declare.</p>
 */
public final class ExchangeNames {

    public static final String DIRECT = "lab.direct.exchange";
    public static final String FANOUT = "lab.fanout.exchange";
    public static final String TOPIC = "lab.topic.exchange";
    public static final String HEADERS = "lab.headers.exchange";

    private ExchangeNames() {
    }
}
