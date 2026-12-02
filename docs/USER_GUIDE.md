# USER_GUIDE — Hướng dẫn sử dụng, thử tính năng và kiểm tra

> Bản nháp, cần review. Mọi ví dụ dùng dữ liệu synthetic. Danh mục đầy đủ: `FEATURES.md`; testcase: `TEST_CASES.md`; endpoint: `API_DOCUMENTATION.md`.
> Ví dụ viết cho **PowerShell** (có `Invoke-RestMethod`) và **bash** (`curl`). Thay `$TOKEN` bằng `LAB_CONTROL_TOKEN` trong `.env`.

---

## 1. Chạy lab

```powershell
cd rabbitmq-lab
copy .env.example .env            # bash: cp .env.example .env
# Điền MỌI giá trị CHANGE_ME bằng chuỗi hex (openssl rand -hex 16; LAB_CONTROL_TOKEN: openssl rand -hex 32)
docker compose up -d --build
docker compose ps -a              # 4 service "healthy", rabbitmq-init "Exited (0)"
```

| Công cụ | URL | Đăng nhập |
|---|---|---|
| Swagger producer | http://localhost:8081/swagger-ui.html | — |
| Swagger consumer | http://localhost:8082/swagger-ui.html | — (control API cần `X-Lab-Token`) |
| RabbitMQ Management | http://localhost:15672 | `RABBITMQ_ADMIN_USER` / `RABBITMQ_ADMIN_PASSWORD` |
| Health | http://localhost:8081/actuator/health · :8082 | — |

Dừng / xóa: `docker compose down` (giữ dữ liệu) · `scripts\reset-lab.ps1` (xóa sạch).
Các cổng chỉ bind `127.0.0.1` — chỉ truy cập được từ chính máy chạy lab.

**Chuẩn bị biến cho các ví dụ**

```powershell
$P = 'http://localhost:8081'; $C = 'http://localhost:8082'
$TOKEN = (Select-String -Path .env -Pattern '^LAB_CONTROL_TOKEN=(.*)$').Matches.Groups[1].Value
$H = @{ 'X-Lab-Token' = $TOKEN }
function Pub($kind, $body, $q = '') { Invoke-RestMethod -Method Post -Uri "$P/api/v1/publish/$kind$q" -ContentType 'application/json' -Body ($body | ConvertTo-Json -Depth 6) }
function Got($queue = 'lab.order.queue') { (Invoke-RestMethod "$C/api/v1/received?queue=$queue&limit=20").items | Sort-Object receivedAt | Select-Object ackAction, redelivered, thread, messageId }   # cũ → mới
function Reset { Invoke-RestMethod -Method Delete "$C/api/v1/control/received" -Headers $H; Invoke-RestMethod -Method Delete "$C/api/v1/control/idempotency" -Headers $H }
```
```bash
P=http://localhost:8081; C=http://localhost:8082
TOKEN=$(grep ^LAB_CONTROL_TOKEN= .env | cut -d= -f2)
```

> **Cách đọc kết quả:** `GET /api/v1/received` cho thấy **mỗi lần giao** message tới consumer (kể cả giao lại) với `ackAction` — thứ quan trọng nhất khi thử ACK/retry/DLQ. Song song, mở Management UI → *Queues* để thấy message đi qua các queue.

---

## 2. Gửi message và định tuyến (4 loại exchange)

`POST /api/v1/publish/{direct|fanout|topic|headers}`. Body tối thiểu: `{"routingKey":"...","type":"...","payload":{...}}`.

| Muốn thử | Gọi | Kỳ vọng (queue nhận) |
|---|---|---|
| Direct | `Pub direct @{routingKey='order'; type='ORDER_CREATED'; payload=@{orderId='SYN-1'}}` | chỉ `lab.order.queue` |
| Direct, key `payment` | `routingKey='payment'` | chỉ `lab.payment.queue` |
| Fanout | `Pub fanout @{type='X'}` | `notification` **và** `audit` |
| Topic `order.vn.created` | `Pub topic @{routingKey='order.vn.created'; type='X'}` | `order` + `notification` |
| Topic `order.vn.hcm.created` | — | chỉ `order` (`*` = đúng 1 từ) |
| Topic `x.y.audit` | — | chỉ `audit` (`#.audit`) |
| Headers `type=order, region=vn` | `Pub headers @{type='X'; headers=@{type='order'; region='vn'}}` | `order` (all) |
| Headers chỉ `vip=true` | `headers=@{vip='true'}` | `notification` (any) |
| Không khớp | `routingKey='khong-co'` | **không** queue nào → `UNROUTABLE` (xem §3) |

Kiểm tra: `Got 'lab.order.queue'` (hoặc `?queue=lab.audit.queue`…). Testcase: TC-ROUTE-01..11 · tự động: `scripts\test-phase3.ps1`.

Các trường tuỳ chọn: `persistent` (mặc định true), `messageId` (UUID — để gửi **trùng**), `expirationMs`, `priority` (0–10), `headers`.

---

## 3. Publisher Confirm, Mandatory/Return, Batch

| Tính năng | Cách thử | Kết quả đúng |
|---|---|---|
| Confirm đồng bộ | `Pub direct @{routingKey='order';type='X'} '?waitConfirm=true'` | HTTP 200, `status=CONFIRMED` |
| Unroutable | cùng lệnh, `routingKey='khong-co'` | HTTP **422**, `status=UNROUTABLE`, `detail` chứa `312 NO_ROUTE` |
| Async | không `waitConfirm` | HTTP 202 `PENDING`; sau đó `GET $P/api/v1/publish/status/<messageId>` → `CONFIRMED` |
| Batch | `Invoke-RestMethod -Method Post "$P/api/v1/publish/batch" -ContentType application/json -Body '{"exchange":"DIRECT","count":500,"routingKey":"order","type":"BATCH"}'` | `states.CONFIRMED=500`, kèm `msgPerSecond` |
| Queue đầy `reject-publish` | batch 8 vào key `maxlen.reject` | 5 `CONFIRMED`, 3 `NACKED` |
| Broker down | `docker compose stop rabbitmq` rồi publish | HTTP 503 `BROKER_UNAVAILABLE`; bật lại broker, producer tự gửi được, **không cần restart** |

Phân biệt: **CONFIRMED** = broker đã nhận (không có nghĩa consumer đã xử lý) · **UNROUTABLE** = broker nhận nhưng không có queue khớp · **NACKED** = broker từ chối · **TIMEOUT** = không biết. Testcase: TC-CONFIRM-*, TC-BATCH-*, TC-RECOV-06 · `scripts\test-phase5.ps1`.

---

## 4. Tạo lỗi để quan sát ACK / NACK / Retry / DLQ

Đặt header `x-test-scenario` (+ `x-fail-times`, `x-process-ms`) trong `headers` của request. **Chỉ hoạt động ở profile `lab`** (mặc định của compose).

```powershell
Reset
$m = Pub direct @{ routingKey='order'; type='ORDER_CREATED'; payload=@{orderId='SYN-1'}
                   headers=@{ 'x-test-scenario'='FAIL'; 'x-fail-times'='2' } }
Start-Sleep 8; Got
```

| Scenario | Gửi vào | Quan sát đúng (`ackAction`) |
|---|---|---|
| `OK` | `order` | `ACK` |
| `NACK_REQUEUE` / `REJECT_REQUEUE` (`x-fail-times=1`) | `order` | `NACK_REQUEUE` rồi giao lại → `ACK` |
| `NACK_DROP` / `REJECT_DROP` | `order` | message vào `lab.dlq.queue` |
| `NO_ACK` | `order` | message `unacked` trong UI; stop/start listener (§7) → giao lại |
| `FAIL` + `x-fail-times=2` | `order` | `RETRY_SCHEDULED_1` → `RETRY_SCHEDULED_2` → `ACK` (cách nhau ~1s, ~4s) |
| `FAIL` + `x-fail-times=99` | `order` | 3 lần retry (1s, 4s, 16s) rồi `DLQ_EXHAUSTED` |
| `POISON` | `order` | `DLQ_POISON` ngay, **không** retry |
| `SLOW` + `x-process-ms=2000` | `order` | xử lý chậm (≤ 20 000 ms) |
| `PROCESS_NO_ACK` | `order` | commit DB nhưng không ACK → giao lại → `ACK_DUPLICATE_SKIPPED` |
| `CRASH` / `CRASH_AFTER_COMMIT` | `order` | consumer `halt` → container tự dậy → message vẫn được xử lý đúng 1 lần |
| Spring AUTO: `FAIL` | `routingKey='ack.auto'` | exception → requeue → giao lại → `AUTO_ACK` |
| RabbitMQ autoAck: `FAIL` | `routingKey='ack.none'` | `NONE_LOST` — **message mất** (cố ý, để so sánh) |
| Poison ở quorum queue | `payment` + `POISON` | giao 6 lần rồi vào DLQ (`delivery_limit`) |

Xem DLQ: Management UI → Queues → `lab.dlq.queue` → *Get messages* → header `x-death` (`reason`, `queue` gốc). Testcase: TC-ACK-*, TC-RETRY-*, TC-DLQ-*, TC-QUORUM-01 · `test-phase4/6.ps1`.

> Cờ `redelivered` đôi khi sai (chưa giải thích được) — dùng `ackAction` và `messageId`, đừng dựa vào cờ này.

---

## 5. Prefetch và Concurrency

```powershell
# Gửi 20 message chậm, đổi cấu hình rồi xem unacked trong Management UI (Queues → lab.order.queue)
Invoke-RestMethod -Method Post "$C/api/v1/control/listeners/order-listener/tuning?prefetch=1&concurrency=1" -Headers $H
1..20 | % { Pub direct @{ routingKey='order'; type='SLOW'; headers=@{ 'x-test-scenario'='SLOW'; 'x-process-ms'='3000' } } | Out-Null }
# "Unacked" ≈ 1. Đổi:
Invoke-RestMethod -Method Post "$C/api/v1/control/listeners/order-listener/tuning?prefetch=4&concurrency=3" -Headers $H
# "Unacked" ≈ 4 × 3 (trần), và Got cho thấy 3 giá trị `thread` khác nhau
```
Kỳ vọng: `unacked = prefetch × số consumer`; concurrency 3 xử lý ~3× nhanh hơn. Trả về mặc định: `prefetch=10&concurrency=1`. Testcase: TC-PREFETCH-01, TC-CONC-01.

---

## 6. Idempotency (chống xử lý trùng)

```powershell
Reset
$id = [guid]::NewGuid().ToString()
1..2 | % { Pub direct @{ routingKey='order'; type='ORDER_CREATED'; messageId=$id } '?waitConfirm=true' | Out-Null }
Start-Sleep 2
Got                                                         # ACK, rồi ACK_DUPLICATE_SKIPPED
Invoke-RestMethod "$C/api/v1/idempotency/messages/$id"      # effectCount = 1  ← đúng "1 lần"
Invoke-RestMethod "$C/api/v1/idempotency/stats"             # tổng dòng DB
```
Thử khó hơn: `x-test-scenario=PROCESS_NO_ACK` (commit rồi "chết" trước ACK), `CRASH_AFTER_COMMIT`, hoặc `docker compose stop postgres` rồi gửi (retry), bật lại → vẫn `effectCount=1`.
Dọn dữ liệu cũ: job nền (retention 24h, `LAB_IDEMPOTENCY_RETENTION_HOURS`); thử tay `POST $C/api/v1/control/idempotency/cleanup?olderThanSeconds=1`. Testcase: TC-IDEM-01..06.

---

## 7. Điều khiển listener, DLQ, dữ liệu (cần `X-Lab-Token`)

| Việc | Lệnh |
|---|---|
| Xem trạng thái listener | `Invoke-RestMethod "$C/api/v1/control/listeners" -Headers $H` |
| Dừng consumer order (message dồn trong queue) | `Invoke-RestMethod -Method Post "$C/api/v1/control/listeners/order-listener/stop" -Headers $H` |
| Bật lại | `…/order-listener/start` |
| **Replay DLQ** về nơi gốc | `Invoke-RestMethod -Method Post "$C/api/v1/control/dlq/replay?max=10&stripScenario=true" -Headers $H` → `{replayed, failed, skippedNoOrigin}` |
| Xóa lịch sử `received` | `DELETE $C/api/v1/control/received` |
| Xóa dữ liệu idempotency | `DELETE $C/api/v1/control/idempotency` |
| Xóa trạng thái publish (producer) | `DELETE $P/api/v1/control/publish-status` |

Listener id: `order-listener` (manual ACK), `basic-listener`, `ack-auto-listener`, `ack-none-listener`, `autodelete-listener`. Không có/ sai token → HTTP 401.
Replay `stripScenario=true` mô phỏng "đã sửa nguyên nhân lỗi" (bỏ header `x-test-scenario`); message không rõ đích gốc được giữ lại trong DLQ. Testcase: TC-DLQ-05/06.

---

## 8. TTL, Priority, Max-length, các loại queue

| Tính năng | Cách thử | Kỳ vọng |
|---|---|---|
| Message TTL (queue 5s) | `Pub direct @{routingKey='ttl';type='X'}` (queue không có consumer) | sau ~5s vào DLQ, `x-death.reason=expired` |
| TTL theo message | thêm `expirationMs=2000` | hết hạn sau ~2s (min của message và queue) |
| Queue TTL | tạo `lab.queue-ttl.queue` (`x-expires=20000`) trên UI | queue **tự biến mất** sau 20s không dùng |
| Priority | gửi `priority` 1,9,5,0 tới key `priority` → UI *Get messages* | thứ tự 9,5,1,0 |
| Max-length drop-head | batch 8 vào key `maxlen` | giữ 5, 3 cũ nhất → DLQ `reason=maxlen` |
| Max-length reject-publish | batch 8 vào key `maxlen.reject` | 5 confirmed, 3 nacked |
| Non-durable | gửi vào key `transient`, `docker compose restart rabbitmq` | queue `lab.transient.queue` **mất message**; queue durable giữ message persistent |
| Auto-delete | `POST $C/api/v1/control/listeners/autodelete-listener/start` rồi `…/stop` | queue `lab.auto-delete.queue` bị xóa khi consumer cuối rời |
| Exclusive | `docker compose stop consumer-service` | `lab.exclusive.queue` bị xóa; có lại khi bật |

Testcase: TC-TTL-*, TC-PRIO-01, TC-MAXLEN-*, TC-DUR-01, TC-AUTODEL-01, TC-EXCL-01 · `test-phase9.ps1`.

---

## 9. Chịu lỗi: restart, crash, mất kết nối

| Kịch bản | Làm | Kỳ vọng |
|---|---|---|
| Broker restart | `docker compose restart rabbitmq` | consumer/producer tự nối lại (backoff 1s→30s); topology tự khai báo lại; message persistent trong queue durable còn nguyên |
| Broker restart giữa lúc xử lý | gửi 10 message `SLOW` rồi restart broker | cuối cùng 10/10 xử lý, mỗi message **đúng 1 hiệu ứng** |
| Consumer tắt | `docker compose stop consumer-service`, gửi message, `start` | message dồn trong queue, được xử lý đủ |
| Producer restart | `docker compose restart producer-service` | message đã `CONFIRMED` không mất |
| Mất mạng consumer | `docker network disconnect rabbitmq-lab-net rabbitmq-lab-consumer-service-1`, đợi ~60–80s, `connect` lại | broker phát hiện qua heartbeat; consumer tự nối lại |

Testcase: TC-RECOV-01..08 · `test-phase8.ps1`, `test-network-partition.ps1`.

---

## 10. Cluster 3 node và failover

```powershell
docker compose down
docker compose -f docker-compose.cluster.yml up -d --build   # cần RABBITMQ_ERLANG_COOKIE trong .env
```
UI: http://localhost:15672 / :15673 / :15674 (3 node) · AMQP qua HAProxy `127.0.0.1:5670`. Producer/consumer nối `haproxy:5672`.

| Thử | Kỳ vọng |
|---|---|
| UI → Admin → Nodes | 3 node running |
| `lab.payment.queue` | type **quorum**, 3 member, có leader |
| `docker compose -f docker-compose.cluster.yml stop <node-leader>` | leader mới được bầu; publish và consume vẫn chạy |
| Dừng node chứa `lab.order.queue` (classic) | queue **không khả dụng** tới khi node lên lại |
| Dừng 2/3 node | publish **không** được xác nhận (503); hồi phục khi node lên lại |
| `docker network disconnect rabbitmq-lab-cluster-net rabbitmq-lab-cluster-rabbit3-1` | đa số vẫn phục vụ; nối lại thì rejoin |

Quay về single-node: `docker compose -f docker-compose.cluster.yml down` rồi `docker compose up -d`. Testcase: TC-CLUSTER/FAIL/LB/PARTITION · `test-phase10.ps1`.

---

## 11. mTLS cho AMQP (tuỳ chọn, single-node)

```powershell
powershell -File scriptsgen-certs.ps1                       # CA tự ký + cert server + cert client → docker/certs/ (không commit)
docker compose -f docker-compose.yml -f docker-compose.tls.yml up -d --build
powershell -File scripts	est-tls.ps1                        # 5 testcase
```
Chỉ AMQP (5671) dùng TLS; plaintext 5672 bị tắt; broker **bắt buộc** chứng chỉ client (producer/consumer mỗi bên một cert) và ứng dụng kiểm tra chứng chỉ + hostname server. Management UI vẫn HTTP. Quay lại: `docker compose -f docker-compose.yml -f docker-compose.tls.yml down` rồi `docker compose up -d`.

### Xác thực API bằng `X-Api-Key` (tuỳ chọn)

Thêm `LAB_API_KEY` vào `.env`, rồi `docker compose -f docker-compose.yml -f docker-compose.apikey.yml up -d --build`. Thử: `curl -i -X POST /api/v1/publish/direct ...` không header ⇒ **401**; thêm `-H "X-Api-Key: <key>"` ⇒ 202. `/api/v1/control/**` vẫn dùng `X-Lab-Token`; actuator và Swagger không cần key. Kiểm chứng: `scripts	est-apikey.ps1` (TC-AUTH-01..06).

---

## 12. Chạy toàn bộ kiểm thử

| Lệnh | Phạm vi | Thời gian | Điều kiện |
|---|---|---|---|
| `mvn verify` | 26 unit test | ~1 phút | JDK 21 + Maven (hoặc chạy trong container Maven) |
| `powershell -File scripts\run-all.ps1` | phase 3–9, 11, 12 (single-node) | ~25 phút | `docker compose up -d`, profile `lab` |
| `scripts\test-security.ps1` | 8 testcase bảo vệ | ~1 phút | single-node |
| `scripts\test-network-partition.ps1` | partition consumer↔broker | ~3 phút | single-node |
| `scripts\test-phase10.ps1` | cluster | ~15 phút | cluster đang chạy |
| `scripts\test-tls.ps1` | TLS/mTLS (5 testcase) | ~1 phút | stack TLS đang chạy |
| `scripts\test-apikey.ps1` | xác thực API key (6 testcase) | ~1 phút | stack với `docker-compose.apikey.yml` + `LAB_API_KEY` |
| `scripts\test-nolab.ps1` | chế độ không-lab (3 testcase) | ~1 phút | stack với `docker-compose.nolab.yml` |

Mỗi script in `[PASS]`/`[FAIL]` từng testcase kèm số liệu quan sát và exit code ≠ 0 nếu có fail. Script restart/stop container thật — **không chạy khi lab đang dùng cho việc khác, và chỉ chạy **một** script tại một thời điểm** (chạy chồng nhau sẽ cho kết quả sai). Script `.ps1` cần lưu UTF-8 **có BOM** (Windows PowerShell 5.1).

---

## 13. Khi gặp sự cố

| Triệu chứng | Làm |
|---|---|
| `docker compose up` báo thiếu biến | điền đủ `.env` (không còn `CHANGE_ME`) |
| `PRECONDITION_FAILED inequivalent arg` / listener dừng sau khi sửa topology | xóa queue cũ hoặc `docker compose down -v` (RabbitMQ không cho đổi tham số queue đã có) |
| Control API 401 | thiếu/sai `X-Lab-Token` |
| Control API 404 | không chạy profile `lab` (`SPRING_PROFILES_ACTIVE=lab`) |
| Publish 422 | không có binding khớp — xem Exchanges → Bindings |
| Publish 503 | broker down/mất kết nối |
| Docker API trả 500 | thoát hẳn Docker Desktop, `wsl --shutdown`, mở lại |

Chi tiết: `TROUBLESHOOTING.md`, giới hạn đã biết: `KNOWN_LIMITATIONS.md`.

---

## 14. Quy tắc an toàn khi dùng

- Chỉ dùng dữ liệu **synthetic**; không paste dữ liệu khách hàng, credential, source code NDA vào payload hay tài liệu.
- Profile `lab` và các control API chỉ dành cho môi trường lab; **không** dùng ở môi trường thật. API publish/GET không có xác thực.
- Không commit `.env` và `docker/certs/`.
- Mọi output (code, tài liệu) là bản nháp AI, cần review trước khi dùng ngoài lab.
