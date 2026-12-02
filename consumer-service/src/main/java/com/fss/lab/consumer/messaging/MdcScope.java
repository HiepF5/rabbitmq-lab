package com.fss.lab.consumer.messaging;

import com.fss.lab.consumer.common.MdcKeys;
import org.slf4j.MDC;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

/** Gắn MDC (messageId, correlationId, exchange, routingKey, queue, retry) cho log trong phạm vi xử lý 1 message. */
public final class MdcScope implements AutoCloseable {

    public MdcScope(Message raw) {
        MessageProperties p = raw.getMessageProperties();
        put(MdcKeys.MESSAGE_ID, p.getMessageId());
        put(MdcKeys.CORRELATION_ID, p.getCorrelationId());
        put(MdcKeys.EXCHANGE, p.getReceivedExchange());
        put(MdcKeys.ROUTING_KEY, p.getReceivedRoutingKey());
        put(MdcKeys.QUEUE, p.getConsumerQueue());
        Object retry = p.getHeaders().get("x-retry-count");
        put(MdcKeys.RETRY_COUNT, retry == null ? "0" : retry.toString());
    }

    /** Cập nhật trạng thái ACK để xuất hiện ở các dòng log sau đó. */
    public void ack(String status) {
        MDC.put(MdcKeys.ACK_STATUS, status);
    }

    private static void put(String key, String value) {
        if (value != null) {
            MDC.put(key, value);
        }
    }

    @Override
    public void close() {
        MDC.remove(MdcKeys.MESSAGE_ID);
        MDC.remove(MdcKeys.CORRELATION_ID);
        MDC.remove(MdcKeys.EXCHANGE);
        MDC.remove(MdcKeys.ROUTING_KEY);
        MDC.remove(MdcKeys.QUEUE);
        MDC.remove(MdcKeys.RETRY_COUNT);
        MDC.remove(MdcKeys.ACK_STATUS);
    }
}
