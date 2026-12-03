# ARCHITECTURE — RabbitMQ Lab (spec v2)

> Trạng thái: **Phase 1–12 đã triển khai và có testcase** (xem `TEST_CASES.md`). Phần chưa kiểm chứng/giới hạn: `KNOWN_LIMITATIONS.md`.
> Spec v2 (27/11/2026) **thay thế** spec v1: bỏ Redis, Prometheus/Grafana, Outbox, Testcontainers. Giữ PostgreSQL chỉ cho idempotency.
> Tài liệu là bản nháp, cần review.

---

## 1. Mục tiêu

Lab chạy local bằng Docker Compose, cho phép: gửi message qua Swagger → quan sát trên RabbitMQ Management UI → chủ động tạo lỗi (consumer lỗi/chậm/crash, broker restart, mất kết nối, duplicate) → kiểm chứng ACK/NACK, Retry, DLQ, Recovery, Failover, Throughput.

---

## 2. Kiến trúc tổng thể

```
 Developer ── Swagger / curl
     │
     ▼
┌──────────────────────────── network: rabbitmq-lab-net ─────────────────────────────┐
│                                                                                     │
│  producer-service :8081                                consumer-service :8082       │
│  ┌──────────────────────┐    AMQP 0-9-1 (user:         ┌──────────────────────────┐ │
│  │ api/ (REST, Swagger) │    lab_producer)             │ api/ (status, điều khiển)│ │
│  │ application/         │ ──── publish ─────►  ┌────┐  │ application/ (xử lý)     │ │
│  │ messaging/           │ ◄── confirm/return ──│ RMQ│──│ messaging/ (listener,    │ │
│  └──────────────────────┘                      │4.2 │  │   topology, retry/DLQ)   │ │
│                                                └────┘  └────────────┬─────────────┘ │
│                          rabbitmq :5672 / UI :15672                 │ JDBC          │
│                          rabbitmq-init (job tạo vhost/user)         ▼               │
│                                                         postgres :5432 (lab_consumer)│
└─────────────────────────────────────────────────────────────────────────────────────┘
```

| Thành phần | Trách nhiệm | Không làm |
|---|---|---|
| producer-service | REST → build message (messageId, correlationId, headers, TTL, priority, persistent) → publish có confirm + mandatory; batch publish; theo dõi trạng thái publish **in-memory có giới hạn** | Không có DB; không declare queue |
| consumer-service | **Owner topology** (exchange/queue/binding/DLX/retry); consume; ACK/NACK/Reject/Requeue; prefetch/concurrency; retry backoff; DLQ; idempotency | Không gọi REST sang producer |
| RabbitMQ 4.2 | Routing, lưu trữ, TTL, dead-letter, quorum replication | — |
| rabbitmq-init | Job chạy 1 lần: tạo vhost `lab`, user producer/consumer với quyền tối thiểu | — |
| PostgreSQL 16 | Bảng `processed_message` (unique `message_id + consumer`) — nguồn sự thật chống xử lý trùng | — |

Hai service **deploy độc lập** (image, container, cấu hình riêng) và **chỉ giao tiếp qua RabbitMQ**.

---

## 3. Công nghệ

| Công nghệ | Phiên bản | Ghi chú |
|---|---|---|
| Java | 21 | |
| Spring Boot | 3.5.16 | ⚠ Dòng 3.5 hết hỗ trợ OSS từ 06/2026 — chấp nhận cho lab |
| Spring AMQP | theo BOM Boot | |
| Maven | 3.9 | Build trong container (`maven:3.9-eclipse-temurin-21`) |
| RabbitMQ | `rabbitmq:4.2-management` | Plugin: `rabbitmq_management` |
| PostgreSQL | `postgres:16-alpine` | Chỉ consumer dùng |
| springdoc-openapi | 2.8.9 | Swagger UI |
| Docker Compose | v2 | |

Bỏ so với spec v1: Redis, Prometheus, Grafana, Flyway, Testcontainers, Outbox. Schema DB tạo bằng `schema.sql` (`CREATE TABLE IF NOT EXISTS`). Throughput đo bằng Management UI/HTTP API và Actuator `metrics` — số liệu thật, không giả lập.

---

## 4. Cấu trúc thư mục

```
rabbitmq-lab/
├── docker-compose.yml              # single node (Phase 2)
├── docker-compose.cluster.yml      # 3 node (Phase 10)
├── .env.example                    # mẫu biến môi trường — copy thành .env
├── pom.xml                         # parent POM
├── docker/
│   ├── rabbitmq/  rabbitmq.conf, enabled_plugins, init-lab.sh
│   └── postgres/  01-init-consumer-db.sh
├── producer-service/  Dockerfile, pom.xml, src/main/java/com/fss/lab/producer/
│   ├── api/ (controller, dto)  application/ (service)  messaging/ (RabbitTemplate, callback)
│   ├── config/  common/ (exception, MDC, filter)
├── consumer-service/  (cùng layout + persistence/ cho idempotency)
├── docs/
└── scripts/                        # tạo lỗi, reset môi trường, đo tải
```

Layered Architecture: `api` (chỉ HTTP) → `application` (nghiệp vụ) → `messaging` / `persistence` (hạ tầng).

---

## 5. Topology RabbitMQ (thiết kế — Phase 3, 6, 9)

### 5.1. Exchange

| Exchange | Type | Lý do |
|---|---|---|
| `lab.direct.exchange` | direct | Routing chính xác: `order`, `payment` |
| `lab.fanout.exchange` | fanout | Broadcast tới notification + audit |
| `lab.topic.exchange` | topic | Pattern `order.*.created`, `#.audit` |
| `lab.headers.exchange` | headers | Routing theo header `x-match=all/any` |
| `lab.retry.exchange` | direct | Đích republish khi retry (key `retry.1/2/3`) |
| `lab.dlx.exchange` | direct | Dead-letter cuối (broker-side) |

### 5.2. Queue

| Queue | Kiểu | Thuộc tính | Testcase |
|---|---|---|---|
| `lab.order.queue` | classic durable | DLX → `lab.dlx.exchange` | ACK/NACK, retry, DLQ, idempotency |
| `lab.payment.queue` | quorum | DLX, `x-delivery-limit` | Quorum, ordering |
| `lab.notification.queue` | classic durable | DLX → `lab.dlx.exchange` (poison, JSON hỏng → DLQ) | Fanout, TC-DLQ-03/04 |
| `lab.audit.queue` | classic durable | DLX → `lab.dlx.exchange` | Fanout + topic, TC-DLQ-03/04 |
| `lab.retry.queue.1/.2/.3` | classic durable | `x-message-ttl` 1s/4s/16s, DLX → `lab.direct.exchange` | Exponential backoff |
| `lab.dlq.queue` | classic durable | — | Poison message |
| `lab.ttl.queue` | classic durable | `x-message-ttl`, `x-expires` (queue TTL), DLX | Message TTL vs Queue TTL |
| `lab.priority.queue` | classic durable | `x-max-priority=10` | Priority |
| `lab.maxlength.queue` | classic durable | `x-max-length`, `x-overflow` | Max length |
| `lab.transient.queue` | classic **non-durable** | — | Durable vs non-durable |
| `lab.auto-delete.queue` | classic | auto-delete | Auto-delete |
| `lab.exclusive.queue.*` | classic | exclusive | Exclusive |

**Đã chốt:** 3 retry queue theo tầng. Lý do: RabbitMQ chỉ cho message hết hạn khi message đó ở đầu queue. Nếu dùng 1 queue với TTL riêng từng message, message 16s ở đầu sẽ chặn message 1s phía sau.

### 5.3. Phân biệt khái niệm dễ nhầm

| Khái niệm | Khác biệt |
|---|---|
| Durable Queue / Persistent Message | Durable = **định nghĩa queue** còn sau restart. Persistent (`deliveryMode=2`) = **nội dung message** ghi đĩa. Cần cả hai |
| Publisher Confirm / Routing / Consumer ACK | Confirm: broker nhận trách nhiệm. Routing: có queue khớp (`mandatory` + Return). ACK: consumer xử lý xong. Confirm ≠ đã xử lý |
| RabbitMQ autoAck / Spring `AUTO` | RabbitMQ autoAck = Spring **`NONE`** (xóa ngay khi gửi). Spring `AUTO` = container ACK sau khi listener return, NACK khi ném exception |
| Requeue / Dead-letter | `requeue=true` → quay lại queue (nguy cơ lặp vô hạn). `requeue=false` + DLX → dead-letter |
| Broker DLX / App republish | Broker: atomic, có header `x-death`. App republish: linh hoạt, không atomic → confirm trước, ACK sau, chấp nhận duplicate |

### 5.4. Lưu ý RabbitMQ 4.x

- Classic mirrored queue đã bị gỡ → HA dùng Quorum Queue.
- Queue non-durable + non-exclusive là deprecated feature → `rabbitmq.conf` cho phép tường minh (`deprecated_features.permit.transient_nonexcl_queues = true`) chỉ để thực hành.
- Global QoS deprecated → chỉ dùng prefetch per-consumer.
- `consumer_timeout` lab đặt 5 phút (mặc định 30 phút).

---

## 6. Message contract

```json
{
  "messageId": "UUID — AMQP property message_id (khóa idempotency)",
  "correlationId": "UUID — AMQP property correlation_id",
  "type": "ORDER_CREATED",
  "occurredAt": "2026-11-27T09:00:00Z",
  "payload": { "orderId": "SYN-0001", "amount": 1000000 }
}
```
Header: `x-retry-count`, `x-original-routing-key`, `x-test-scenario` (`FAIL` / `SLOW` / `POISON` — chỉ hiệu lực ở profile `lab`). Chỉ dùng dữ liệu synthetic.

---

## 7. Luồng chính (thiết kế)

### 7.1. Publish có xác nhận (Phase 5)
`REST → PublishService → RabbitTemplate (CorrelationData)` → ReturnCallback (UNROUTABLE) / ConfirmCallback ack (CONFIRMED) / nack hoặc timeout (retry có giới hạn → FAILED).

### 7.2. Retry & DLQ (Phase 6)
```
lab.order.queue → xử lý
 ├─ OK → ghi processed_message (DB) → basicAck
 ├─ Lỗi tạm thời, retry < 3 → publish lab.retry.exchange (retry.N, có confirm) → confirm OK → basicAck gốc
 │      → lab.retry.queue.N (TTL 1s/4s/16s) → hết hạn → DLX → lab.direct.exchange (routing key gốc)
 └─ Lỗi vĩnh viễn hoặc retry = 3 → basicNack(requeue=false) → lab.dlx.exchange → lab.dlq.queue
```
Rủi ro đã biết: crash sau confirm retry, trước ACK gốc → duplicate → idempotency xử lý.

### 7.3. Idempotency (Phase 7)
`DB TX: INSERT processed_message(message_id, consumer) UNIQUE + xử lý → COMMIT → basicAck`.
Commit xong nhưng chết trước ACK → redelivery → vi phạm unique → bỏ qua và ACK. Chết trước commit → rollback → xử lý lại.

---

## 8. Quyết định kỹ thuật (ADR)

| ID | Quyết định | Lý do |
|---|---|---|
| ADR-01 | Spring Boot 3.5.16 | Yêu cầu 3.x; ghi nhận rủi ro EOL OSS |
| ADR-02 | Không có module chung giữa 2 service | Deploy độc lập; contract là JSON |
| ADR-03 | consumer owner queue/binding; producer chỉ declare exchange | Một nguồn sự thật; producer chạy được khi consumer tắt → minh hoạ unroutable |
| ADR-04 | Mặc định MANUAL ACK; có container factory `AUTO` và `NONE` | So sánh 3 chế độ |
| ADR-05 | `publisher-confirm-type=correlated`, `publisher-returns=true`, `mandatory=true` | Async, theo dõi từng message |
| ADR-06 | Retry = app republish theo 3 tầng TTL; DLQ = broker DLX | Không chặn thread, không mất khi crash, không lặp nóng |
| ADR-07 | Idempotency bằng PostgreSQL unique constraint | Cùng transaction với xử lý → sống qua crash |
| ADR-08 | Producer không DB; trạng thái publish lưu in-memory có giới hạn | Spec v2 không yêu cầu; mất khi restart producer (ghi rõ trong testcase) |
| ADR-09 | Schema bằng `schema.sql`, không Flyway | Spec v2 tối giản |
| ADR-10 | Recovery dùng `CachingConnectionFactory` + listener `recoveryBackOff` exponential có trần | Tránh 2 cơ chế chồng nhau, chống reconnect storm |
| ADR-11 | Endpoint tạo lỗi chỉ ở profile `lab` + header `X-Lab-Token` | Zero Trust |
| ADR-12 | `docker-compose.yml` đặt ở thư mục gốc | `docker compose up` đọc `.env` tự động, dễ dùng |
| ADR-13 | Vhost/user tạo bằng job `rabbitmq-init` (Management HTTP API) | Không cần hash mật khẩu trong `definitions.json`; credential chỉ từ env |
| ADR-14 | 3 user RabbitMQ: admin / producer / consumer, quyền tối thiểu | Producer không đọc được queue; consumer chỉ thao tác tài nguyên `lab.*` |
| ADR-15 | Cluster 3 node ở file compose riêng | Tách rõ cổng/volume |
| ADR-16 | Mô phỏng xử lý chậm bằng component chỉ có ở profile `lab` | Ngoại lệ có chủ đích với quy tắc "không Thread.sleep trong production code" |

---

## 9. Bảo mật (mức lab)

- Không dùng `guest`; mọi credential từ `.env` (gitignored); compose dừng ngay nếu thiếu biến (`${VAR:?}`); job init từ chối mật khẩu `CHANGE_ME`.
- User Postgres ứng dụng không phải superuser, chỉ sở hữu schema `lab`.
- Container ứng dụng chạy user không phải root.
- Cổng 5672/15672/5432 publish ra host chỉ cho lab. Production: không expose, bật TLS.

---

## 10. Kế hoạch phase (spec v2)

| Phase | Nội dung | Trạng thái |
|---|---|---|
| 1 | Skeleton multi-module | Xong, PASS |
| 2 | Kiến trúc v2 + Docker Compose (RabbitMQ, PostgreSQL, init) | Xong, PASS (trừ TC-INFRA-05) |
| 3 | Topology + Producer publish 4 loại exchange + Consumer nhận cơ bản | Xong, PASS |
| 4 | ACK modes, NACK/Reject/Requeue, Prefetch, Concurrency | Xong, PASS |
| 5 | Publisher Confirm, Mandatory/Return, Persistent, Batch | Xong, PASS |
| 6 | Retry, Exponential Backoff, DLX/DLQ | Xong, PASS |
| 7 | Idempotency + Duplicate detection (PostgreSQL) | Xong, PASS |
| 8 | Connection Recovery, Consumer/Producer crash, RabbitMQ restart | Xong, PASS |
| 9 | TTL, Priority, Max Length, Durable/Transient/Auto-delete/Exclusive, Classic vs Quorum | Xong, PASS |
| 10 | Cluster 3 node + Failover | Xong, PASS |
| 11 | Performance & Throughput | Xong, PASS |
| 12 | DLX notification/audit, replay DLQ, dọn idempotency, HAProxy, TLS, rà soát bảo mật, tài liệu | Xong, PASS (bản nháp, cần review) |

---

## 11. Quyết định bổ sung sau Phase 11

| ID | Quyết định | Lý do |
|---|---|---|
| ADR-17 | Producer chỉ chuyển tiếp header điều khiển (`x-test-scenario`, `x-process-ms`, `x-fail-times`) khi `lab.scenarios-enabled=true`; luôn loại `x-retry-count`, `x-original-routing-key` | Token chỉ bảo vệ `/control`; nếu header đi qua REST không kiểm soát thì ai gọi được API cũng làm crash consumer (phát hiện khi review) |
| ADR-18 | Mọi endpoint ghi/xóa nằm dưới `/api/v1/control/**` + `X-Lab-Token`; cổng publish ra host chỉ bind `127.0.0.1` | Zero Trust mức lab; API publish/GET vẫn không xác thực (giới hạn đã biết) |
| ADR-19 | Kịch bản crash dùng chốt chặn trong DB (không dùng cờ `redelivered`) | Cờ `redelivered` quan sát thấy không ổn định → crash lặp tới hết restart budget của Docker |
| ADR-20 | Replay DLQ: `basic.get` không auto-ack → republish mandatory + chờ confirm → mới ACK; message không rõ đích giữ lại và chỉ trả lại sau vòng lặp | Không mất message; tránh lấy lặp chính message vừa requeue |
| ADR-21 | `processed_message` dọn theo retention (mặc định 24h) | Bảng tăng mãi; retention phải > thời gian message có thể nằm chờ |
| ADR-22 | HAProxy (TCP) trước cluster; app nối `haproxy:5672` | Failover tập trung, loại node chết bằng health check; vẫn hỗ trợ failover phía client |
| ADR-23 | TLS cho AMQP bằng CA tự ký, server-auth, tắt plaintext (override `docker-compose.tls.yml`); chỉ single-node | Đủ để thực hành và kiểm chứng; CA/secret production là quyết định riêng |
| ADR-24 | `missingQueuesFatal=false` + backoff cho mọi container factory | Queue tạm thời vắng (node chết, bầu leader) không được dừng listener vĩnh viễn |
| ADR-25 | Đổi tham số queue ⇒ phải xóa queue cũ/reset volume | RabbitMQ không cho đổi argument queue đã có (`PRECONDITION_FAILED`) |
| ADR-26 | Xác thực API bằng `X-Api-Key` **opt-in** (`LAB_API_KEY`), fail-closed với giá trị mẫu | Lớp phòng thủ của service; xác thực người dùng thật để gateway (Kong) đảm nhiệm. Mặc định tắt để không phá cách dùng lab |
| ADR-27 | AMQP mTLS (single-node): `verify_peer` + `fail_if_no_peer_cert`; mỗi service một chứng chỉ client riêng | Zero Trust giữa service ↔ broker; vẫn giữ username/password |
| ADR-28 | **Cập nhật 02/12/2026 (chủ dự án): không có IdP, dùng key tĩnh (API key opt-in hoặc Kong key-auth). Ngoại lệ Zero Trust CHỈ cho lab; chế độ không-lab bắt buộc API key (TC-NOLAB-04).** Quyết định trước đó (xác thực qua gateway) được thay thế: dùng API key opt-in nếu cần. Kong chỉ còn là ví dụ tuỳ chọn. Nội dung cũ: xác thực người dùng do API gateway (Kong) đảm nhiệm; service chỉ tin gateway (X-Api-Key nội bộ) và mTLS giữa service ↔ broker | Phù hợp stack FSS (Kong OSS); tránh nhúng IdP vào từng service. Hiện thực hoá cho lab: `docker-compose.kong.yml` (key-auth, TC-GW-01..06) |
| ADR-29 | **Quyết định chủ dự án:** không làm metrics/dashboard (Prometheus/Grafana) — lab để học, dùng Management UI + Actuator; **CA tự ký** cho lab, đổi sang CA nội bộ FSS khi có | Giữ lab gọn; tránh tự tạo CA "như thật" |
| ADR-30 | Giao tiếp giữa các node RabbitMQ mã hóa bằng `inet_tls` (`inter_node_tls.config`, `verify_peer` hai phía); chứng chỉ server có cả `serverAuth` và `clientAuth` | Hoàn tất TLS cho cluster (AMQP, Management, inter-node) |
| ADR-31 | Service chạy với uid cố định 10001; khóa client TLS thuộc uid đó, quyền 600 | Bỏ quyền 644 của khóa; cần bind mount giữ được owner (ngoại lệ: `LAB_KEY_MODE=644`) |
