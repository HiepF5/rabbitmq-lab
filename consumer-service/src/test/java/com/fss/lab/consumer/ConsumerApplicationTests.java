package com.fss.lab.consumer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

/**
 * Smoke test Phase 1: Spring context khởi động được mà KHÔNG cần broker.
 * Phase 1 chưa có @RabbitListener và listener auto-startup=false nên test này không chạm RabbitMQ.
 * Integration test với RabbitMQ thật (Testcontainers) bắt đầu từ Phase 3.
 */
@SpringBootTest(properties = {
        "RABBITMQ_CONSUMER_USER=test",
        "RABBITMQ_CONSUMER_PASSWORD=test",
        "CONSUMER_DB_USER=test",
        "CONSUMER_DB_PASSWORD=test",
        // Test này chỉ kiểm tra wiring: không cần broker/DB thật
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "spring.sql.init.mode=never",
        "spring.datasource.hikari.initialization-fail-timeout=-1"
})
class ConsumerApplicationTests {

    @Autowired
    private ApplicationContext context;

    @Test
    void contextLoads() {
        assertThat(context.getId()).isNotBlank();
    }
}
