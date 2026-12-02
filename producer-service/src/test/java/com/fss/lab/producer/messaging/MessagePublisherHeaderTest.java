package com.fss.lab.producer.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

class MessagePublisherHeaderTest {

    private static final Map<String, String> HEADERS = Map.of(
            "x-test-scenario", "CRASH", "x-process-ms", "60000", "x-retry-count", "99", "region", "vn");

    private MessageProperties send(boolean scenariosEnabled) throws Exception {
        RabbitTemplate template = mock(RabbitTemplate.class);
        MessagePublisher publisher = new MessagePublisher(template, new PublishTracker(), scenariosEnabled);
        var env = new MessageEnvelope("id-1", "cid-1", "T", Instant.now(), Map.of());
        publisher.send("ex", "rk", env, HEADERS, true, null, null);
        ArgumentCaptor<MessagePostProcessor> pp = ArgumentCaptor.forClass(MessagePostProcessor.class);
        verify(template).convertAndSend(eq("ex"), eq("rk"), any(Object.class), pp.capture(), any(CorrelationData.class));
        Message m = new Message(new byte[0], new MessageProperties());
        return pp.getValue().postProcessMessage(m).getMessageProperties();
    }

    @Test
    void scenarioHeadersDroppedWhenDisabledAndInternalAlwaysDropped() throws Exception {
        var h = send(false).getHeaders();
        assertThat(h).containsEntry("region", "vn");
        assertThat(h).doesNotContainKeys("x-test-scenario", "x-process-ms", "x-retry-count");
    }

    @Test
    void scenarioHeadersForwardedWhenEnabledButInternalStillDropped() throws Exception {
        var h = send(true).getHeaders();
        assertThat(h).containsEntry("x-test-scenario", "CRASH").containsEntry("x-process-ms", "60000");
        assertThat(h).doesNotContainKey("x-retry-count");
    }
}
