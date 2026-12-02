package com.fss.lab.producer.config;

import com.fss.lab.producer.messaging.PublishTracker;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Đánh dấu TIMEOUT cho message gửi bất đồng bộ mà không nhận được confirm (broker chết giữa chừng). */
@Configuration
@EnableScheduling
public class PublishTimeoutSweeper {

    private static final Logger log = LoggerFactory.getLogger(PublishTimeoutSweeper.class);

    private final PublishTracker tracker;
    private final Duration timeout;

    public PublishTimeoutSweeper(PublishTracker tracker,
                                 @Value("${lab.publish.confirm-timeout-seconds:10}") long seconds) {
        this.tracker = tracker;
        this.timeout = Duration.ofSeconds(seconds);
    }

    @Scheduled(fixedDelay = 1000)
    void sweep() {
        int n = tracker.expirePending(timeout);
        if (n > 0) {
            log.warn("{} message không nhận được confirm sau {}s → TIMEOUT", n, timeout.toSeconds());
        }
    }
}
