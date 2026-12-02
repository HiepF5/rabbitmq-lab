# ACK_AND_CONFIRM — Publisher Confirm, Return, Consumer ACK/NACK, Prefetch

> Bản nháp, cần review.

## 1. Phía producer

| Cơ chế | Cấu hình | Ý nghĩa |
|---|---|---|
| Publisher Confirm | `publisher-confirm-type: correlated` | broker `ack`/`nack` từng message (theo `CorrelationData` = messageId) |
| Mandatory + Return | `template.mandatory: true`, `publisher-returns: true` | không có queue khớp → broker trả `basic.return` (312 NO_ROUTE) **trước** khi ack |
| Persistent | `delivery_mode=2` | ghi đĩa (cần queue durable) |

Trạng thái trong `PublishTracker`: `CONFIRMED`, `UNROUTABLE` (broker vẫn ack nhưng bỏ message), `NACKED`, `TIMEOUT` (không xác định — có thể đã tới broker).

API: `POST /api/v1/publish/{direct|fanout|topic|headers}?waitConfirm=true` → `200 CONFIRMED` · `422 UNROUTABLE` · `503 NACKED/TIMEOUT/BROKER_UNAVAILABLE`.
Testcase: TC-CONFIRM-01..03, TC-BATCH-01/02, TC-MAXLEN-02 (NACK do `reject-publish`), TC-RECOV-06a.

Producer **không** tự retry khi NACK/TIMEOUT. Client phải gửi lại; nếu gửi lại cần cùng `messageId` để consumer khử trùng.

## 2. Phía consumer — ba chế độ ACK

| Spring | RabbitMQ | Hành vi | Queue lab | Testcase |
|---|---|---|---|---|
| `NONE` | `autoAck=true` | broker **xóa message ngay khi gửi** → lỗi = **mất** | `lab.ack.none.queue` | TC-ACK-06 |
| `AUTO` | manual ack do container | return ⇒ ack; exception ⇒ nack + **requeue** | `lab.ack.auto.queue`, payment/notification/audit | TC-ACK-05 |
| `MANUAL` | listener tự ack | toàn quyền | `lab.order.queue` | TC-ACK-01..04 |

## 3. Các thao tác trong MANUAL

| Thao tác | Kết quả | Scenario | Testcase |
|---|---|---|---|
| `basicAck` | xóa khỏi queue | `OK` | TC-ACK-01 |
| `basicNack(requeue=true)` / `basicReject(requeue=true)` | quay lại queue, được giao lại (cờ `redelivered=true`; lưu ý: cờ này có thể mất tác dụng trên queue từng mất message transient khi broker restart — xem `KNOWN_LIMITATIONS.md`) | `NACK_REQUEUE`, `REJECT_REQUEUE` | TC-ACK-02 |
| `basicNack(requeue=false)` / `basicReject(requeue=false)` | dead-letter → DLQ | `NACK_DROP`, `REJECT_DROP` | TC-ACK-03 |
| không làm gì | `unacked` tới khi channel đóng, rồi giao lại | `NO_ACK` | TC-ACK-04 |

`nack` khác `reject` ở chỗ `nack` có thể xử lý nhiều delivery tag một lúc (`multiple`).

## 4. Prefetch & Concurrency

- **Prefetch** = số message `unacked` tối đa cho mỗi consumer. Thấp ⇒ công bằng, chậm; cao ⇒ nhanh nhưng một consumer chậm giữ nhiều message.
- **Concurrency** = số consumer (thread) song song trong 1 container.
- Quan sát: `messages_unacknowledged` trên Management UI = `prefetch × consumer` khi queue còn dồn. TC-PREFETCH-01 (1 → 4), TC-CONC-01 (3 thread, 9 message × 0,5s xong ~1,7s thay vì ~4,5s).
- Đổi lúc chạy: `POST /api/v1/control/listeners/order-listener/tuning?prefetch=..&concurrency=..` (cần `X-Lab-Token`).
- Concurrency > 1 ⇒ **không còn đảm bảo thứ tự** xử lý.

## 5. Cạm bẫy

- Quên ack ⇒ `unacked` tăng mãi; `consumer_timeout` (lab: 5 phút) sẽ đóng channel.
- Spring `AUTO` + lỗi vĩnh viễn ⇒ requeue **vô hạn** trên classic queue. Đó là lý do lab dùng retry có giới hạn (classic) và `x-delivery-limit` (quorum).
- `redelivered` chỉ là gợi ý và **có thể sai** (đã tái hiện: queue durable mất message transient khi broker restart ⇒ cờ luôn `false`). Đừng dùng nó làm khóa idempotency — dùng `messageId`.
