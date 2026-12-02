package com.fss.lab.consumer.messaging;

import static com.fss.lab.consumer.messaging.TopologyNames.*;

import com.fss.lab.consumer.application.Scenario;
import com.fss.lab.consumer.application.ScenarioDirective;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

/**
 * Listener đơn giản (container factory mặc định, ACK mode AUTO: return = ack, exception = nack + requeue).
 *
 * <p>Với payment (quorum queue): scenario POISON ném exception mãi → message bị requeue và giao lại cho tới khi
 * chạm {@code x-delivery-limit} (5) thì broker tự dead-letter sang DLQ. Classic queue không có giới hạn này
 * (sẽ lặp vô hạn) — đó là lý do quorum queue có delivery limit.</p>
 */
@Component
public class LabMessageListener {

    private static final Logger log = LoggerFactory.getLogger(LabMessageListener.class);

    private final MessageRecorder recorder;
    private final ScenarioDirective directive;

    public LabMessageListener(MessageRecorder recorder, ScenarioDirective directive) {
        this.recorder = recorder;
        this.directive = directive;
    }

    @RabbitListener(id = "basic-listener", queues = {PAYMENT_QUEUE, NOTIFICATION_QUEUE, AUDIT_QUEUE}, containerFactory = "autoAckFactory")
    public void onMessage(@Payload MessageEnvelope envelope, Message raw) {
        handle(envelope, raw);
    }

    /** auto-delete queue: autoStartup=false, bật/tắt bằng control API để quan sát queue bị xóa khi consumer cuối rời đi. */
    @RabbitListener(id = "autodelete-listener", queues = AUTO_DELETE_QUEUE, autoStartup = "false", containerFactory = "autoAckFactory")
    public void onAutoDelete(@Payload MessageEnvelope envelope, Message raw) {
        handle(envelope, raw);
    }

    private void handle(MessageEnvelope envelope, Message raw) {
        try (MdcScope mdc = new MdcScope(raw)) {
            var d = directive.from(raw.getMessageProperties().getHeaders());
            if (d.scenario() == Scenario.POISON && !PAYMENT_QUEUE.equals(raw.getMessageProperties().getConsumerQueue())) {
                // notification/audit (classic, có DLX): lỗi vĩnh viễn → không requeue → DLQ (không lặp vô hạn)
                recorder.record(envelope, raw, "DLQ_POISON");
                log.error("Poison message → reject không requeue → DLQ");
                throw new org.springframework.amqp.AmqpRejectAndDontRequeueException("simulated poison message");
            }
            if (d.scenario() == Scenario.POISON) {
                recorder.record(envelope, raw, "AUTO_NACK_REQUEUE(exception)");
                log.warn("Poison: ném exception → requeue (delivery-limit của quorum queue sẽ chặn vòng lặp)");
                throw new IllegalStateException("simulated poison message");
            }
            recorder.record(envelope, raw, "AUTO_ACK");
            log.info("Received type={} redelivered={}", envelope.type(), raw.getMessageProperties().getRedelivered());
        }
    }
}
