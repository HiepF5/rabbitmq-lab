package com.fss.lab.consumer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Entry point của consumer-service.
 *
 * <p>Trách nhiệm: owner của topology RabbitMQ (exchange/queue/binding/DLX — ADR-03),
 * consume message với ACK thủ công, retry theo tầng TTL, đẩy DLQ, chống xử lý trùng.</p>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class ConsumerApplication {

    public static void main(String[] args) {
        SpringApplication.run(ConsumerApplication.class, args);
    }
}
