# TEST_CASES

> Trạng thái "PASS" = đã chạy trên môi trường thật (Docker Desktop, Windows, RabbitMQ 4.2, single-node hoặc cluster) và đạt kết quả mong đợi. Phase 3–11 do **script** thực thi (`scripts/test-phaseN.ps1`); mỗi script in `[PASS]`/`[FAIL]` từng testcase kèm số liệu quan sát.
> Template: Test ID · Mục đích · Các bước · Kết quả mong đợi · Cách kiểm tra.
> Chạy toàn bộ: `powershell -File scripts\run-all.ps1` (phase 3–9, 11; ~15–20 phút). Phase 10: dựng cluster rồi `scripts\test-phase10.ps1`. Unit test: `mvn verify` (26 test); TLS: `scriptsgen-certs.ps1` rồi `docker compose -f docker-compose.yml -f docker-compose.tls.yml up -d --build` và `scripts	est-tls.ps1`; bảo mật: `scripts	est-security.ps1`; network partition: `scripts	est-network-partition.ps1`.
> Yêu cầu: `.env` đã điền, `SPRING_PROFILES_ACTIVE=lab` (mặc định). Script `.ps1` lưu UTF-8 **có BOM** (Windows PowerShell 5.1).

## Tổng hợp

| Nhóm | Test ID | Phase | Script | Trạng thái |
|---|---|---|---|---|
| Build + unit | TC-SKEL-01/02 | 1 | `mvn verify` | PASS |
| Hạ tầng | TC-INFRA-01..04, 06, 07 | 2 | thủ công | PASS |
| Network partition | TC-RECOV-08 | 8 | test-network-partition | PASS |
| Hạ tầng | TC-INFRA-05 | 2 | thủ công | PASS |
| Routing 4 exchange | TC-ROUTE-01..11 | 3 | test-phase3 | PASS |
| ACK/NACK/Prefetch/Concurrency | TC-ACK-01..06, TC-PREFETCH-01, TC-CONC-01 | 4 | test-phase4 | PASS |
| Confirm/Return/Batch/Persist | TC-CONFIRM-01..03, TC-BATCH-01/02, TC-PERSIST-01 | 5 | test-phase5 | PASS |
| Retry/DLQ | TC-RETRY-01/02, TC-DLQ-01/02 | 6 | test-phase6 | PASS |
| Idempotency | TC-IDEM-01..05 | 7 | test-phase7 | PASS |
| Recovery/Crash | TC-RECOV-01..07 | 8 | test-phase8 | PASS |
| TTL/Priority/MaxLen/Queue props/Quorum | TC-TTL-01..03, TC-PRIO-01, TC-MAXLEN-01/02, TC-DUR-01, TC-AUTODEL-01, TC-EXCL-01, TC-QUORUM-01 | 9 | test-phase9 | PASS |
| Cluster/Failover | TC-CLUSTER-01/02, TC-FAIL-01..05, TC-LB-01, TC-PARTITION-01 | 10 | test-phase10 | PASS |
| Bảo mật | TC-SEC-01..10 | – | test-security | PASS |
| TLS + mTLS + Management HTTPS (single-node) | TC-TLS-01..07 | – | test-tls | PASS |
| TLS cho cluster (mTLS + HAProxy passthrough + Management HTTPS) | TC-CTLS-01..08 | – | test-cluster-tls | PASS |
| Xác thực API (opt-in) | TC-AUTH-01..06 | – | test-apikey | PASS |
| API gateway Kong | TC-GW-01..06 | – | test-gateway | PASS |
| DLX/replay/dọn | TC-DLQ-03..08, TC-IDEM-06 | 12 | test-phase12 | PASS |
| Performance | TC-PERF-01/02 | 11 | test-phase11 | PASS (số liệu đo, không phải benchmark chuẩn) |

---
---

## TC-SKEL-01 — Build và unit test

| Mục | Nội dung |
|---|---|
| Mục đích | Skeleton compile được, unit test pass |
| Cấu hình | Docker Desktop, có Internet (Maven Central) |
| Các bước | Tại thư mục gốc: `docker run --rm -v "${PWD}:/ws" -w /ws maven:3.9-eclipse-temurin-21 mvn -B verify` |
| Kết quả mong đợi | `BUILD SUCCESS`; producer `Tests run: 11`, consumer `Tests run: 15`, `Failures: 0, Errors: 0` |
| Cách kiểm tra | `*/target/surefire-reports/` |
| Log cần quan sát | `Reactor Summary` hai module SUCCESS |

## TC-SKEL-02 — Correlation ID

| Mục | Nội dung |
|---|---|
| Mục đích | Mọi response có `X-Correlation-Id`; giá trị không phải UUID bị thay (chống log injection) |
| Các bước | Sau TC-INFRA-01: `curl -i -H "X-Correlation-Id: abc" http://localhost:8081/actuator/health/liveness` |
| Kết quả mong đợi | Header response là UUID mới, khác `abc` |
| Cách kiểm tra | Header response; unit test `CorrelationIdFilterTest` |

---

## TC-INFRA-01 — Toàn bộ hệ thống khởi động

| Mục | Nội dung |
|---|---|
| Mục đích | `docker compose up` dựng đủ 5 service, đúng thứ tự phụ thuộc |
| Cấu hình | `.env` đã điền đủ, không còn `CHANGE_ME` |
| Các bước | 1. `docker compose up -d --build` 2. `docker compose ps -a` |
| Kết quả mong đợi | `rabbitmq`, `postgres`, `producer-service`, `consumer-service`: `running (healthy)`; `rabbitmq-init`: `exited (0)` |
| Cách kiểm tra | `docker compose ps -a`; `curl http://localhost:8081/actuator/health/liveness` và `:8082` trả `{"status":"UP"}` |
| Log cần quan sát | `docker compose logs rabbitmq-init` → `[init] hoàn tất`; `docker compose logs rabbitmq` → `Server startup complete` |

## TC-INFRA-02 — Management UI, vhost và user

| Mục | Nội dung |
|---|---|
| Mục đích | Xác nhận UI hoạt động; vhost/user được tạo; `guest` không dùng được |
| Các bước | 1. Mở `http://localhost:15672`, đăng nhập `RABBITMQ_ADMIN_USER` 2. Tab **Admin → Users** 3. Thử đăng nhập `guest/guest` |
| Kết quả mong đợi | Bước 1 OK; bước 2 thấy admin (tag administrator), `lab_producer`, `lab_consumer` (không tag); vhost `lab` tồn tại; bước 3 thất bại |
| Cách kiểm tra | `docker compose exec rabbitmq rabbitmqctl list_users` và `rabbitmqctl list_vhosts` |

## TC-INFRA-03 — Quyền tối thiểu

| Mục | Nội dung |
|---|---|
| Mục đích | Producer chỉ ghi exchange `lab.*.exchange`, không đọc queue; consumer chỉ thao tác tài nguyên `lab.*` |
| Các bước | 1. `docker compose exec rabbitmq rabbitmqctl list_permissions -p lab` 2. Đăng nhập UI bằng `lab_producer` |
| Kết quả mong đợi | Bước 1: `lab_producer` = configure `^lab\..*\.exchange$`, write `^lab\..*\.exchange$`, read `^$`; `lab_consumer` = `^(lab\..*\|amq\.gen-.*)$` cho cả 3 quyền. Bước 2: bị từ chối (user không có tag management) |
| Ghi chú | Kiểm chứng "producer không consume được" bằng code ở Phase 3 |

## TC-INFRA-04 — Thiếu biến môi trường thì dừng ngay

| Mục | Nội dung |
|---|---|
| Mục đích | Không có credential mặc định |
| Các bước | Xóa dòng `RABBITMQ_ADMIN_PASSWORD` trong `.env` → `docker compose config` |
| Kết quả mong đợi | Lỗi `required variable RABBITMQ_ADMIN_PASSWORD is missing a value`; không container nào được tạo |
| Khôi phục | Thêm lại dòng đã xóa |

## TC-INFRA-05 — Từ chối mật khẩu mẫu

| Mục | Nội dung |
|---|---|
| Mục đích | Không chạy được với `CHANGE_ME` |
| Các bước | `cp .env.example .env` (giữ nguyên) → `docker compose down -v` → `docker compose up -d` |
| Kết quả mong đợi | `rabbitmq-init` exit 1; producer/consumer **không** được khởi động |
| Log cần quan sát | `[init] LỖI: còn mật khẩu CHANGE_ME` |
| Khôi phục | Điền mật khẩu thật → `docker compose down -v` → `up -d` (phải xóa volume vì admin đã được tạo bằng mật khẩu mẫu) |

## TC-INFRA-06 — PostgreSQL user ứng dụng

| Mục | Nội dung |
|---|---|
| Mục đích | consumer dùng user riêng, không phải superuser, chỉ sở hữu schema `lab` |
| Các bước | `docker compose exec postgres psql -U <CONSUMER_DB_USER> -d lab_consumer -c "show search_path; create table public.x(id int);"` |
| Kết quả mong đợi | `search_path = lab`; lệnh tạo bảng trong `public` bị từ chối `permission denied for schema public` |

## TC-INFRA-07 — Volume giữ dữ liệu qua restart (Durable + Persistent)

| Mục | Nội dung |
|---|---|
| Mục đích | Quan sát sớm khác biệt Durable/Persistent bằng UI (kiểm chứng bằng code ở Phase 9) |
| Các bước | 1. UI → Queues → Add queue `tc-infra-07.durable` (vhost `lab`, Durability **Durable**) 2. Publish 2 message vào queue (tab queue → Publish message): một message `Delivery mode = 2 - Persistent`, một message `1 - Non-persistent` 3. `docker compose restart rabbitmq` 4. Mở lại queue |
| Kết quả mong đợi | Sau restart, queue còn; **chỉ còn 1 message (persistent)** |
| Cách kiểm tra | UI → Queues → `tc-infra-07.durable` → Get messages |
| Khôi phục | Xóa queue `tc-infra-07.durable` trên UI |


---

# Phase 3–11 (tự động bằng script)

Mỗi bảng: **Các bước** là những gì script làm (bạn có thể làm lại bằng Swagger/curl); **Kỳ vọng** là điều kiện PASS.
Header điều khiển consumer đặt trong `headers` của request publish. Control API cần `X-Lab-Token`.

## Phase 3 — Routing (`test-phase3.ps1`)

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-ROUTE-01 | direct, key `order` | chỉ `lab.order.queue` nhận 1, đúng `messageId` |
| TC-ROUTE-02 | direct, key `payment` | chỉ `lab.payment.queue` nhận |
| TC-ROUTE-03 | direct, key không có binding | không queue nào nhận (unroutable) |
| TC-ROUTE-04 | fanout, key bất kỳ | notification + audit đều nhận |
| TC-ROUTE-05 | topic `order.vn.created` | order (`order.#`) + notification (`order.*.created`) |
| TC-ROUTE-06 | topic `order.vn.hcm.created` | chỉ order (`*` = đúng 1 từ) |
| TC-ROUTE-07 | topic `x.y.audit` | chỉ audit (`#.audit`) |
| TC-ROUTE-08 | headers `type=order, region=vn` | order (x-match=all) |
| TC-ROUTE-09 | headers chỉ `type=order` | không queue nào (thiếu 1 header) |
| TC-ROUTE-10 | headers `vip=true` | notification (x-match=any) |
| TC-ROUTE-11 | routingKey `a b` | HTTP 400 |

## Phase 4 — ACK/NACK/Prefetch/Concurrency (`test-phase4.ps1`)

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-ACK-01 | `OK` | `ackAction=ACK`, queue rỗng |
| TC-ACK-02 | `NACK_REQUEUE` / `REJECT_REQUEUE`, `x-fail-times=1` | lần 1 requeue, lần 2 được giao lại và `ACK`, lần 2 có `redelivered=true` |
| TC-ACK-03 | `NACK_DROP` / `REJECT_DROP` | message vào `lab.dlq.queue`, order rỗng |
| TC-ACK-04 | `NO_ACK` → `unacked=1` → stop listener → start | unacked quay lại ready, giao lại với `redelivered=true` |
| TC-ACK-05 | Spring AUTO, `FAIL` ×1 | exception → nack requeue → giao lại và `AUTO_ACK` |
| TC-ACK-06 | Spring NONE (autoAck), `FAIL` | lỗi ⇒ **mất** message, không giao lại |
| TC-PREFETCH-01 | 20 msg × 3s, prefetch 1 rồi 4 | `unacked` = 1 rồi = 4 |
| TC-CONC-01 | concurrency=3, 9 msg × 0,5s | 3 thread khác nhau, tổng < 4s (tuần tự ≈ 4,5s) |

## Phase 5 — Confirm/Return/Batch/Persistent (`test-phase5.ps1`)

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-CONFIRM-01 | `waitConfirm=true` | HTTP 200 `CONFIRMED` |
| TC-CONFIRM-02 | key không có binding, `waitConfirm=true` | HTTP 422 `UNROUTABLE`, `basic.return 312 NO_ROUTE` |
| TC-CONFIRM-03 | async | 202 `PENDING` → `CONFIRMED` ở `/status/{id}` |
| TC-BATCH-01 | batch 500 → `order` | 500 `CONFIRMED`, consumer nhận đủ 500 |
| TC-BATCH-02 | batch 50 → key không khớp | 50 `UNROUTABLE` |
| TC-PERSIST-01 | tạo queue durable tạm `lab.persist-test.queue`; gửi 1 persistent + 1 transient; restart broker | queue còn **1** (persistent), đúng message `PERSISTENT_MSG`. Dùng queue riêng vì message transient mất khi restart làm hỏng cờ `redelivered` của queue đó |

## Phase 6 — Retry/DLQ (`test-phase6.ps1`)

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-RETRY-01 | `FAIL`, `x-fail-times=2` | `RETRY_SCHEDULED_1 > RETRY_SCHEDULED_2 > ACK`; gap ≈ 1s, 4s; cùng `messageId`; DLQ rỗng |
| TC-RETRY-02 | `FAIL`, `x-fail-times=99` | 4 lần giao, gap ≈ 1s/4s/16s, `DLQ_EXHAUSTED` |
| TC-DLQ-01 | (tiếp TC-RETRY-02) đọc DLQ | 1 message, `x-death.reason=rejected`, `queue=lab.order.queue`, `x-retry-count=3` |
| TC-DLQ-02 | `POISON` | 1 lần giao, `DLQ_POISON`, không retry |

## Phase 7 — Idempotency (`test-phase7.ps1`)

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-IDEM-01 | gửi 2 lần cùng `messageId` | `ACK` rồi `ACK_DUPLICATE_SKIPPED`; `effectCount=1` |
| TC-IDEM-02 | 10 bản trùng, concurrency 3 | `effectCount=1`, 9 bị bỏ qua |
| TC-IDEM-03 | `PROCESS_NO_ACK` (commit, không ACK) → stop/start listener | giao lại, `ACK_DUPLICATE_SKIPPED`, effect vẫn 1, queue rỗng |
| TC-IDEM-04 | `FAIL` ×1 (retry) | effect = 1 |
| TC-IDEM-05 | stop postgres, gửi, start postgres | retry rồi xử lý thành công, effect = 1, DLQ rỗng |

## Phase 8 — Recovery (`test-phase8.ps1`, restart/stop container thật)

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-RECOV-01 | restart broker (rảnh) | consumer tự reconnect; gửi + xử lý message mới |
| TC-RECOV-02 | 10 msg SLOW, restart broker giữa chừng | 10/10 xử lý đúng 1 lần |
| TC-RECOV-03 | `CRASH` (halt trước xử lý) | container dậy, giao lại, xử lý 1 lần |
| TC-RECOV-04 | `CRASH_AFTER_COMMIT` | giao lại, `ACK_DUPLICATE_SKIPPED`, effect = 1 |
| TC-RECOV-05 | stop consumer, gửi 20, start | 20 dồn queue, xử lý đủ 20 |
| TC-RECOV-06 | stop broker → publish; start broker | 503 `BROKER_UNAVAILABLE`; sau đó producer tự gửi được |
| TC-RECOV-07 | restart producer | 5 message đã confirm còn trong queue, consumer xử lý đủ |

## Phase 9 — Thuộc tính queue (`test-phase9.ps1`)

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-TTL-01 | gửi `ttl` (queue TTL 5s) | → DLQ, `reason=expired`, `queue=lab.ttl.queue` |
| TC-TTL-02 | `expirationMs=2000` | `original-expiration=2000`, hết hạn sau ≈ 2s (< 5s) |
| TC-TTL-03 | tạo `lab.queue-ttl.queue` `x-expires=20000` | tồn tại, rồi bị xóa |
| TC-PRIO-01 | gửi priority 1,9,5,0 | đọc ra 9,5,1,0 |
| TC-MAXLEN-01 | gửi 8 vào queue max 5 (drop-head) | giữ seq 4..8; 3 cũ nhất → DLQ `reason=maxlen` |
| TC-MAXLEN-02 | gửi 8 vào queue max 5 (reject-publish) | 5 `CONFIRMED`, 3 `NACKED`, queue giữ đúng 5 message (**không** đảm bảo là seq 1..5: broker giữ tập khác nhau giữa các lần, 11/40 lần khác) |
| TC-DUR-01 | persistent vào queue durable + non-durable; restart broker | durable giữ 1, non-durable còn 0 |
| TC-AUTODEL-01 | start/stop `autodelete-listener` | queue bị xóa khi consumer cuối rời |
| TC-EXCL-01 | stop consumer-service | `lab.exclusive.queue` bị xóa; tái tạo khi bật lại |
| TC-QUORUM-01 | `POISON` vào payment (quorum) | `type=quorum`; giao 6 lần (1 + `x-delivery-limit` 5), `reason=delivery_limit` |

## Phase 10 — Cluster (`test-phase10.ps1`, cần `docker-compose.cluster.yml`)

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-CLUSTER-01 | `GET /api/nodes` | 3 node running |
| TC-CLUSTER-02 | info `lab.payment.queue` | `quorum`, 3 member, có leader |
| TC-FAIL-01 | 20 msg tồn đọng, kill leader, publish thêm 5, bật consumer | leader mới; 5/5 publish CONFIRMED; nhận 25/25 |
| TC-FAIL-02 | start lại node | `online=3` |
| TC-FAIL-03 | stop node chứa classic `lab.order.queue` | queue không khả dụng, publish lỗi; node lên lại ⇒ `running` |
| TC-FAIL-04 | kill node consumer đang nối | consumer reconnect sang node khác; producer gửi được; message được nhận |

## Phase 11 — Performance (`test-phase11.ps1`)

Số liệu **đo trên máy lab** (Docker Desktop, 1 node RabbitMQ, mỗi message consume = 1 DB transaction). Chỉ có ý nghĩa so sánh tương đối.

| ID | Kỳ vọng | Số liệu đo (3 000 message) |
|---|---|---|
| TC-PERF-01 | 3000/3000 `CONFIRMED` | persistent 1 171–1 470 · transient 2 229–2 812 msg/s (2 lần chạy) |
| TC-PERF-02 | xử lý đủ 3000, mỗi message 1 hiệu ứng | prefetch=1,c=1: 354–385 · 50,c=1: 385–513 · 50,c=4: 665–726 · 100,c=8: 902–1 158 msg/s (2 lần chạy) |

Nhận xét (từ số liệu trên): tăng prefetch một mình ít hiệu quả khi xử lý tuần tự; tăng concurrency mới nâng throughput; persistent chậm hơn transient ≈ 2,4× ở publisher.

## Chưa kiểm chứng

TLS cho cluster và cho Management UI; CI trên GitHub Actions (workflow có, chưa chạy trên GitHub). (TC-INFRA-05 và network partition consumer↔broker đã chạy: PASS.)

## TC-RECOV-08 — Network partition consumer ↔ broker (`scripts\test-network-partition.ps1`, ~3 phút)

| Mục | Nội dung |
|---|---|
| Các bước | `docker network disconnect` consumer → chờ broker thấy `consumers=0` → gửi 3 message → `network connect` |
| Kỳ vọng | broker phát hiện mất consumer nhờ heartbeat (`requested-heartbeat=30s`, đo được ~77s gồm cả độ trễ thống kê); consumer tự nối lại; 3 message xử lý đủ, mỗi message 1 hiệu ứng |
| Kết quả | PASS |

## Bảo mật (`scripts\test-security.ps1`)

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-SEC-01 | gọi control API (`listeners`, `received`, `idempotency`) không có `X-Lab-Token` | 401 |
| TC-SEC-02 | sai token | 401 |
| TC-SEC-03 | đúng token | 200 |
| TC-SEC-04 | payload > 64 KB | 413 |
| TC-SEC-05 | gửi `x-retry-count=3` giả mạo + `FAIL` ×1 | header bị loại; retry bình thường (`RETRY_SCHEDULED_1` → `ACK`), không vào DLQ |
| TC-SEC-06 | `docker compose ps` | cổng publish ra host chỉ bind `127.0.0.1` |

Header điều khiển bị bỏ qua khi không ở profile `lab`: kiểm bằng unit test `MessagePublisherHeaderTest`, `ScenarioDirectiveTest`, `LabTokenInterceptorTest`.

## Lịch sử xác minh (01/12/2026)

Một lượt chạy sạch trên code cuối: `run-all` (phase 3–9, 11) + `test-security` + `test-network-partition` trên stack single-node, rồi `test-phase10` trên cluster. Kết quả: toàn bộ PASS. Trước lượt này có các lần fail đã được xử lý: TC-IDEM-03/RECOV-03 (không còn dựa vào cờ `redelivered`), TC-MAXLEN-02 (nới điều kiện), TC-QUORUM-01 (giao 6 lần, không phải 5), và một lần chạy hỏng do 2 bản `run-all` chạy chồng nhau.

## Phase 12 — DLX, replay DLQ, dọn idempotency (`test-phase12.ps1`)

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-DLQ-03 | fanout + `POISON` (tới notification và audit) | mỗi queue giao đúng 1 lần, 2 message vào DLQ (`x-death.queue` = audit, notification), không lặp |
| TC-DLQ-04 | publish thẳng `khong-phai-json` vào `lab.audit.queue` | vào DLQ (`reason=rejected`), không mất, không lặp |
| TC-DLQ-05 | `POISON` → DLQ → `POST /control/dlq/replay?stripScenario=true` | message về order queue, xử lý đúng 1 lần, DLQ rỗng |
| TC-DLQ-06 | message trong DLQ thiếu `x-death` → replay | không replay, không mất (`skippedNoOrigin=1`), còn trong DLQ |
| TC-IDEM-06 | xử lý 1 message, chờ, `POST /control/idempotency/cleanup?olderThanSeconds=1` | dòng `processed_message` bị xóa; `order_effect` giữ nguyên (effect = 1) |
| TC-DLQ-07 | fanout + `POISON` (2 message vào DLQ) → replay | mỗi message về đúng 1 queue đã lỗi (audit, notification), tổng 2 lần giao, không nhân bản |
| TC-DLQ-08 | message trong DLQ có `x-death` trỏ tới đích ngoài whitelist → replay | không replay, giữ lại trong DLQ (`skippedNoOrigin=1`) |

## Bảo mật bổ sung (`test-security.ps1`)

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-SEC-07 | `DELETE /api/v1/control/publish-status` của producer | không token 401; đúng token 204 |
| TC-SEC-08 | publish thẳng vào order queue với header `__TypeId__=java.lang.ProcessBuilder` | message vẫn xử lý bình thường (kiểu lấy từ listener, không từ header) |
| TC-SEC-09 | 5 batch 10 000 message cùng lúc | tối đa 2 chạy (200), còn lại bị 429 |

## Cluster bổ sung (`test-phase10.ps1`, cluster có HAProxy)

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-LB-01 | liệt kê connection của producer/consumer trên Management API | `peer_host` = IP container HAProxy |
| TC-PARTITION-01 | `docker network disconnect` rabbit3 | đa số (rabbit1+2) vẫn publish 200; cluster thấy rabbit3 mất; nối lại thì rejoin (3 node, `online=3`) |
| TC-FAIL-05 | stop rabbit2 + rabbit3 (mất đa số) → publish; start lại | publish **không** 200 khi mất đa số; hồi phục khi node lên lại |

## TLS cho AMQP (`scripts\test-tls.ps1`, single-node + `docker-compose.tls.yml`)

CA tự ký sinh bởi `scripts\gen-certs.ps1` (chứng chỉ ở `docker/certs/`, bị `.gitignore`). Broker tắt listener plaintext, chỉ `5671` (TLS 1.2/1.3, server-auth). Producer/consumer kiểm tra chứng chỉ + hostname bằng Spring SSL bundle (PEM). Management UI vẫn HTTP.

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-TLS-01 | liệt kê connection của producer/consumer | `ssl=true` cho tất cả (quan sát `tlsv1.3`) |
| TC-TLS-02 | `nc` từ trong mạng Docker | `5672` đóng, `5671` mở |
| TC-TLS-03 | `openssl s_client` có / không có CA của lab | có CA: verify + hostname OK; không CA: từ chối chứng chỉ |
| TC-TLS-04 | publish (confirm) + consume + idempotency | hoạt động bình thường qua TLS |

Ghi chú: private key server được `chmod 644` để user `rabbitmq` trong container đọc được — **chỉ dành cho lab**; production dùng secret manager và quyền chặt. Không có mTLS (client không phải trình chứng chỉ).

## Chế độ không-lab (`scripts\test-nolab.ps1`, `docker-compose.nolab.yml`)

`docker compose -f docker-compose.yml -f docker-compose.nolab.yml up -d --build` chạy producer/consumer ở profile mặc định (không phải `lab`). Các script cần control API (run-all…) **không** chạy được ở chế độ này.

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-NOLAB-01 | gọi `/api/v1/control/**` của cả hai service, kể cả với token đúng | 404 (route không tồn tại) |
| TC-NOLAB-02 | publish với `x-test-scenario=POISON`, `x-process-ms=15000` | bị bỏ qua: xử lý `ACK` bình thường, không vào DLQ, không bị trễ |
| TC-NOLAB-03 | xem header của message tới consumer | không còn `x-test-scenario`, `x-process-ms` |

## mTLS (bổ sung `scripts\test-tls.ps1`)

Broker `verify_peer` + `fail_if_no_peer_cert=true`; producer/consumer mỗi bên một chứng chỉ client riêng (CN `lab-producer`/`lab-consumer`).

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-TLS-05 | `openssl s_client` (TLS 1.2) không có / có chứng chỉ client do CA lab ký | không có: bị từ chối; có: bắt tay thành công (verify OK) |

Các testcase TC-TLS-01..04 vẫn pass khi ứng dụng kết nối bằng chứng chỉ client.

## Xác thực API opt-in (`scripts\test-apikey.ps1`, `docker-compose.apikey.yml`)

Đặt `LAB_API_KEY` trong `.env` rồi `docker compose -f docker-compose.yml -f docker-compose.apikey.yml up -d --build`. Mọi `/api/**` (trừ `/api/v1/control/**`) yêu cầu header `X-Api-Key`. Giá trị `CHANGE_ME` bị coi là cấu hình sai ⇒ từ chối tất cả.

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-AUTH-01/02 | publish không key / sai key | 401 |
| TC-AUTH-03 | publish đúng key | 202 |
| TC-AUTH-04 | GET `received`, `idempotency/stats`, `publish/status` không key / có key | 401 / 200 |
| TC-AUTH-05 | control API | chỉ cần `X-Lab-Token` (không cần API key); thiếu token vẫn 401 |
| TC-AUTH-06 | actuator, `/v3/api-docs` | không cần key |

Lưu ý: ở chế độ này chỉ `test-apikey` và `test-phase3` đã được xác nhận chạy; các script khác có helper `Invoke-WebRequest` riêng chưa gửi `X-Api-Key` (phase 5, security…) nên sẽ nhận 401.

## API gateway Kong (`scripts\test-gateway.ps1`, `docker-compose.kong.yml`)

Kong OSS DB-less (`127.0.0.1:8000`): client xác thực bằng `X-Gateway-Key`; Kong xóa mọi `X-Api-Key`/`X-Lab-Token` do client gửi và gắn `X-Api-Key` nội bộ khi gọi service. Chạy: thêm `LAB_API_KEY` và `GATEWAY_CLIENT_KEY` vào `.env`, rồi `docker compose -f docker-compose.yml -f docker-compose.apikey.yml -f docker-compose.kong.yml up -d --build`.

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-GW-01 | publish qua gateway: không key / sai key / đúng key | 401 / 401 / 202 |
| TC-GW-02 | GET `received`, `idempotency/stats` qua gateway | không key 401; có key 200 |
| TC-GW-03 | `/api/v1/control/**` qua gateway, kể cả có key + `X-Lab-Token` | 404 (không expose) |
| TC-GW-04 | gọi thẳng service không qua gateway | không có key nội bộ 401; key gateway không dùng trực tiếp được |
| TC-GW-05 | client gửi `X-Api-Key` giả qua gateway | bị gateway ghi đè; chỉ có `X-Api-Key` mà không có key gateway ⇒ 401 |
| TC-GW-06 | publish `waitConfirm=true` qua gateway | `CONFIRMED`, consumer xử lý đúng 1 lần |

Giới hạn: cổng 8081/8082 vẫn publish ra `localhost` (truy cập trực tiếp vẫn cần key nội bộ).

## TLS Management UI và cluster

**Single-node (`test-tls`, bổ sung):** Management chỉ HTTPS (`15671`), HTTP `15672` bị tắt.

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-TLS-06 | `nc` tới 15672/15671; gọi API với/không tin CA lab (tiến trình riêng) | 15672 đóng, 15671 mở; xác thực được bằng CA lab; không tin CA ⇒ bị từ chối |

**Cluster (`test-cluster-tls`, `docker-compose.cluster.yml` + `docker-compose.cluster.tls.yml`):** 3 node AMQPS/mTLS, HAProxy chuyển tiếp TCP (không giải mã), Management HTTPS trên từng node.

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-CTLS-01 | `rabbitmqctl list_connections user ssl` | producer và consumer đều `ssl=true` |
| TC-CTLS-02 | `nc` từ trong mạng Docker | 5672 đóng ở mọi node và HAProxy; 5671 mở |
| TC-CTLS-03 | `openssl s_client` tới `haproxy:5671` có/không chứng chỉ client | không cert bị từ chối; có cert được nhận; hostname `haproxy` hợp lệ |
| TC-CTLS-04 | `nc` tới 15672/15671 trên 3 node | HTTP đóng, HTTPS mở |
| TC-CTLS-05 | publish (confirm) + consume + idempotency | hoạt động qua cluster mTLS |
| TC-CTLS-06 | dừng 1 node, publish, bật lại | vẫn `CONFIRMED` và nhận được; node rejoin |
| TC-CTLS-07 | `rabbitmqctl eval "init:get_argument(proto_dist)."` trên 3 node; `cluster_status` | `inet_tls` trên cả 3 node; cluster đủ 3 node |
| TC-CTLS-08 | `openssl s_client` TLS 1.2 tới cổng distribution `rabbit1:25672` | bị từ chối bằng TLS alert (yêu cầu chứng chỉ client), không phải lỗi "wrong version" như khi plaintext |

Giao tiếp giữa các node (Erlang distribution) **được mã hóa** bằng `inter_node_tls.config` (cả hai phía xác thực chứng chỉ). epmd (cổng 4369) chỉ làm danh bạ, không mang dữ liệu RabbitMQ.

## Lịch sử xác minh (02/12/2026, lượt chạy liền cuối trên code hiện tại)

Một chuỗi duy nhất, tuần tự, từ trạng thái Docker sạch (mỗi chế độ dựng lại stack):

| Chế độ / bộ test | Kết quả |
|---|---|
| Mặc định: `run-all` (phase 3, 4, 5, 6, 7, 8, 9, 11, 12) | 11, 11, 6, 6, 5, 8, 10, 6, 7 pass; 0 fail |
| Mặc định: `test-security` | 9/9 |
| Mặc định: `test-network-partition` | pass |
| Không-lab: `test-nolab` | 3/3 |
| API key: `test-apikey` | 6/6 |
| TLS single-node: `test-tls` | 6/6 |
| Cluster 3 node: `test-phase10` | 9/9 |

Đã pass hợp lệ trước đó trên cùng code, không chạy lại trong lượt này: Kong `test-gateway` (6/6), cluster mTLS `test-cluster-tls` (8/8). Unit test: `mvn verify` 26/26.

Lưu ý quy trình: một lượt chạy trước đó bị loại vì hai chuỗi chạy chồng nhau trên cùng stack (kết quả lẫn lộn, fail giả). Luôn chạy **một** script tại một thời điểm.

## Bổ sung sau code review (03/12/2026)

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-TLS-07 (`test-tls`) | gọi trực tiếp `LabTls.Validate` với chứng chỉ do CA lab ký và với chứng chỉ **giả** tự xưng Issuer = "RabbitMQ Lab CA" nhưng khác khóa/sai chữ ký | chấp nhận chứng chỉ thật, **từ chối** chứng chỉ giả |
| TC-NOLAB-04 (`test-nolab`) | ở chế độ không-lab: publish và GET không có `X-Api-Key` / có key | 401 / 202 (không-lab bắt buộc API key) |
| TC-CTLS-01 (cập nhật) | `list_connections` | producer **và** consumer (user lấy từ `.env`) đều có kết nối `ssl=true`, không có kết nối plaintext |

Thay đổi cùng đợt: `gen-certs` kiểm tra owner của khóa và hạ về 644 kèm cảnh báo nếu bind mount không giữ owner; `Use-MgmtTls` báo rõ khi chạy bằng PowerShell 7 (chỉ hỗ trợ Windows PowerShell 5.1); phép thử "không tin CA" chỉ báo `REJECTED` khi lỗi là lỗi chứng chỉ; `docker-compose.cluster.tls.yml` dọn ánh xạ cổng thừa và publish `5671` của HAProxy.

| ID | Các bước | Kỳ vọng |
|---|---|---|
| TC-SEC-10 (`test-security`) | gửi sai Content-Type, JSON hỏng, route lạ, sai phương thức tới producer | **4xx, không phải 500**: 415 / 400 / 404 / 405 |

**Lỗi thật phát hiện trong đợt review/kiểm chứng này (đã sửa):** (1) `LabTls.Validate` bỏ qua kết quả `Build()` nên chấp nhận chứng chỉ giả có issuer trùng CA lab — đã chứng minh bằng so sánh logic cũ (`True`) và mới (`False`); (2) lỗi do client (sai Content-Type…) bị trả 500 thay vì 4xx ở cả hai service; (3) khóa TLS có thể không đọc được khi bind mount không giữ owner — `gen-certs` nay kiểm tra và cảnh báo.

Kết quả sau sửa (03/12/2026): `test-tls` 7/7, `test-nolab` 4/4, `test-security` 10/10, `test-cluster-tls` 8/8 (cổng chỉ còn 5671 và 15671), phase 3 (11), 4 (11), 5 (6), 12 (7) pass. Các phase 6–9, 11 và cluster thường **chưa chạy lại** sau thay đổi này (thay đổi chỉ thêm handler lỗi 4xx và script test).
