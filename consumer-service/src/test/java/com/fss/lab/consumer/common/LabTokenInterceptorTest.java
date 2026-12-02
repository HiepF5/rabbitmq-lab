package com.fss.lab.consumer.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class LabTokenInterceptorTest {

    private boolean call(String configured, String header) {
        var req = new MockHttpServletRequest();
        if (header != null) {
            req.addHeader(LabTokenInterceptor.HEADER, header);
        }
        var res = new MockHttpServletResponse();
        boolean ok = new LabTokenInterceptor(configured).preHandle(req, res, new Object());
        assertThat(res.getStatus() == 401).isEqualTo(!ok);
        return ok;
    }

    @Test
    void acceptsCorrectToken() {
        assertThat(call("s3cret", "s3cret")).isTrue();
    }

    @Test
    void rejectsMissingOrWrongToken() {
        assertThat(call("s3cret", null)).isFalse();
        assertThat(call("s3cret", "other")).isFalse();
    }

    @Test
    void failsClosedWhenTokenNotConfigured() {
        assertThat(call("", "")).isFalse();
        assertThat(call(null, "x")).isFalse();
    }
}
