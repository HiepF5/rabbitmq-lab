package com.fss.lab.consumer.api;

import com.fss.lab.consumer.application.ReceivedMessageStore;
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
@RequestMapping("/api/v1/control/received")
@ConditionalOnProperty(name = "lab.scenarios-enabled", havingValue = "true")
@Tag(name = "Lab Control", description = "Chỉ profile lab, cần header X-Lab-Token")
public class ReceivedControlController {

    private final ReceivedMessageStore store;

    public ReceivedControlController(ReceivedMessageStore store) {
        this.store = store;
    }

    @Operation(summary = "Xóa lịch sử đã nhận (reset trước testcase)")
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clear(@RequestHeader("X-Lab-Token") String token) {
        store.clear();
    }
}
