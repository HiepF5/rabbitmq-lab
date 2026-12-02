package com.fss.lab.consumer.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** "Hiệu ứng nghiệp vụ" của việc xử lý order (không idempotent tự thân — dựa vào processed_message). */
@Repository
public class OrderEffectRepository {

    private final JdbcTemplate jdbc;

    public OrderEffectRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(String messageId) {
        jdbc.update("INSERT INTO order_effect (message_id) VALUES (?)", messageId);
    }

    public int countFor(String messageId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM order_effect WHERE message_id = ?", Integer.class, messageId);
        return n == null ? 0 : n;
    }

    public long count() {
        Long n = jdbc.queryForObject("SELECT count(*) FROM order_effect", Long.class);
        return n == null ? 0 : n;
    }

    public void deleteAll() {
        jdbc.update("DELETE FROM order_effect");
    }
}
