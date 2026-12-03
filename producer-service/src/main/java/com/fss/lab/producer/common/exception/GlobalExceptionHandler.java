package com.fss.lab.producer.common.exception;

import com.fss.lab.producer.common.MdcKeys;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Xử lý exception tập trung cho toàn bộ REST API.
 *
 * <p>Quy tắc: lỗi do CLIENT (validate, sai định dạng, route/phương thức lạ, thiếu header) trả 4xx; lỗi broker không khả dụng trả 503;
 * chỉ lỗi không lường trước mới trả 500 (log đầy đủ phía server, client chỉ nhận thông điệp chung).</p>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidation(MethodArgumentNotValidException ex) {
        List<String> details = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .toList();
        return build(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request không hợp lệ", details);
    }

    /** Không kết nối/gửi được tới broker (AmqpConnectException, AmqpIOException...). Không lộ chi tiết nội bộ. */
    @ExceptionHandler(org.springframework.amqp.AmqpException.class)
    public ResponseEntity<ApiError> handleBroker(org.springframework.amqp.AmqpException ex) {
        log.error("Broker không khả dụng: {}", ex.toString());
        return build(HttpStatus.SERVICE_UNAVAILABLE, "BROKER_UNAVAILABLE",
                "Không gửi được tới RabbitMQ (broker down hoặc mất kết nối)", List.of(ex.getClass().getSimpleName()));
    }

    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    public ResponseEntity<ApiError> handleStatus(org.springframework.web.server.ResponseStatusException ex) {
        HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;   // mã không chuẩn
        }
        return build(status, status.name(), ex.getReason() == null ? status.getReasonPhrase() : ex.getReason(), List.of());
    }

    /** Route không tồn tại (vd control API ở profile không-lab) phải là 404, không phải 500. */
    @ExceptionHandler({org.springframework.web.servlet.resource.NoResourceFoundException.class,
            org.springframework.web.servlet.NoHandlerFoundException.class})
    public ResponseEntity<ApiError> handleNotFound(Exception ex) {
        return build(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy", List.of());
    }

    @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiError> handleMethod(org.springframework.web.HttpRequestMethodNotSupportedException ex) {
        return build(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "Phương thức không được hỗ trợ", List.of());
    }

    /** Lỗi do CLIENT (sai Content-Type, JSON hỏng, tham số sai kiểu/thiếu) phải là 4xx, không được là 500. */
    @ExceptionHandler(org.springframework.web.HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiError> handleMediaType(org.springframework.web.HttpMediaTypeNotSupportedException ex) {
        return build(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "Content-Type không được hỗ trợ (cần application/json)", List.of());
    }

    @ExceptionHandler({org.springframework.http.converter.HttpMessageNotReadableException.class,
            org.springframework.web.bind.MissingServletRequestParameterException.class,
            org.springframework.web.bind.MissingRequestHeaderException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ApiError> handleBadRequest(Exception ex) {
        return build(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "Request không hợp lệ (body/tham số sai định dạng)", List.of());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception ex) {
        // Log đầy đủ phía server, client chỉ nhận thông điệp chung.
        log.error("Unhandled exception", ex);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Lỗi hệ thống", List.of());
    }

    private ResponseEntity<ApiError> build(HttpStatus status, String code, String message, List<String> details) {
        ApiError body = new ApiError(Instant.now(), status.value(), code, message,
                MDC.get(MdcKeys.CORRELATION_ID), details);
        return ResponseEntity.status(status).body(body);
    }
}
