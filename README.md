# RabbitMQ Lab

Lab thực hành RabbitMQ với 2 service Spring Boot (Java 21, Boot 3.5) **độc lập**, chỉ giao tiếp qua RabbitMQ. Dùng để chủ động gửi message, tạo lỗi, restart và quan sát ACK/NACK, Retry, DLQ, Recovery, Failover, Throughput.

> **Trạng thái:** 12 phase đã có code và testcase tự động (kết quả trong `docs/TEST_CASES.md`). Chưa có: TLS cho cluster/Management UI, xác thực cho API publish/GET, CI chạy trên GitHub. Đây là môi trường **lab**, không phải production.

> **Cảnh báo Zero Trust:** chế độ lab mặc định cố ý KHÔNG xác thực API và bật endpoint tạo lỗi, chỉ dành cho thực hành trên máy cá nhân. Ngoài máy cá nhân phải dùng `docker-compose.nolab.yml` (bắt buộc `LAB_API_KEY`). Không dùng cấu hình mặc định làm khuôn mẫu cho dịch vụ thật.

## Yêu cầu

- Docker Desktop (Compose v2), ≥ 4 GB RAM cho Docker (cluster 3 node cần ≥ 6 GB)
- Internet để tải image và Maven dependency khi build
- (Tuỳ chọn) JDK 21 + Maven 3.9 để chạy `mvn verify` và chạy service bằng IDE
- Windows PowerShell 5.1 hoặc bash (script kiểm thử là `.ps1`)

## Chạy lần đầu

```powershell
copy .env.example .env     # bash: cp .env.example .env
# ĐỔI toàn bộ CHANGE_ME trong .env (chuỗi hex: openssl rand -hex 16; LAB_CONTROL_TOKEN: openssl rand -hex 32)
docker compose up -d --build
docker compose ps -a       # 4 service healthy, rabbitmq-init exited (0)
```

| Truy cập | URL | Đăng nhập |
|---|---|---|
| RabbitMQ Management | http://localhost:15672 | `RABBITMQ_ADMIN_USER` / `RABBITMQ_ADMIN_PASSWORD` |
| Producer Swagger | http://localhost:8081/swagger-ui.html | — |
| Consumer Swagger | http://localhost:8082/swagger-ui.html | — (control API cần `X-Lab-Token`) |
| PostgreSQL | localhost:5432, db `lab_consumer` | `CONSUMER_DB_USER` |

## Thử nhanh (5 phút)

1. Swagger producer → `POST /api/v1/publish/direct?waitConfirm=true` với `{"routingKey":"order","type":"ORDER_CREATED","payload":{"orderId":"SYN-1"}}` → `200 CONFIRMED`.
2. Swagger consumer → `GET /api/v1/received` thấy message; Management UI → Queues → `lab.order.queue`.
3. Tạo lỗi: thêm `"headers":{"x-test-scenario":"FAIL","x-fail-times":"2"}` → xem retry 1s, 4s trong `received` (`RETRY_SCHEDULED_1`, …) và message đi qua `lab.retry.queue.*`.
4. `"x-test-scenario":"POISON"` → message vào `lab.dlq.queue`.
5. `docker compose stop consumer-service` → gửi vài message → thấy dồn trong queue → `docker compose start consumer-service`.

## Chạy kiểm thử

```powershell
mvn verify                                   # 26 unit test, không cần Docker
powershell -File scripts\run-all.ps1         # phase 3–9, 11, 12 (~25 phút) trên stack single-node
powershell -File scripts\test-security.ps1   # bảo vệ API / header / cổng
powershell -File scripts\test-network-partition.ps1   # partition consumer↔broker
# Cluster:
docker compose down
docker compose -f docker-compose.cluster.yml up -d --build
powershell -File scripts\test-phase10.ps1
```

Từng phase chạy riêng: `scripts\test-phase3.ps1` … `test-phase11.ps1`. Mô tả từng testcase và kết quả mong đợi: `docs/TEST_CASES.md`.
Script restart/stop container thật (broker, consumer, postgres) — đừng chạy khi lab đang dùng cho việc khác.

## Lệnh thường dùng

```bash
docker compose logs -f consumer-service      # log có MDC: mid, cid, ex, rk, q, retry, ack
docker compose stop|start consumer-service
docker compose restart rabbitmq
docker compose down                          # dừng, GIỮ dữ liệu
scripts/reset-lab.sh                         # dừng + XÓA dữ liệu (Windows: scripts\reset-lab.ps1)
```

## Cấu trúc

```
docker-compose.yml            single node: RabbitMQ, rabbitmq-init, PostgreSQL, producer, consumer
docker-compose.cluster.yml    cluster 3 node (rabbit1..3)
docker/rabbitmq/              rabbitmq.conf, rabbitmq-cluster.conf, enabled_plugins, init-lab.sh
producer-service/             api → application → messaging (confirm, return, batch)
consumer-service/             api → application → messaging (listener, retry) / persistence (idempotency)
docs/                         kiến trúc, cơ chế RabbitMQ, testcase, troubleshooting
scripts/                      test-phase*.ps1, run-all.ps1, reset-lab.*
```

## Cấu hình (biến môi trường)

Không hardcode credential; mọi secret từ `.env` (đã `.gitignore`). Compose dừng ngay nếu thiếu biến bắt buộc. Tuỳ chọn tinh chỉnh: `CONSUMER_ORDER_PREFETCH`, `CONSUMER_ORDER_CONCURRENCY`, `PRODUCER_CONFIRM_WAIT_MS`, `PRODUCER_CONFIRM_TIMEOUT_S`, `RABBITMQ_ADDRESSES` (cluster).

## Bảo mật

- Không dùng user `guest`. 3 user RabbitMQ quyền tối thiểu: admin (UI), producer (chỉ publish exchange `lab.*.exchange`, không đọc queue), consumer (topology `lab.*`).
- Endpoint tạo lỗi chỉ có ở profile `lab`, cần `X-Lab-Token` (so sánh constant-time, token rỗng ⇒ từ chối tất cả). Header `x-test-scenario` bị bỏ qua nếu không phải profile `lab`.
- **Producer/consumer API publish/received không có xác thực** — chỉ chạy lab local. Production cần mTLS/OAuth2 qua API Gateway.
- Cổng 5672/15672/5432 publish ra host chỉ cho lab. Chỉ dùng dữ liệu synthetic.

## Tài liệu

| File | Nội dung |
|---|---|
| `docs/USER_GUIDE.md` | **Bắt đầu từ đây**: hướng dẫn dùng, thử từng tính năng, cách kiểm tra |
| `docs/FEATURES.md` | Danh mục toàn bộ tính năng + testcase chứng minh |
| `docs/ARCHITECTURE.md` | Kiến trúc, topology, ADR |
| `docs/RABBITMQ_CONCEPTS.md` · `EXCHANGE_AND_QUEUE.md` · `ACK_AND_CONFIRM.md` · `RETRY_AND_DLQ.md` · `IDEMPOTENCY.md` · `CONNECTION_RECOVERY.md` · `CLUSTER_AND_QUORUM.md` | Giải thích cơ chế, trỏ tới testcase chứng minh |
| `docs/API_DOCUMENTATION.md` | Endpoint, scenario |
| `docs/TEST_CASES.md` | Testcase + kết quả mong đợi + số liệu đo |
| `docs/TROUBLESHOOTING.md` | Lỗi thường gặp |
| `docs/KNOWN_LIMITATIONS.md` | Giới hạn đã biết, kết quả review |
| `docs/ROADMAP.md` | Kế hoạch các phần còn lại, ưu tiên, tiêu chí hoàn thành |

Mọi tài liệu và code do AI hỗ trợ là **bản nháp cần review** trước khi dùng ngoài lab.

## mTLS cho AMQP (tuỳ chọn, single-node)

```powershell
powershell -File scriptsgen-certs.ps1       # CA tự ký + chứng chỉ server + client → docker/certs/ (không commit)
docker compose -f docker-compose.yml -f docker-compose.tls.yml up -d --build
powershell -File scripts	est-tls.ps1        # TC-TLS-01..05
```
Chỉ AMQP (5671) và Management (HTTPS 15671): plaintext 5672 và HTTP 15672 bị tắt, broker **bắt buộc** chứng chỉ client (producer/consumer mỗi bên một cert). Cluster: xem mục "TLS cho cluster".

## Xác thực API (tuỳ chọn)

Đặt `LAB_API_KEY` trong `.env` (`openssl rand -hex 32`) rồi:
```powershell
docker compose -f docker-compose.yml -f docker-compose.apikey.yml up -d --build
powershell -File scripts	est-apikey.ps1     # TC-AUTH-01..06
```
Mọi `/api/**` (trừ `/api/v1/control/**`) cần header `X-Api-Key`. Mặc định tắt. Xác thực người dùng thật nên do gateway (Kong) đảm nhiệm.

## Lưu ý khi đổi topology

RabbitMQ không cho đổi tham số (`x-dead-letter-exchange`, TTL…) của queue đã tồn tại. Sau khi sửa `TopologyConfig`, hãy xóa queue cũ hoặc `docker compose down -v`, nếu không consumer sẽ báo `PRECONDITION_FAILED` và listener dừng (xem `docs/TROUBLESHOOTING.md`).

## API gateway Kong (tuỳ chọn, KHÔNG bắt buộc)

Chỉ là ví dụ tuỳ chọn: xác thực đặt ở Kong, service chỉ tin gateway. Dự án **không yêu cầu** Kong (ADR-28 đã cập nhật).
```powershell
# .env: thêm LAB_API_KEY và GATEWAY_CLIENT_KEY (openssl rand -hex 32)
docker compose -f docker-compose.yml -f docker-compose.apikey.yml -f docker-compose.kong.yml up -d --build
powershell -File scripts\test-gateway.ps1     # TC-GW-01..06
```
Gọi API qua `http://localhost:8000` với header `X-Gateway-Key`; `/api/v1/control/**` không đi qua gateway.

## TLS cho cluster (tuỳ chọn)

```powershell
powershell -File scripts\gen-certs.ps1
docker compose -f docker-compose.cluster.yml -f docker-compose.cluster.tls.yml up -d --build
powershell -File scripts\test-cluster-tls.ps1     # TC-CTLS-01..08
```
AMQPS/mTLS trên cả 3 node, HAProxy chuyển tiếp TCP (không giải mã), Management chỉ HTTPS (15671; node 2, 3 ở 15681, 15691). Giao tiếp giữa các node cũng được mã hóa (inter-node TLS). Ở chế độ TLS, Management UI nằm tại `https://localhost:15671` (chứng chỉ do CA của lab ký, trình duyệt sẽ cảnh báo).
