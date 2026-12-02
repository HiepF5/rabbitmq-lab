-- Schema idempotency (ADR-07, ADR-09). Chạy mỗi lần khởi động, idempotent (IF NOT EXISTS).
-- Bảng nằm trong schema 'lab' (search_path của user ứng dụng — xem docker/postgres/01-init-consumer-db.sh).

-- Nguồn sự thật chống xử lý trùng: mỗi (message_id, consumer) chỉ được INSERT 1 lần.
CREATE TABLE IF NOT EXISTS processed_message (
    message_id   VARCHAR(64)  NOT NULL,
    consumer     VARCHAR(64)  NOT NULL,
    processed_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (message_id, consumer)
);

-- "Hiệu ứng nghiệp vụ" cố ý KHÔNG có unique trên message_id: nếu bị xử lý 2 lần sẽ thấy 2 dòng.
-- Test idempotency xác nhận mỗi message_id chỉ có đúng 1 dòng.
CREATE TABLE IF NOT EXISTS order_effect (
    id         BIGSERIAL    PRIMARY KEY,
    message_id VARCHAR(64)  NOT NULL,
    applied_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_order_effect_message_id ON order_effect (message_id);
