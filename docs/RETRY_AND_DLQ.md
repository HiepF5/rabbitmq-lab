# RETRY_AND_DLQ — Retry, Exponential Backoff, DLX/DLQ

> Bản nháp, cần review.

## 1. Luồng (chỉ cho `lab.order.queue`)

```
lab.order.queue ── xử lý
 ├─ OK ─────────────────────────────► DB commit → basicAck
 ├─ lỗi tạm thời, retry < 3 ────────► republish lab.retry.exchange (retry.N) ──► CHỜ broker confirm ──► basicAck bản gốc
 │        └► lab.retry.queue.N (TTL 1s / 4s / 16s) ── hết hạn, dead-letter ──► lab.direct.exchange (key "order") ──► lab.order.queue
 ├─ lỗi vĩnh viễn (POISON) ─────────► basicNack(requeue=false) ──► lab.dlx.exchange ──► lab.dlq.queue
 └─ hết 3 lần retry ────────────────► basicNack(requeue=false) ──► lab.dlx.exchange ──► lab.dlq.queue
```

## 2. Quyết định thiết kế

| Quyết định | Lý do |
|---|---|
| 3 retry queue, TTL cố định 1s/4s/16s (nhân 4) | RabbitMQ chỉ expire message ở **đầu** queue. 1 queue với TTL từng message ⇒ message 16s chặn message 1s phía sau |
| Republish (app) cho retry, DLX (broker) cho DLQ | Retry cần đếm lần + backoff; DLQ cần atomic và có header `x-death` |
| **Confirm trước, ACK sau** | Không mất message nếu crash giữa 2 bước; đổi lại có thể **duplicate** → xử lý bằng idempotency (`IDEMPOTENCY.md`) |
| Cùng `messageId` qua mọi lần retry | Khử trùng + truy vết |
| Lỗi publish retry ⇒ `nack(requeue=true)` | Giữ message trong queue gốc thay vì mất |

Header: `x-retry-count`, `x-original-routing-key`. Retry queue dead-letter về key `order` cố định ⇒ retry hiện chỉ áp dụng cho order queue.

## 3. Quan sát

- Management UI → Queues: message đi qua `lab.retry.queue.1/2/3` rồi quay lại.
- Message trong DLQ: header `x-death[0]` có `reason` (`rejected` / `expired` / `maxlen` / `delivery_limit`), `queue` gốc, `count`.
- `GET /api/v1/received?queue=lab.order.queue` ghi mỗi lần giao: `ackAction` = `RETRY_SCHEDULED_n` → … → `ACK` hoặc `DLQ_EXHAUSTED`/`DLQ_POISON`.

## 4. Tạo lỗi

Header `x-test-scenario` (chỉ khi `lab.scenarios-enabled=true`, tức profile `lab`):

| Scenario | Hành vi |
|---|---|
| `FAIL` + `x-fail-times=N` | lỗi N lần đầu rồi thành công |
| `FAIL` + `x-fail-times=99` | luôn lỗi ⇒ hết retry ⇒ DLQ |
| `POISON` | lỗi vĩnh viễn ⇒ DLQ ngay, **không** retry |

Testcase: TC-RETRY-01 (gap 1s, 4s), TC-RETRY-02 (gap 1s, 4s, 16s → DLQ), TC-DLQ-01, TC-DLQ-02, TC-IDEM-05.

## 5. Quorum queue và poison

Quorum queue có `x-delivery-limit` (lab: 5): message bị giao lại quá giới hạn sẽ được broker dead-letter (`reason=delivery_limit`). Giao tổng cộng **6 lần** (1 lần đầu + 5 lần giao lại) — TC-QUORUM-01. Classic queue không có giới hạn này.

## 6. Xử lý DLQ

DLQ là nơi **người** xem xét: tìm nguyên nhân, sửa, rồi replay. Replay: `POST /api/v1/control/dlq/replay?max=&stripScenario=` (cần `X-Lab-Token`):

- Lấy từ DLQ bằng `basic.get` **không auto-ack**; đích là queue gần nhất làm message chết (từ `x-death`), **chỉ chấp nhận 4 queue nghiệp vụ** (order, payment, notification, audit).
- Republish qua `lab.replay.exchange` (direct, binding theo tên queue) ⇒ message về **đúng queue đã lỗi**, không fan-out sang queue khác và không thể trỏ tới exchange tùy ý do header giả mạo.
- **Chờ confirm và kiểm tra không bị return (unroutable) rồi mới ACK** khỏi DLQ. Lỗi hoặc không rõ đích ⇒ giữ lại trong DLQ (`failed`, `skippedNoOrigin`).
- Header `x-death*`, `x-retry-count` bị xóa để message bắt đầu vòng đời mới. Chỉ 1 replay tại một thời điểm (409), tối đa 200 message/lần.
- Replay có thể gây duplicate nếu crash giữa confirm và ACK — idempotency xử lý.

Testcase: TC-DLQ-05, 06, 07 (không nhân bản), 08 (đích giả mạo bị từ chối).

Poison ở notification/audit (classic, có DLX) bị reject không requeue → DLQ (TC-DLQ-03); JSON hỏng cũng vào DLQ (TC-DLQ-04).
