package com.fss.lab.consumer.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ProcessedMessageRepository {

    private final JdbcTemplate jdbc;

    public ProcessedMessageRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * INSERT ... ON CONFLICT DO NOTHING. Nếu 2 transaction cùng chèn 1 khóa, transaction sau CHỜ transaction trước
     * commit rồi nhận 0 dòng → an toàn với concurrency > 1.
     *
     * @return 1 nếu là lần đầu, 0 nếu đã xử lý
     */
    public int tryInsert(String messageId, String consumer) {
        return jdbc.update("INSERT INTO processed_message (message_id, consumer) VALUES (?, ?) "
                + "ON CONFLICT (message_id, consumer) DO NOTHING", messageId, consumer);
    }

    public boolean exists(String messageId, String consumer) {
        Integer n = jdbc.queryForObject(
                "SELECT count(*) FROM processed_message WHERE message_id = ? AND consumer = ?",
                Integer.class, messageId, consumer);
        return n != null && n > 0;
    }

    public long count() {
        Long n = jdbc.queryForObject("SELECT count(*) FROM processed_message", Long.class);
        return n == null ? 0 : n;
    }

    /** Xóa dòng đã xử lý quá retention (chống bảng tăng mãi). Trả số dòng đã xóa. */
    public int deleteOlderThan(java.time.Duration age) {
        return jdbc.update("DELETE FROM processed_message WHERE processed_at < now() - (? * interval '1 second')", age.toSeconds());
    }

    public void deleteAll() {
        jdbc.update("DELETE FROM processed_message");
    }
}
