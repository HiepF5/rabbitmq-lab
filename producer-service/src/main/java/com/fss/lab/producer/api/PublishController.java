package com.fss.lab.producer.api;

import static com.fss.lab.producer.messaging.ExchangeNames.*;

import com.fss.lab.producer.api.dto.BatchPublishRequest;
import com.fss.lab.producer.api.dto.BatchPublishResponse;
import com.fss.lab.producer.api.dto.PublishRequest;
import com.fss.lab.producer.api.dto.PublishResponse;
import com.fss.lab.producer.application.PublishService;
import com.fss.lab.producer.messaging.PublishState;
import com.fss.lab.producer.messaging.PublishTracker;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/publish")
@Tag(name = "Publish", description = "Gửi message qua 4 loại exchange, có Publisher Confirm + Mandatory/Return")
public class PublishController {

    private static final String WAIT_DOC = "false (mặc định): trả 202 PENDING ngay, xem kết quả ở GET /status/{id}. "
            + "true: chờ confirm → 200 CONFIRMED | 422 UNROUTABLE | 503 NACKED/TIMEOUT";

    private final PublishService service;
    private final PublishTracker tracker;

    public PublishController(PublishService service, PublishTracker tracker) {
        this.service = service;
        this.tracker = tracker;
    }

    @Operation(summary = "Direct exchange — khớp chính xác routingKey (order | payment | ack.auto | ack.none)")
    @PostMapping("/direct")
    public ResponseEntity<PublishResponse> direct(@Valid @RequestBody PublishRequest req,
            @Parameter(description = WAIT_DOC) @RequestParam(defaultValue = "false") boolean waitConfirm) {
        return respond(service.publish(DIRECT, req, waitConfirm), waitConfirm);
    }

    @Operation(summary = "Fanout exchange — broadcast tới mọi queue bind, bỏ qua routingKey")
    @PostMapping("/fanout")
    public ResponseEntity<PublishResponse> fanout(@Valid @RequestBody PublishRequest req,
            @Parameter(description = WAIT_DOC) @RequestParam(defaultValue = "false") boolean waitConfirm) {
        return respond(service.publish(FANOUT, req, waitConfirm), waitConfirm);
    }

    @Operation(summary = "Topic exchange — pattern: order.*.created, order.#, #.audit")
    @PostMapping("/topic")
    public ResponseEntity<PublishResponse> topic(@Valid @RequestBody PublishRequest req,
            @Parameter(description = WAIT_DOC) @RequestParam(defaultValue = "false") boolean waitConfirm) {
        return respond(service.publish(TOPIC, req, waitConfirm), waitConfirm);
    }

    @Operation(summary = "Headers exchange — order: type=order & region=vn (all); notification: vip=true | channel=sms (any)")
    @PostMapping("/headers")
    public ResponseEntity<PublishResponse> headers(@Valid @RequestBody PublishRequest req,
            @Parameter(description = WAIT_DOC) @RequestParam(defaultValue = "false") boolean waitConfirm) {
        return respond(service.publish(HEADERS, req, waitConfirm), waitConfirm);
    }

    @Operation(summary = "Batch publish (tối đa 10.000) — chờ confirm của toàn bộ, trả thống kê trạng thái + tốc độ")
    @PostMapping("/batch")
    public BatchPublishResponse batch(@Valid @RequestBody BatchPublishRequest req) {
        return service.publishBatch(req);
    }

    @Operation(summary = "Trạng thái publish của 1 message (in-memory, mất khi restart producer)")
    @GetMapping("/status/{messageId}")
    public PublishTracker.Status status(@PathVariable String messageId) {
        return tracker.find(messageId).orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không có messageId này"));
    }

    @Operation(summary = "Danh sách trạng thái publish gần nhất + tổng theo state")
    @GetMapping("/status")
    public Map<String, Object> statuses(@RequestParam(required = false) PublishState state,
                                        @RequestParam(defaultValue = "50") int limit) {
        List<PublishTracker.Status> items = tracker.list(state, Math.max(1, Math.min(limit, 500)));
        return Map.of("counts", tracker.counts(), "items", items);
    }

    private static ResponseEntity<PublishResponse> respond(PublishResponse r, boolean waited) {
        HttpStatus status;
        if (!waited) {
            status = HttpStatus.ACCEPTED;
        } else {
            status = switch (r.status()) {
                case CONFIRMED -> HttpStatus.OK;
                case UNROUTABLE -> HttpStatus.UNPROCESSABLE_ENTITY;
                default -> HttpStatus.SERVICE_UNAVAILABLE;
            };
        }
        return ResponseEntity.status(status).body(r);
    }
}
