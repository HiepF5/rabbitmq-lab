package com.fss.lab.producer.config;

import static com.fss.lab.producer.messaging.ExchangeNames.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitProducerConfig {

    @Bean
    public MessageConverter jsonMessageConverter(ObjectMapper objectMapper) {
        return new Jackson2JsonMessageConverter(objectMapper);
    }

    /**
     * ADR-03: producer chỉ declare exchange (idempotent, cùng thuộc tính với consumer) để publish được
     * khi consumer chưa chạy. Queue/binding do consumer sở hữu → message gửi lúc chưa có binding là "unroutable".
     */
    @Bean
    public Declarables producerExchanges() {
        return new Declarables(
                ExchangeBuilder.directExchange(DIRECT).durable(true).build(),
                ExchangeBuilder.fanoutExchange(FANOUT).durable(true).build(),
                ExchangeBuilder.topicExchange(TOPIC).durable(true).build(),
                ExchangeBuilder.headersExchange(HEADERS).durable(true).build());
    }
}
