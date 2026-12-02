package com.fss.lab.producer.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Bảo vệ endpoint tạo lỗi bằng header X-Lab-Token (ADR-11, Zero Trust: không tin mạng nội bộ).
 * Token rỗng (chưa cấu hình) → từ chối mọi request (fail closed). So sánh constant-time.
 */
public class LabTokenInterceptor implements HandlerInterceptor {

    public static final String HEADER = "X-Lab-Token";
    private final byte[] expected;

    public LabTokenInterceptor(String token) {
        this.expected = token == null ? new byte[0] : token.getBytes(StandardCharsets.UTF_8);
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
