package com.fss.lab.consumer.messaging;

import com.fss.lab.consumer.application.ReceivedMessageStore;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.stereotype.Component;

/** Ghi lại mỗi lần delivery (kể cả redelivery) vào store để API kiểm thử đọc. */
@Component
public class MessageRecorder {

    private final ReceivedMessageStore store;

    public MessageRecorder(ReceivedMessageStore store) {
        this.store = store;
    }

    public void record(MessageEnvelope env, Message raw, String ackAction) {
        MessageProperties p = raw.getMessageProperties();
        Map<String, Object> headers = new HashMap<>(p.getHeaders());
        headers.remove("__TypeId__");
        store.add(new ReceivedMessageStore.Received(
                p.getConsumerQueue(), p.getMessageId(), p.getCorrelationId(), env.type(),
                p.getReceivedExchange(), p.getReceivedRoutingKey(), Boolean.TRUE.equals(p.getRedelivered()),
                ackAction, Thread.currentThread().getName(), headers, env.payload(), Instant.now()));
    }
}
