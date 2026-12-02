package com.fss.lab.consumer.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ApiKeyInterceptorTest {

    private int call(String configured, String header) {
        var req = new MockHttpServletRequest();
        if (header != null) {
            req.addHeader(ApiKeyInterceptor.HEADER, header);
        }
        var res = new MockHttpServletResponse();
        boolean ok = new ApiKeyInterceptor(configured).preHandle(req, res, new Object());
        return ok ? 200 : res.getStatus();
    }

    @Test
    void acceptsCorrectKey() {
        assertThat(call("k3y", "k3y")).isEqualTo(200);
    }

    @Test
    void rejectsMissingOrWrongKey() {
        assertThat(call("k3y", null)).isEqualTo(401);
        assertThat(call("k3y", "other")).isEqualTo(401);
    }

    @Test
    void failsClosedWhenKeyBlank() {
        assertThat(call("", "")).isEqualTo(401);
        assertThat(call(null, "x")).isEqualTo(401);
    }
}
