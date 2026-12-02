package com.fss.lab.consumer.api;

import com.fss.lab.consumer.application.DlqReplayService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/control/dlq")
@ConditionalOnProperty(name = "lab.scenarios-enabled", havingValue = "true")
@Tag(name = "Lab Control", description = "Chỉ profile lab, cần header X-Lab-Token")
public class DlqControlController {

    private final DlqReplayService service;

    public DlqControlController(DlqReplayService service) {
        this.service = service;
    }

    @Operation(summary = "Replay message từ lab.dlq.queue về exchange/routing key gốc (confirm trước, ACK sau)",
            description = "stripScenario=true bỏ header x-test-scenario/x-process-ms/x-fail-times (mô phỏng đã sửa nguyên nhân lỗi)")
    @PostMapping("/replay")
    public DlqReplayService.Result replay(@RequestParam(defaultValue = "100") int max,
                                          @RequestParam(defaultValue = "false") boolean stripScenario,
                                          @RequestHeader("X-Lab-Token") String token) {
        return service.replay(Math.max(1, Math.min(max, com.fss.lab.consumer.application.DlqReplayService.MAX_PER_CALL)), stripScenario);
    }
}
