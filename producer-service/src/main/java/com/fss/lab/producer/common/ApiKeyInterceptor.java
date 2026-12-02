package com.fss.lab.producer.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Xác thực API bằng header X-Api-Key (opt-in: chỉ đăng ký khi lab.api-key được cấu hình).
 * So sánh constant-time. Đây là lớp phòng thủ của service; xác thực người dùng thật nên do API gateway (Kong) đảm nhiệm.
 */
public class ApiKeyInterceptor implements HandlerInterceptor {

    public static final String HEADER = "X-Api-Key";
    private final byte[] expected;

    public ApiKeyInterceptor(String key) {
        this.expected = key == null ? new byte[0] : key.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
        String given = req.getHeader(HEADER);
        boolean ok = expected.length > 0 && given != null
                && MessageDigest.isEqual(expected, given.getBytes(StandardCharsets.UTF_8));
        if (!ok) {
            res.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        }
        return ok;
    }
}
