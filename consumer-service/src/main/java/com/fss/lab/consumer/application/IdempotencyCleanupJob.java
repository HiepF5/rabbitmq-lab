package com.fss.lab.consumer.application;

import com.fss.lab.consumer.persistence.ProcessedMessageRepository;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Dọn processed_message quá hạn. Retention phải LỚN HƠN cửa sổ giao lại tối đa của message
 * (retry ≈ 21s, nhưng message có thể nằm trong queue lâu khi consumer tắt) — mặc định 24h.
 * Xóa sớm hơn cửa sổ này sẽ làm mất khả năng phát hiện trùng.
 */
@Configuration
@EnableScheduling
public class IdempotencyCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyCleanupJob.class);

    private final ProcessedMessageRepository repo;
    private final Duration retention;

    public IdempotencyCleanupJob(ProcessedMessageRepository repo,
                                 @Value("${lab.idempotency.retention-hours:24}") long hours) {
        this.repo = repo;
        this.retention = Duration.ofHours(Math.max(1, hours));
    }

    @Scheduled(fixedDelayString = "${lab.idempotency.cleanup-interval-ms:600000}", initialDelay = 60_000)
    void run() {
        try {
            int n = repo.deleteOlderThan(retention);
            if (n > 0) {
                log.info("Đã dọn {} dòng processed_message quá {}h", n, retention.toHours());
            }
        } catch (RuntimeException e) {
            log.warn("Dọn idempotency thất bại: {}", e.toString());
        }
    }
}
