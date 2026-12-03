# FEATURES — Danh mục tính năng của RabbitMQ Lab

> Bản nháp, cần review. Mỗi tính năng ghi **cách dùng** và **testcase chứng minh** (`docs/TEST_CASES.md`). Tính năng không có testcase được đánh dấu rõ.
> Ký hiệu: ✅ đã kiểm chứng bằng testcase · ⚠️ có code nhưng kiểm chứng một phần · ❌ chưa làm / chưa kiểm chứng.

## 1. Tổng quan

Hai service Spring Boot **độc lập** (Java 21, Boot 3.5.16, Maven) giao tiếp duy nhất qua RabbitMQ 4.2, chạy bằng Docker Compose.

| Thành phần | Vai trò |
|---|---|
| `producer-service` (:8081) | REST → publish có confirm/return, batch, theo dõi trạng thái publish |
| `consumer-service` (:8082) | Owner topology; consume, ACK/NACK, retry, DLQ, idempotency (PostgreSQL), điều khiển lỗi |
| RabbitMQ (single node hoặc cluster 3 node) | Định tuyến, lưu trữ, TTL, dead-letter, quorum |
| PostgreSQL 16 | Chống xử lý trùng (chỉ consumer dùng) |
| `rabbitmq-init` | Job tạo vhost `lab` + 3 user quyền tối thiểu |

Kiến trúc phân tầng `api → application → messaging / persistence`. Cấu hình hoàn toàn qua biến môi trường (`.env`), không hardcode credential.

## 2. Hạ tầng

| Tính năng | Chi tiết | Kiểm chứng |
|---|---|---|
| Docker Compose single node | RabbitMQ + init + PostgreSQL + producer + consumer, healthcheck, thứ tự phụ thuộc | ✅ TC-INFRA-01 |
| Management UI | `:15672`, user admin riêng, không dùng `guest` | ✅ TC-INFRA-02 |
| Quyền tối thiểu | producer chỉ declare/publish exchange `lab.*.exchange`, không đọc queue; consumer chỉ `lab.*` | ✅ TC-INFRA-03 |
| Fail-fast cấu hình | thiếu biến → compose dừng; mật khẩu `CHANGE_ME` bị từ chối; mật khẩu chứa `"`/`\` bị từ chối | ✅ TC-INFRA-04/05 |
| PostgreSQL user riêng | không superuser, chỉ sở hữu schema `lab` | ✅ TC-INFRA-06 |
| Dữ liệu bền qua restart | volume cho RabbitMQ/PostgreSQL | ✅ TC-INFRA-07 |
| Cluster 3 node | `docker-compose.cluster.yml`, `classic_config`, `pause_minority`; HAProxy (TCP) phía trước, hoặc client-side failover qua `RABBITMQ_ADDRESSES` | ✅ TC-CLUSTER-01/02, TC-LB-01 |
| mTLS cho AMQP + Management HTTPS | `docker-compose.tls.yml` (single-node) và `docker-compose.cluster.tls.yml` (cluster, HAProxy chuyển tiếp TCP); broker bắt buộc chứng chỉ client; HTTP bị tắt | ✅ TC-TLS-01..06, TC-CTLS-01..08 |
| Xác thực API opt-in | `LAB_API_KEY` + `docker-compose.apikey.yml`: `/api/**` (trừ `/control`) cần `X-Api-Key` | ✅ TC-AUTH-01..06 |
| API gateway Kong | Kong OSS DB-less: xác thực ở gateway (`X-Gateway-Key`), service chỉ tin gateway (`X-Api-Key` nội bộ), `/control` không expose | ✅ TC-GW-01..06 |
| Cổng bind localhost | mọi cổng publish ra host chỉ `127.0.0.1` | ✅ TC-SEC-06 |
| Logging có ngữ cảnh | MDC: messageId, correlationId, exchange, routingKey, queue, retry, ack; `X-Correlation-Id` được chuẩn hóa chống log injection | ✅ TC-SKEL-02 |
| Swagger UI | cả hai service `/swagger-ui.html` | ⚠️ có, không có testcase tự động |

## 3. Producer

### 3.1 Publish
| Tính năng | Cách dùng | Kiểm chứng |
|---|---|---|
| 4 loại exchange | `POST /api/v1/publish/{direct\|fanout\|topic\|headers}` | ✅ TC-ROUTE-01..11 |
| Message ID / Correlation ID | `messageId` UUID tự sinh (hoặc ép qua `messageId` để gửi trùng); `correlationId` lấy từ `X-Correlation-Id` | ✅ TC-ROUTE (khớp messageId), TC-IDEM-01 |
| Persistent / transient | `persistent` (mặc định true) | ✅ TC-PERSIST-01, TC-PERF-01 |
| Routing key, headers tùy chỉnh | `routingKey`, `headers` | ✅ TC-ROUTE-08..10 |
| TTL / priority theo message | `expirationMs`, `priority` (0..10) | ✅ TC-TTL-02, TC-PRIO-01 |
| Batch publish | `POST /api/v1/publish/batch` (≤ 10 000), trả thống kê trạng thái + msg/s | ✅ TC-BATCH-01/02, TC-PERF-01 |
| Validation | routingKey/type/payload/headers có giới hạn; payload ≤ 64 KB → 413 | ✅ TC-ROUTE-11, TC-SEC-04 |

### 3.2 Độ tin cậy
| Tính năng | Chi tiết | Kiểm chứng |
|---|---|---|
| Publisher Confirm | `correlated`; `waitConfirm=true` → 200 `CONFIRMED` | ✅ TC-CONFIRM-01 |
| Mandatory + Return | không có queue khớp → 422 `UNROUTABLE` (`basic.return 312`) | ✅ TC-CONFIRM-02, TC-BATCH-02 |
| NACK | queue đầy `reject-publish` → `NACKED` | ✅ TC-MAXLEN-02 |
| Trạng thái publish | `GET /status/{id}`, `GET /status?state=`; `PENDING → CONFIRMED/UNROUTABLE/NACKED/TIMEOUT` (in-memory, có giới hạn) | ✅ TC-CONFIRM-03 |
| Connection recovery | broker down → 503 `BROKER_UNAVAILABLE`, broker lên lại tự gửi được không cần restart | ✅ TC-RECOV-01, 06 |
| Failover cluster | thử lần lượt các node | ✅ TC-FAIL-04 |
| Tự retry khi NACK/TIMEOUT | **không có** — client phải gửi lại | ❌ (thiết kế) |

## 4. Consumer

### 4.1 Topology (consumer là owner)
| Nhóm | Thành phần | Kiểm chứng |
|---|---|---|
| Exchange | direct, fanout, topic, headers, retry, dlx | ✅ TC-ROUTE |
| Queue nghiệp vụ | `order` (classic), `payment` (**quorum**), `notification`, `audit` | ✅ TC-ROUTE, TC-QUORUM-01 |
| Retry / DLQ | `retry.queue.1/2/3` (TTL 1s/4s/16s), `dlq.queue` | ✅ TC-RETRY, TC-DLQ |
| Thuộc tính queue | TTL message, TTL queue (`x-expires`), priority, max-length (drop-head / reject-publish), non-durable, auto-delete, exclusive | ✅ TC-TTL, PRIO, MAXLEN, DUR, AUTODEL, EXCL |
| Tự khai báo lại | `RabbitAdmin` declare lại topology khi có connection mới | ✅ TC-RECOV-01, TC-DUR-01 |

### 4.2 Nhận và ACK
| Tính năng | Chi tiết | Kiểm chứng |
|---|---|---|
| Manual ACK (order queue) | `basicAck`, `basicNack`, `basicReject` | ✅ TC-ACK-01..03 |
| Requeue | `NACK_REQUEUE`, `REJECT_REQUEUE` → giao lại | ✅ TC-ACK-02 |
| Unacked → giao lại khi consumer dừng | `NO_ACK` | ✅ TC-ACK-04 |
| Spring AUTO ack | exception → nack + requeue | ✅ TC-ACK-05 |
| RabbitMQ autoAck (Spring NONE) | lỗi ⇒ **mất message** (để so sánh) | ✅ TC-ACK-06 |
| Prefetch | `unacked` = prefetch; đổi lúc chạy | ✅ TC-PREFETCH-01 |
| Concurrency | N consumer song song; đổi lúc chạy | ✅ TC-CONC-01 |
| Xem message đã nhận | `GET /api/v1/received` (ackAction, redelivered, thread) | ✅ (dùng trong mọi testcase) |

### 4.3 Retry, DLQ
| Tính năng | Chi tiết | Kiểm chứng |
|---|---|---|
| Retry exponential backoff | republish `retry.N`, **confirm trước – ACK sau**; 3 lần, 1s → 4s → 16s | ✅ TC-RETRY-01/02 |
| DLQ | hết retry hoặc lỗi vĩnh viễn → `nack(requeue=false)` → DLX → DLQ, header `x-death` | ✅ TC-RETRY-02, TC-DLQ-01/02 |
| Poison message | DLQ ngay, không retry | ✅ TC-DLQ-02 |
| DLX cho notification/audit | poison và JSON hỏng → DLQ, không lặp vô hạn | ✅ TC-DLQ-03/04 |
| Replay DLQ | `POST /api/v1/control/dlq/replay` — basic.get không auto-ack, republish về exchange/key gốc, **confirm trước ACK sau** | ✅ TC-DLQ-05/06 |
| Quorum delivery-limit | poison ở quorum queue bị dead-letter sau 1 + 5 lần giao | ✅ TC-QUORUM-01 |
| Retry cho queue khác ngoài order | không (cần listener MANUAL ack; các queue khác dùng AUTO + DLX/delivery-limit) | ❌ (thiết kế) |
| Replay DLQ **tự động** theo lịch | không (replay chủ động qua API) | ❌ (thiết kế) |

### 4.4 Idempotency
| Tính năng | Chi tiết | Kiểm chứng |
|---|---|---|
| Khử trùng theo `(messageId, consumer)` | unique constraint PostgreSQL, cùng transaction với nghiệp vụ, COMMIT rồi mới ACK | ✅ TC-IDEM-01 |
| An toàn khi song song | transaction sau chờ transaction trước | ✅ TC-IDEM-02 |
| Crash giữa COMMIT và ACK | giao lại → `ACK_DUPLICATE_SKIPPED` | ✅ TC-IDEM-03, TC-RECOV-04 |
| DB tạm thời down | lỗi đi vào retry, xử lý thành công sau đó | ✅ TC-IDEM-05 |
| Quan sát | `GET /api/v1/idempotency/stats`, `/messages/{id}` (`effectCount` phải = 1) | ✅ |
| Dọn dữ liệu cũ | job nền theo retention (mặc định 24h) + endpoint thử | ✅ TC-IDEM-06 |

### 4.5 Phục hồi
| Tình huống | Kết quả | Kiểm chứng |
|---|---|---|
| Broker restart (rảnh / giữa lúc xử lý) | consumer tự nối lại (backoff 1s→30s), xử lý đúng 1 lần | ✅ TC-RECOV-01/02 |
| Consumer crash (`Runtime.halt`) | container tự dậy, message được xử lý | ✅ TC-RECOV-03/04 |
| Consumer / producer dừng rồi bật | message dồn trong queue, không mất | ✅ TC-RECOV-05/07 |
| Network partition consumer↔broker | broker phát hiện qua heartbeat, consumer tự nối lại | ✅ TC-RECOV-08 |

## 5. Tạo lỗi và điều khiển (chỉ profile `lab`)

Header `x-test-scenario` (+ `x-process-ms` ≤ 20 s, `x-fail-times`) đặt trong `headers` của request publish. Producer chỉ chuyển tiếp khi `lab.scenarios-enabled=true`.

| Scenario | Hành vi |
|---|---|
| `OK`, `SLOW` | bình thường / xử lý chậm |
| `NACK_REQUEUE`, `REJECT_REQUEUE` | requeue N lần đầu rồi ACK |
| `NACK_DROP`, `REJECT_DROP` | dead-letter |
| `NO_ACK` | để unacked |
| `FAIL` / `POISON` | lỗi tạm thời (retry) / lỗi vĩnh viễn (DLQ) |
| `PROCESS_NO_ACK` | commit DB nhưng không ACK |
| `CRASH` / `CRASH_AFTER_COMMIT` | `Runtime.halt` trước xử lý / sau commit |

Control API (cần `X-Lab-Token`): xem danh sách / `stop` / `start` / `tuning?prefetch=&concurrency=` từng listener (`order-listener`, `basic-listener`, `ack-auto-listener`, `ack-none-listener`, `autodelete-listener`); xóa `received`; xóa dữ liệu idempotency. Kiểm chứng: TC-SEC-01..03, các testcase dùng chúng.

## 6. Bảo mật mức lab

| Biện pháp | Kiểm chứng |
|---|---|
| Control API cần token, so sánh constant-time, token rỗng/`CHANGE_ME` ⇒ từ chối tất cả | ✅ TC-SEC-01..03 + unit test |
| Header điều khiển/nội bộ bị loại ở producer khi không bật scenario | ✅ unit test `MessagePublisherHeaderTest`, TC-SEC-05 |
| Giới hạn payload / thời gian xử lý giả lập | ✅ TC-SEC-04 + unit test |
| Jackson không tin `__TypeId__` | ✅ TC-SEC-08 |
| API publish / GET received / GET idempotency **không xác thực** | ❌ chỉ chạy lab local (xem `KNOWN_LIMITATIONS.md`) |

## 7. Hiệu năng (số đo trên máy lab, chỉ so sánh tương đối)

| Đo | Kết quả (3 000 message, 2 lần chạy) | Kiểm chứng |
|---|---|---|
| Publish có confirm, persistent | 1 171–1 470 msg/s | ✅ TC-PERF-01 |
| Publish có confirm, transient | 2 229–2 812 msg/s | ✅ TC-PERF-01 |
| Consume (mỗi message = 1 DB transaction) | 354–385 msg/s (prefetch 1, c=1) → 902–1 158 msg/s (prefetch 100, c=8) | ✅ TC-PERF-02 |

## 8. Cluster và failover

| Tính năng | Kiểm chứng |
|---|---|
| Quorum queue 3 replica, leader mới khi kill leader, publish tiếp tục, không mất message (25/25) | ✅ TC-FAIL-01 |
| Node quay lại đồng bộ | ✅ TC-FAIL-02 |
| Classic queue không khả dụng khi node chứa nó chết; phục hồi khi lên lại | ✅ TC-FAIL-03 |
| Consumer/producer tự nối sang node khác | ✅ TC-FAIL-04 |
| Partition 1 node (rabbit3 mất mạng): đa số vẫn publish, node nối lại rejoin | ✅ TC-PARTITION-01 |
| Mất đa số (2/3 node): publish không được xác nhận; hồi phục khi node lên lại | ✅ TC-FAIL-05 |
| Load balancer HAProxy: producer/consumer nối qua LB | ✅ TC-LB-01 |

## 9. Công cụ kiểm thử

| Công cụ | Mục đích |
|---|---|
| `mvn verify` | 26 unit test (không cần Docker) |
| `scripts/run-all.ps1` | phase 3–9, 11, 12 trên single-node (~25 phút) |
| `scripts/test-phase10.ps1` | cluster |
| `scripts/test-security.ps1` | biện pháp bảo vệ (TC-SEC-01..09) |
| `scripts/test-nolab.ps1` | chế độ không-lab (`docker-compose.nolab.yml`) |
| `scripts/test-phase12.ps1` | DLX, replay DLQ, dọn idempotency |
| `scripts/test-tls.ps1` + `gen-certs.ps1` | mTLS + Management HTTPS (single-node) |
| `scripts/test-cluster-tls.ps1` | mTLS cho cluster (`docker-compose.cluster.tls.yml`) |
| `scripts/test-apikey.ps1` | xác thực `X-Api-Key` (opt-in) |
| `scripts/test-gateway.ps1` | Kong gateway (`docker-compose.kong.yml`) |
| `scripts/test-network-partition.ps1` | partition consumer↔broker |
| `scripts/reset-lab.*` | xóa dữ liệu, về trạng thái ban đầu |

## 10. Chưa có / ngoài phạm vi

· xác thực danh tính người dùng thật cho API (hiện chỉ có API key opt-in) · retry cho queue ngoài order · replay DLQ tự động theo lịch · metrics/dashboard (Prometheus/Grafana đã bỏ khỏi spec v2) · Testcontainers · CI chạy trên GitHub (workflow có, chưa chạy). Chi tiết và lý do: `KNOWN_LIMITATIONS.md`; kế hoạch xử lý: `ROADMAP.md`.
