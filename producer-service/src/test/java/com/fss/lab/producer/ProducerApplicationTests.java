package com.fss.lab.producer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

/**
 * Smoke test Phase 1: Spring context khởi động được mà KHÔNG cần broker.
 * Spring AMQP mở connection lazy (khi publish lần đầu) nên test này không chạm RabbitMQ.
 * Integration test với RabbitMQ thật (Testcontainers) bắt đầu từ Phase 3.
 */
@SpringBootTest(properties = {
        "RABBITMQ_PRODUCER_USER=test",
        "RABBITMQ_PRODUCER_PASSWORD=test"
})
class ProducerApplicationTests {

    @Autowired
    private ApplicationContext context;

    @Test
    void contextLoads() {
        assertThat(context.getId()).isNotBlank();
    }
}
