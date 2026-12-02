package com.fss.lab.producer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Entry point của producer-service.
 *
 * <p>Trách nhiệm: nhận yêu cầu qua REST, publish message tới RabbitMQ có
 * publisher confirm / mandatory return, và theo dõi trạng thái publish (in-memory, ADR-08).
 * Service này KHÔNG declare queue nghiệp vụ — consumer-service là owner topology (ADR-03).</p>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class ProducerApplication {

    public static void main(String[] args) {
        SpringApplication.run(ProducerApplication.class, args);
    }
}
