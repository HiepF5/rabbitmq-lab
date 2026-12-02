package com.fss.lab.consumer.messaging;

import static com.fss.lab.consumer.messaging.TopologyNames.*;

import com.fss.lab.consumer.application.FailCounter;
import com.fss.lab.consumer.application.Scenario;
import com.fss.lab.consumer.application.ScenarioDirective;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

/**
 * So sánh Spring AUTO và NONE (= RabbitMQ autoAck) với cùng kịch bản FAIL.
 * FAIL x-fail-times=1: AUTO → message được giao lại (redelivered=true) và thành công; NONE → message MẤT.
 */
@Component
public class AckModeListeners {

    private static final Logger log = LoggerFactory.getLogger(AckModeListeners.class);

    private final MessageRecorder recorder;
    private final ScenarioDirective directive;
    private final FailCounter failCounter;

    public AckModeListeners(MessageRecorder recorder, ScenarioDirective directive, FailCounter failCounter) {
        this.recorder = recorder;
        this.directive = directive;
        this.failCounter = failCounter;
    }

    @RabbitListener(id = "ack-auto-listener", queues = ACK_AUTO_QUEUE, containerFactory = "autoAckFactory")
    public void onAuto(@Payload MessageEnvelope env, Message raw) {
        try (MdcScope mdc = new MdcScope(raw)) {
            var d = directive.from(raw.getMessageProperties().getHeaders());
            String id = raw.getMessageProperties().getMessageId();
            if (d.scenario() == Scenario.FAIL && failCounter.hit(id) <= d.failTimes()) {
                recorder.record(env, raw, "AUTO_NACK_REQUEUE(exception)");
                log.warn("AUTO mode: ném exception → container NACK requeue");
                throw new IllegalStateException("simulated failure (AUTO)");
            }
            failCounter.forget(id);
            recorder.record(env, raw, "AUTO_ACK");
        }
    }

    @RabbitListener(id = "ack-none-listener", queues = ACK_NONE_QUEUE, containerFactory = "noneAckFactory")
    public void onNone(@Payload MessageEnvelope env, Message raw) {
        try (MdcScope mdc = new MdcScope(raw)) {
            var d = directive.from(raw.getMessageProperties().getHeaders());
            if (d.scenario() == Scenario.FAIL) {
                recorder.record(env, raw, "NONE_LOST(exception)");
                log.error("NONE mode (autoAck): lỗi xử lý nhưng broker đã xóa message → MẤT");
                throw new IllegalStateException("simulated failure (NONE)");
            }
            recorder.record(env, raw, "NONE_AUTOACK");
        }
    }
}
