package com.fss.lab.producer.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CorrelationIdFilterTest {

    @Test
    void keepsValidUuidFromClient() {
        String id = "3f2b8c1e-9a4d-4e7f-8b6a-1c2d3e4f5a6b";
        assertThat(CorrelationIdFilter.resolve(id)).isEqualTo(id);
    }

    @Test
    void generatesNewIdWhenHeaderMissing() {
        assertThat(CorrelationIdFilter.resolve(null)).hasSize(36);
    }

    @Test
    void rejectsNonUuidToPreventLogInjection() {
        String malicious = "abc\nFAKE LOG LINE";
        assertThat(CorrelationIdFilter.resolve(malicious)).isNotEqualTo(malicious).hasSize(36);
    }
}
