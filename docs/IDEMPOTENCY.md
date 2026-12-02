# IDEMPOTENCY — Duplicate Message và xử lý đúng-một-lần

> Bản nháp, cần review.

## 1. Vì sao có duplicate

RabbitMQ đảm bảo **at-least-once**. Duplicate đến từ:

| Nguồn | Testcase |
|---|---|
| Client gửi lại cùng message (NACK/timeout) | TC-IDEM-01 |
| Consumer commit xong nhưng chết trước ACK ⇒ giao lại | TC-IDEM-03, TC-RECOV-04 |
| Retry: confirm republish xong, chết trước ACK bản gốc | thiết kế `RETRY_AND_DLQ.md` |
| Mất kết nối giữa lúc ACK | TC-RECOV-02 |

## 2. Cơ chế

Khóa: `(message_id, consumer)` — `messageId` là AMQP property do producer sinh (UUID), `consumer` = `order-listener`.

```sql
BEGIN;
  INSERT INTO processed_message (message_id, consumer) VALUES (?, ?) ON CONFLICT DO NOTHING;  -- 0 dòng ⇒ DUPLICATE
  INSERT INTO order_effect (message_id) VALUES (?);                                          -- nghiệp vụ, cùng transaction
COMMIT;
-- chỉ sau COMMIT mới basicAck
```

| Thời điểm chết | Hậu quả | Kết quả |
|---|---|---|
| Trước COMMIT | rollback cả hai | giao lại ⇒ xử lý lại từ đầu |
| Sau COMMIT, trước ACK | giao lại | INSERT conflict ⇒ **bỏ qua nghiệp vụ, vẫn ACK** (`ACK_DUPLICATE_SKIPPED`) |

Hai transaction cùng chèn 1 khóa: transaction sau **chờ** transaction trước, rồi nhận 0 dòng ⇒ an toàn khi `concurrency > 1` (TC-IDEM-02: 10 bản trùng, 3 consumer ⇒ 1 hiệu ứng, 9 bị bỏ qua).

## 3. Kiểm chứng "đúng 1 lần"

`order_effect` **cố ý không có unique** trên `message_id`: nếu xử lý 2 lần sẽ thấy 2 dòng. Test kiểm `GET /api/v1/idempotency/messages/{id}` ⇒ `effectCount == 1`.

## 4. Giới hạn

- Idempotency dựa vào PostgreSQL ⇒ DB down ⇒ lỗi tạm thời ⇒ đi vào retry (TC-IDEM-05).
- Chỉ bảo vệ hiệu ứng **trong cùng DB transaction**. Hiệu ứng ra ngoài (gọi API, gửi email) cần khóa idempotency riêng phía bên nhận.
- `processed_message`: job nền dọn dòng quá `LAB_IDEMPOTENCY_RETENTION_HOURS` (mặc định 24h, chạy mỗi 10 phút); **retention phải lớn hơn thời gian message có thể nằm chờ/giao lại**, nếu không sẽ mất khả năng khử trùng. Thử bằng `POST /api/v1/control/idempotency/cleanup` (TC-IDEM-06).
- Message không có `messageId` hợp lệ ⇒ không thể khử trùng ⇒ đưa thẳng vào DLQ (`DLQ_INVALID_MESSAGE_ID`).
