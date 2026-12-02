package com.fss.lab.consumer.application;

import java.util.List;
import org.springframework.beans.DirectFieldAccessor;
import org.springframework.amqp.rabbit.listener.AbstractMessageListenerContainer;
import org.springframework.amqp.rabbit.listener.MessageListenerContainer;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnProperty(name = "lab.scenarios-enabled", havingValue = "true")
public class ListenerControlService {

    public record ListenerState(String id, boolean running, int activeConsumers, Integer concurrency, Integer prefetch,
                                List<String> queues) {
    }

    private final RabbitListenerEndpointRegistry registry;

    public ListenerControlService(RabbitListenerEndpointRegistry registry) {
        this.registry = registry;
    }

    public List<ListenerState> states() {
        return registry.getListenerContainerIds().stream().sorted().map(id -> state(id, container(id))).toList();
    }

    public synchronized ListenerState stop(String id) {
        MessageListenerContainer c = container(id);
        c.stop();
        return state(id, c);
    }

    public synchronized ListenerState start(String id) {
        MessageListenerContainer c = container(id);
        c.start();
        return state(id, c);
    }

    public synchronized ListenerState tune(String id, Integer prefetch, Integer concurrency) {
        MessageListenerContainer c = container(id);
        if (!(c instanceof SimpleMessageListenerContainer smlc)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Container không hỗ trợ tuning");
        }
        if (prefetch != null && (prefetch < 1 || prefetch > 10_000)
                || concurrency != null && (concurrency < 1 || concurrency > 50)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "prefetch 1..10000, concurrency 1..50");
        }
        boolean wasRunning = smlc.isRunning();
        if (wasRunning) {
            smlc.stop();   // prefetch chỉ áp dụng cho consumer tạo mới → restart container
        }
        if (prefetch != null) {
            smlc.setPrefetchCount(prefetch);
        }
        if (concurrency != null) {
            // thứ tự set phải giữ bất biến concurrent <= max
            Integer current = (Integer) new DirectFieldAccessor(smlc).getPropertyValue("concurrentConsumers");
            if (current == null || concurrency >= current) {
                smlc.setMaxConcurrentConsumers(concurrency);
                smlc.setConcurrentConsumers(concurrency);
            } else {
                smlc.setConcurrentConsumers(concurrency);
                smlc.setMaxConcurrentConsumers(concurrency);
            }
        }
        if (wasRunning) {
            smlc.start();
        }
        return state(id, smlc);
    }

    private MessageListenerContainer container(String id) {
        MessageListenerContainer c = registry.getListenerContainer(id);
        if (c == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không có listener: " + id);
        }
        return c;
    }

    private ListenerState state(String id, MessageListenerContainer c) {
        Integer prefetch = null;
        Integer concurrency = null;
        int active = 0;
        if (c instanceof SimpleMessageListenerContainer s) {
            active = s.getActiveConsumerCount();
            // SimpleMessageListenerContainer không có getter công khai cho 2 giá trị này
            DirectFieldAccessor f = new DirectFieldAccessor(s);
            concurrency = (Integer) f.getPropertyValue("concurrentConsumers");
            prefetch = (Integer) f.getPropertyValue("prefetchCount");
        }
        List<String> queues = c instanceof AbstractMessageListenerContainer a ? List.of(a.getQueueNames()) : List.of();
        return new ListenerState(id, c.isRunning(), active, concurrency, prefetch, queues);
    }
}
