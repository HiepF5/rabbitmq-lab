package com.fss.lab.producer.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class PublishTrackerTest {

    private final PublishTracker tracker = new PublishTracker();

    @Test
    void confirmedAfterAck() {
        tracker.register("a", "ex", "rk");
        tracker.onConfirm("a", true, null);
        assertThat(tracker.find("a").orElseThrow().state()).isEqualTo(PublishState.CONFIRMED);
    }

    @Test
    void returnThenAckStaysUnroutable() {
        tracker.register("a", "ex", "rk");
        tracker.onReturned("a", 312, "NO_ROUTE");
        tracker.onConfirm("a", true, null);   // broker vẫn ack message không có đích
        var s = tracker.find("a").orElseThrow();
        assertThat(s.state()).isEqualTo(PublishState.UNROUTABLE);
        assertThat(s.detail()).contains("312");
    }

    @Test
    void nackRecorded() {
        tracker.register("a", "ex", "rk");
        tracker.onConfirm("a", false, "overflow");
        assertThat(tracker.find("a").orElseThrow().state()).isEqualTo(PublishState.NACKED);
    }

    @Test
    void pendingExpiresToTimeoutButLateConfirmWins() throws Exception {
        tracker.register("a", "ex", "rk");
        Thread.sleep(20);
        assertThat(tracker.expirePending(Duration.ofMillis(5))).isEqualTo(1);
        assertThat(tracker.find("a").orElseThrow().state()).isEqualTo(PublishState.TIMEOUT);
        tracker.onConfirm("a", true, null);
        assertThat(tracker.find("a").orElseThrow().state()).isEqualTo(PublishState.CONFIRMED);
    }

    @Test
    void capacityIsBounded() {
        for (int i = 0; i < PublishTracker.CAPACITY + 10; i++) {
            tracker.register("id" + i, "ex", "rk");
        }
        assertThat(tracker.find("id0")).isEmpty();
        assertThat(tracker.find("id" + (PublishTracker.CAPACITY + 9))).isPresent();
    }
}
