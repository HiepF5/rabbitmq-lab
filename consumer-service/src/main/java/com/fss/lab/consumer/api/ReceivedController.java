package com.fss.lab.consumer.api;

import com.fss.lab.consumer.application.ReceivedMessageStore;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/received")
@Tag(name = "Received", description = "Xem message consumer đã nhận (in-memory, tối đa 1000, mất khi restart)")
public class ReceivedController {

    private final ReceivedMessageStore store;

    public ReceivedController(ReceivedMessageStore store) {
        this.store = store;
    }

    @Operation(summary = "Danh sách message đã nhận, mới nhất trước")
    @GetMapping
    public Map<String, Object> list(@RequestParam(required = false) String queue,
                                    @RequestParam(defaultValue = "50") int limit) {
        int bounded = Math.max(1, Math.min(limit, 500));
        List<ReceivedMessageStore.Received> items = store.list(queue, bounded);
        return Map.of("total", store.count(queue), "items", items);
    }
}
