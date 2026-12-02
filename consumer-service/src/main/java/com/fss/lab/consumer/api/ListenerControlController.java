package com.fss.lab.consumer.api;

import com.fss.lab.consumer.application.ListenerControlService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Điều khiển listener để tạo tình huống lỗi. Chỉ tồn tại khi lab.scenarios-enabled=true và cần header X-Lab-Token. */
@RestController
@RequestMapping("/api/v1/control/listeners")
@ConditionalOnProperty(name = "lab.scenarios-enabled", havingValue = "true")
@Tag(name = "Lab Control", description = "Chỉ profile lab. Mọi request cần header X-Lab-Token (giá trị LAB_CONTROL_TOKEN trong .env)")
public class ListenerControlController {

    private final ListenerControlService service;

    public ListenerControlController(ListenerControlService service) {
        this.service = service;
    }

    @Operation(summary = "Trạng thái các listener container")
    @GetMapping
    public List<ListenerControlService.ListenerState> list(
            @Parameter(description = "LAB_CONTROL_TOKEN") @RequestHeader("X-Lab-Token") String token) {
        return service.states();
    }

    @Operation(summary = "Dừng listener (consumer ngừng nhận, message dồn trong queue; unacked được trả lại queue)")
    @PostMapping("/{id}/stop")
    public ListenerControlService.ListenerState stop(@PathVariable String id,
            @RequestHeader("X-Lab-Token") String token) {
        return service.stop(id);
    }

    @Operation(summary = "Bật lại listener")
    @PostMapping("/{id}/start")
    public ListenerControlService.ListenerState start(@PathVariable String id,
            @RequestHeader("X-Lab-Token") String token) {
        return service.start(id);
    }

    @Operation(summary = "Đổi prefetch / concurrency lúc chạy (restart container của listener đó)")
    @PostMapping("/{id}/tuning")
    public ListenerControlService.ListenerState tune(@PathVariable String id,
            @RequestParam(required = false) Integer prefetch,
            @RequestParam(required = false) Integer concurrency,
            @RequestHeader("X-Lab-Token") String token) {
        return service.tune(id, prefetch, concurrency);
    }
}
