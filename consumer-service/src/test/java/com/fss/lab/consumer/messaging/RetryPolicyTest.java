package com.fss.lab.consumer.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RetryPolicyTest {

    @Test
    void backoffIsExponentialFactorFour() {
        assertThat(RetryPolicy.MAX_RETRIES).isEqualTo(3);
        assertThat(RetryPolicy.delayMs(1)).isEqualTo(1_000);
        assertThat(RetryPolicy.delayMs(2)).isEqualTo(4_000);
        assertThat(RetryPolicy.delayMs(3)).isEqualTo(16_000);
    }

    @Test
    void namesMatchTopology() {
        assertThat(RetryPolicy.routingKey(2)).isEqualTo("retry.2");
        assertThat(RetryPolicy.queueName(3)).isEqualTo("lab.retry.queue.3");
    }
}
