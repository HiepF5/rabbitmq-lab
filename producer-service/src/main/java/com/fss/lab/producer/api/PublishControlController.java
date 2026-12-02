package com.fss.lab.producer.api;

import com.fss.lab.producer.messaging.PublishTracker;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/control/publish-status")
@ConditionalOnProperty(name = "lab.scenarios-enabled", havingValue = "true")
@Tag(name = "Lab Control", description = "Chỉ profile lab, cần header X-Lab-Token")
public class PublishControlController {

    private final PublishTracker tracker;

    public PublishControlController(PublishTracker tracker) {
        this.tracker = tracker;
    }

    @Operation(summary = "Xóa lịch sử trạng thái publish (reset trước testcase)")
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clear(@RequestHeader("X-Lab-Token") String token) {
        tracker.clear();
    }
}
