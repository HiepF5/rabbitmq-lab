# ROADMAP — Kế hoạch các phần còn lại

> Cập nhật: 02/12/2026. Bản nháp, cần review. Nguồn: `KNOWN_LIMITATIONS.md`, kết quả `TEST_CASES.md`, review code.
> Quy ước: **P0** = nên làm trước khi dùng ngoài máy cá nhân · **P1** = nên làm · **P2** = tuỳ chọn. Effort: S ≤ ½ ngày · M 1–2 ngày · L > 2 ngày (ước lượng thô, chưa đo).
> Mỗi mục có **tiêu chí hoàn thành** = testcase/bằng chứng cụ thể. Chưa có bằng chứng ⇒ chưa được ghi là xong.

---

## 0. Hiện trạng (đã xong và có bằng chứng)

| Hạng mục | Bằng chứng |
|---|---|
| Producer/Consumer, 4 exchange, confirm/return, batch | phase 3, 5 |
| ACK/NACK/Reject/Requeue, prefetch, concurrency | phase 4 |
| Retry backoff, DLX/DLQ, replay DLQ | phase 6, 12 |
| Idempotency (PostgreSQL) + dọn dữ liệu | phase 7, TC-IDEM-06 |
| Recovery, crash, partition consumer↔broker | phase 8, TC-RECOV-08 |
| TTL, priority, max-length, loại queue, quorum | phase 9 |
| Cluster 3 node, failover, HAProxy, partition node, mất đa số | phase 10 |
| Throughput | phase 11 |
| Bảo mật mức lab; TLS cho AMQP (single-node) | `test-security`, `test-tls` |
| Chế độ không-lab: control API 404, header điều khiển bị bỏ qua (R-05) | `test-nolab` (TC-NOLAB-01..03) |
| Giới hạn tải producer: ≤ 2 batch đồng thời (429), tổng batch ≤ 16 MB (R-12) | TC-SEC-09 |
| Replay DLQ an toàn: whitelist queue, không fan-out, không mất khi unroutable, 1 replay/lần | TC-DLQ-05..08 |
| Kong API gateway: xác thực ở gateway, service chỉ tin gateway, control không expose | `test-gateway` (TC-GW-01..06) |
| Xác thực API **opt-in** (`X-Api-Key`) + mTLS cho AMQP single-node | `test-apikey` (TC-AUTH-01..06), `test-tls` (TC-TLS-01..05) |
| R-08: nguyên nhân cờ `redelivered` sai **tái hiện được** (mất message transient khi broker restart) → cô lập TC-PERSIST-01, khôi phục tiêu chí chặt | 2 lượt `run-all` liên tiếp: mọi phase pass, riêng TC-PERSIST-01 fail do lỗi script mới (đã sửa; chạy lại phase 5 pass 6/6); phép đo `redelivered=true` sau mỗi lượt và sau phase 5 |
| R-09: "thiếu 1 message" là race trong code batch → đã sửa; tập message giữ lại của reject-publish không cố định (hành vi broker) | 25+40 lần đo; TC-MAXLEN-02 |
| Tài liệu (`USER_GUIDE`, `FEATURES`, `ARCHITECTURE`…) | `docs/` |

---

## 1. Việc cần làm

### P0 — trước khi dùng ngoài máy cá nhân

| # | Việc | Vì sao | Effort | Tiêu chí hoàn thành |
|---|---|---|---|---|
| R-01 | **Review code bởi người** (toàn bộ `producer-service`, `consumer-service`, compose, script) | Mọi thứ hiện là bản nháp AI; mới có review của 1 agent | M | Biên bản review + các finding đã đóng; `mvn verify` xanh |
| R-02 | **Chạy `/security-review` chính thức** và xử lý finding | Chưa có rà soát bảo mật chính thức | S–M | Báo cáo + các mục severity cao đã sửa, kèm testcase mới trong `test-security.ps1` |
| R-03 | **Nối Kong với IdP/OAuth2 thật của FSS** (thay key-auth thử nghiệm) — gateway + service-trust đã có cho lab (TC-GW-01..06) | key-auth là credential tĩnh, không định danh người dùng | M | Token OAuth2 hợp lệ ⇒ 2xx; thiếu/hết hạn ⇒ 401; định danh người dùng có trong log; testcase `TC-GW-1x` |
| R-04 | **Chạy CI trên GitHub** và sửa nếu fail | Workflow có nhưng chưa từng chạy trên GitHub | S | Một lần chạy xanh của `rabbitmq-lab-ci` trên PR/push |

### P1 — nên làm

| # | Việc | Vì sao | Effort | Tiêu chí hoàn thành |
|---|---|---|---|---|
| R-06 | **TLS cho cluster, Management UI và giữa các node** — đã có mTLS cho AMQP single-node (TC-TLS-01..05) | Cluster/management còn plaintext | M | `test-tls` mở rộng cho cluster (HAProxy + node) và HTTPS management; kết nối không TLS bị từ chối |
| R-07 | **Quản lý secret/chứng chỉ đúng cách** (không `chmod 644` key; secret manager hoặc Docker secrets) | Key TLS lab để quyền rộng | S–M | Key không world-readable mà broker vẫn khởi động; tài liệu quy trình xoay vòng |
| R-11 | **Retry tổng quát hơn cho queue ngoài order** (nếu có nhu cầu): listener MANUAL + bộ retry queue theo từng queue | Retry hiện chỉ cho order | M | Parametrize retry theo queue; testcase tương đương TC-RETRY-01/02 cho 1 queue khác |

### P2 — tuỳ chọn

| # | Việc | Effort | Tiêu chí hoàn thành |
|---|---|---|---|
| R-13 | Testcase tích hợp bằng JUnit + Testcontainers (thay/bổ sung script PowerShell) để chạy trong CI | L | Bộ IT chạy `mvn verify -Pit` xanh trong CI |
| R-14 | Replay DLQ **theo lịch/chính sách** (không chỉ thủ công) với giới hạn số lần | M | Policy cấu hình được; testcase không replay vô hạn |
| R-15 | Chính sách dọn `order_effect`/partition `processed_message` cho tải lớn | M | Test tải N triệu dòng không suy giảm đáng kể |
| R-16 | Kiểm thử **nâng phiên bản** RabbitMQ/Spring AMQP (một chỗ dùng `DirectFieldAccessor` đọc cấu hình container) | S | Chạy lại toàn bộ test trên phiên bản mới; thay `DirectFieldAccessor` bằng API công khai nếu có |
| R-17 | Script kiểm thử bash tương đương `.ps1` (cho Linux/macOS/CI) | M | `run-all.sh` cho kết quả tương đương |
| R-18 | Partition **kéo dài** nhiều giờ, thay đổi thành viên quorum thủ công | M | Testcase + runbook |

---

## 2. Quyết định đã chốt (02/12/2026, theo gợi ý)

| Câu hỏi | Quyết định | Hệ quả |
|---|---|---|
| Cơ chế xác thực cho API | **Kong xác thực**, service chỉ tin gateway (X-Api-Key nội bộ) + mTLS service↔broker | Đã hiện thực cho lab (`docker-compose.kong.yml`, TC-GW-01..06). Còn: nối Kong với IdP/OAuth2 thật của FSS (ngoài lab) |
| Lab dùng ngoài máy cá nhân? | Chưa xác nhận ⇒ giữ nguyên coi là **chỉ máy cá nhân/mạng nội bộ** | Nếu thay đổi: R-03 (IdP thật) trở thành bắt buộc; dùng `docker-compose.nolab.yml` + Kong |
| Metrics/dashboard | **Không làm** (lab để học) | R-10 bị loại khỏi kế hoạch |
| CA nội bộ | **CA tự ký cho lab**; đổi sang CA nội bộ FSS khi có | R-06/R-07: chỉ còn TLS cho cluster/management và quản lý secret |

---

## 3. Thứ tự đề xuất

1. R-04 (CI xanh) → R-01 + R-02 (review) — rẻ, giảm rủi ro nhất.
2. ~~R-05~~ đã xong (chế độ không-lab). Việc còn lại: dùng override `docker-compose.nolab.yml` làm mặc định cho môi trường ngoài lab.
3. R-03 (nối IdP thật) — cơ chế đã chốt (Kong) ở §2; cần thông tin IdP của FSS.
4. ~~R-08, R-09~~ đã xong. Còn mở: nguyên nhân gốc trong broker của R-08 (chưa xác nhận; cần đối chiếu mã nguồn/issue RabbitMQ) — tuỳ chọn.
5. R-06/R-07 (TLS cho cluster/management, quản lý secret).
6. P2 theo nhu cầu.

## 4. Quy tắc cập nhật tài liệu này

- Làm xong một mục ⇒ chuyển sang §0 **kèm bằng chứng** (testcase pass hoặc biên bản), không chỉ đánh dấu "xong".
- Phát hiện giới hạn mới ⇒ thêm vào `KNOWN_LIMITATIONS.md` **và** tạo mục ở đây.
- Mọi code/tài liệu do AI sinh vẫn là **bản nháp cần review** cho tới khi R-01 hoàn tất.

## 5. Ghi chú điều tra R-08 (nguyên nhân gốc trong broker)

Tìm kiếm GitHub/tài liệu RabbitMQ (02/12/2026) **không thấy issue nào khớp đúng** triệu chứng (cờ `redelivered=false` trên queue durable sau khi broker restart làm mất message transient). Các issue liên quan chỉ ở mức gần: [#13390](https://github.com/rabbitmq/rabbitmq-server/issues/13390) (nghi ngờ mất message khi recovery sau crash), [#17701](https://github.com/rabbitmq/rabbitmq-server/issues/17701) (queue classic durable bị bỏ qua lúc boot). Chưa xác nhận đây là lỗi đã biết. Việc còn lại (tuỳ chọn): đối chiếu mã nguồn classic queue v2 hoặc mở issue với kịch bản tái hiện trong `KNOWN_LIMITATIONS.md`.
