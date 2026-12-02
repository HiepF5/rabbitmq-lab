package com.fss.lab.consumer.config;

import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.boot.autoconfigure.amqp.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * 3 container factory để so sánh các chế độ ACK (ADR-04).
 *
 * <pre>
 * RabbitMQ autoAck=true  == Spring NONE   : broker xóa message ngay khi gửi → crash/lỗi là MẤT message
 * Spring AUTO                             : container ACK khi listener return, NACK(requeue) khi exception
 * Spring MANUAL                           : listener tự basicAck/basicNack/basicReject (mặc định cho order queue)
 * </pre>
 */
@Configuration
public class ListenerFactoryConfig {

    @Bean
    public SimpleRabbitListenerContainerFactory manualAckFactory(
            SimpleRabbitListenerContainerFactoryConfigurer configurer, ConnectionFactory cf,
            @Value("${lab.consumer.order.prefetch}") int prefetch,
            @Value("${lab.consumer.order.concurrency}") int concurrency) {
        SimpleRabbitListenerContainerFactory f = base(configurer, cf, AcknowledgeMode.MANUAL, false);
        f.setPrefetchCount(prefetch);
        f.setConcurrentConsumers(concurrency);
        return f;
    }

    /** Exception trong listener → NACK + requeue (hành vi mặc định của Spring AUTO). */
    @Bean
    public SimpleRabbitListenerContainerFactory autoAckFactory(
            SimpleRabbitListenerContainerFactoryConfigurer configurer, ConnectionFactory cf) {
        return base(configurer, cf, AcknowledgeMode.AUTO, true);
    }

    @Bean
    public SimpleRabbitListenerContainerFactory noneAckFactory(
            SimpleRabbitListenerContainerFactoryConfigurer configurer, ConnectionFactory cf) {
        return base(configurer, cf, AcknowledgeMode.NONE, false);
    }

    private SimpleRabbitListenerContainerFactory base(SimpleRabbitListenerContainerFactoryConfigurer configurer,
                                                      ConnectionFactory cf, AcknowledgeMode mode, boolean requeue) {
        SimpleRabbitListenerContainerFactory f = new SimpleRabbitListenerContainerFactory();
        configurer.configure(f, cf);   // áp spring.rabbitmq.listener.simple.* + MessageConverter bean
        f.setAcknowledgeMode(mode);
        f.setDefaultRequeueRejected(requeue);
        // Queue tạm thời không có (node chứa queue classic chết, quorum đang bầu leader) KHÔNG được làm container dừng vĩnh viễn:
        // thử lại theo recoveryBackOff cho tới khi queue quay lại.
        f.setMissingQueuesFatal(false);
        // ADR-10: khi mất kết nối, container tự thử lại với backoff mũ 1s→30s (chống reconnect storm).
        // Tránh trộn với RabbitMQ client automatic recovery (Spring AMQP tắt cơ chế đó, dùng cơ chế của container).
        ExponentialBackOff recovery = new ExponentialBackOff(1_000, 2.0);
        recovery.setMaxInterval(30_000);
        f.setRecoveryBackOff(recovery);
        return f;
    }
}
