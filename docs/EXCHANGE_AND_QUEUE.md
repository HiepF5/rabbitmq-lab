# EXCHANGE_AND_QUEUE — Exchange, Queue, Binding, thuộc tính queue

> Bản nháp, cần review. Topology do **consumer-service** khai báo (`TopologyConfig`); producer chỉ declare 4 exchange chính.

## 1. Bốn loại exchange

| Exchange | Quy tắc | Binding trong lab | Testcase |
|---|---|---|---|
| `lab.direct.exchange` | routing key khớp **chính xác** | `order`→order.queue, `payment`→payment.queue, `ack.auto`, `ack.none`, `ttl`, `priority`, `maxlen`, … | TC-ROUTE-01..03 |
| `lab.fanout.exchange` | gửi tới **mọi** queue bind, bỏ qua routing key | notification, audit | TC-ROUTE-04 |
| `lab.topic.exchange` | `*` = đúng 1 từ, `#` = 0..n từ | `order.*.created`→notification; `#.audit`→audit; `order.#`→order | TC-ROUTE-05..07 |
| `lab.headers.exchange` | khớp theo header; `x-match=all` / `any` | order: `type=order & region=vn` (all); notification: `vip=true \| channel=sms` (any) | TC-ROUTE-08..10 |

`order.vn.hcm.created` **không** khớp `order.*.created` (3 từ giữa) nhưng khớp `order.#` → TC-ROUTE-06.

## 2. Queue và thuộc tính

| Queue | Kiểu | Thuộc tính | Chứng minh |
|---|---|---|---|
| `lab.order.queue` | classic durable | DLX; manual ACK; retry | TC-ACK-*, TC-RETRY-*, TC-IDEM-* |
| `lab.payment.queue` | **quorum** | `x-delivery-limit=5`, DLX | TC-QUORUM-01, TC-FAIL-01 |
| `lab.notification.queue`, `lab.audit.queue` | classic durable | DLX → DLQ (poison, JSON hỏng) | TC-ROUTE, TC-DLQ-03/04 |
| `lab.retry.queue.1/2/3` | classic durable | `x-message-ttl` 1s/4s/16s, DLX→direct (key `order`) | TC-RETRY-01/02 |
| `lab.dlq.queue` | classic durable | đích của `lab.dlx.exchange` | TC-DLQ-01/02 |
| `lab.ttl.queue` | durable | `x-message-ttl=5000` + DLX | TC-TTL-01/02 |
| `lab.queue-ttl.queue` | durable | `x-expires=20000` (xóa **queue**) | TC-TTL-03 |
| `lab.priority.queue` | durable | `x-max-priority=10` | TC-PRIO-01 |
| `lab.maxlength.queue` | durable | `x-max-length=5`, drop-head + DLX | TC-MAXLEN-01 |
| `lab.maxlength.reject.queue` | durable | `x-max-length=5`, `reject-publish` | TC-MAXLEN-02 |
| `lab.transient.queue` | **non-durable** | mất khi broker restart | TC-DUR-01 |
| `lab.auto-delete.queue` | non-durable, auto-delete | xóa khi consumer cuối rời | TC-AUTODEL-01 |
| `lab.exclusive.queue` | non-durable, **exclusive** | gắn với connection của consumer | TC-EXCL-01 |
| `lab.ack.auto.queue`, `lab.ack.none.queue` | durable | so sánh chế độ ACK | TC-ACK-05/06 |

## 3. Phân biệt các loại TTL / giới hạn

| Cơ chế | Tác động | Khi chạm | Quan sát |
|---|---|---|---|
| Message TTL (queue `x-message-ttl`) | từng message | dead-letter (`reason=expired`) | TC-TTL-01 |
| Per-message `expiration` | 1 message | hiệu lực = **min**(message, queue) | TC-TTL-02 (2s < 5s) |
| Queue TTL `x-expires` | **cả queue** biến mất | queue bị xóa nếu không dùng | TC-TTL-03 |
| `x-max-length` drop-head | bỏ message **cũ nhất** | dead-letter `reason=maxlen` | TC-MAXLEN-01 |
| `x-max-length` reject-publish | từ chối message **mới** | publisher nhận **NACK** | TC-MAXLEN-02 |

Lưu ý: RabbitMQ chỉ expire message ở **đầu** queue → vì vậy retry dùng 3 queue với TTL cố định chứ không dùng 1 queue với TTL từng message (xem `RETRY_AND_DLQ.md`).

## 4. Lưu ý RabbitMQ 4.x

- Queue non-durable + non-exclusive là *deprecated feature*; lab bật tường minh `deprecated_features.permit.transient_nonexcl_queues=true` chỉ để thực hành.
- Classic mirrored queue đã bị gỡ → dùng quorum queue cho HA.
- Priority không dùng cho quorum queue theo cách `x-max-priority` của classic.
