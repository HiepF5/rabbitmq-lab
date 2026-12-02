package com.fss.lab.consumer.messaging;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * Republish message sang retry exchange VÀ chờ broker confirm. Chỉ khi confirm OK caller mới ACK message gốc:
 * thứ tự "confirm trước, ACK sau" đảm bảo không mất message; đổi lại có thể duplicate nếu crash giữa 2 bước
 * (xử lý bằng idempotency — Phase 7).
 */
@Component
public class RetryPublisher {

    private static final Logger log = LoggerFactory.getLogger(RetryPublisher.class);
    private static final long CONFIRM_WAIT_SEC = 5;

    private final RabbitTemplate rabbitTemplate;

    public RetryPublisher(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
        rabbitTemplate.setReturnsCallback((ReturnedMessage r) ->
                log.error("Retry message unroutable: {} {}", r.getReplyCode(), r.getReplyText()));
    }

    /** @return true nếu broker đã confirm và message có queue nhận */
    public boolean publishRetry(Message original, int attempt) {
        String originalKey = original.getMessageProperties().getHeader(RetryPolicy.H_ORIGINAL_ROUTING_KEY);
        if (originalKey == null) {
            originalKey = original.getMessageProperties().getReceivedRoutingKey();
        }
        Message retry = MessageBuilder.fromMessage(original)
                .setExpiration(null)   // TTL riêng của message gốc không được làm sai backoff của retry queue
                .setHeader(RetryPolicy.H_RETRY_COUNT, attempt)
                .setHeader(RetryPolicy.H_ORIGINAL_ROUTING_KEY, originalKey)
                .build();
        CorrelationData correlation = new CorrelationData(original.getMessageProperties().getMessageId());
        try {
            rabbitTemplate.send(TopologyNames.RETRY_EXCHANGE, RetryPolicy.routingKey(attempt), retry, correlation);
            CorrelationData.Confirm confirm = correlation.getFuture().get(CONFIRM_WAIT_SEC, TimeUnit.SECONDS);
            if (!confirm.isAck()) {
                log.error("Retry publish bị NACK: {}", confirm.getReason());
                return false;
            }
            if (correlation.getReturned() != null) {
                log.error("Retry publish unroutable: {}", correlation.getReturned().getReplyText());
                return false;
            }
            return true;
        } catch (TimeoutException | ExecutionException e) {
            log.error("Retry publish không được confirm: {}", e.toString());
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (RuntimeException e) {
            log.error("Retry publish lỗi: {}", e.toString());
            return false;
        }
    }
}
