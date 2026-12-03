# KNOWN_LIMITATIONS — Giới hạn đã biết

> Kết quả review code (agent chỉ-đọc) + quan sát khi test. Bản nháp, cần người review.

## Đã xử lý (có testcase)

| Vấn đề | Cách xử lý | Testcase |
|---|---|---|
| Fault injection qua producer không cần token | producer chỉ chuyển tiếp header điều khiển khi profile `lab`; header nội bộ luôn bị loại | TC-SEC-05, unit test |
| Endpoint xóa dữ liệu không xác thực | `DELETE received`, `DELETE publish-status`, `DELETE idempotency` nằm dưới `/api/v1/control` + `X-Lab-Token` | TC-SEC-01..03, 07 |
| DoS bằng payload/`x-process-ms` | payload ≤ 64 KB; `x-process-ms` ≤ 20 s | TC-SEC-04 |
| Cổng mở ra mọi interface | bind `127.0.0.1` | TC-SEC-06 |
| `__TypeId__` độc hại | `TypePrecedence.INFERRED` (kiểu lấy từ listener, không từ header) | TC-SEC-08 |
| Poison ở notification/audit lặp vô hạn; JSON hỏng bị mất | thêm DLX; poison → reject không requeue | TC-DLQ-03/04 |
| Không replay DLQ | `POST /api/v1/control/dlq/replay` (confirm trước, ACK sau, về exchange/key gốc) | TC-DLQ-05/06 |
| `processed_message` tăng mãi | job dọn theo retention (`LAB_IDEMPOTENCY_RETENTION_HOURS`, mặc định 24h) + endpoint thử | TC-IDEM-06 |
| Lỗi DB làm message kẹt unacked | bắt lỗi DB ở mọi nhánh → retry/backoff | TC-IDEM-05 |
| Không có load balancer | HAProxy (TCP) trước cluster | TC-LB-01 |
| Network partition giữa các node; mất đa số quorum | đã test | TC-PARTITION-01, TC-FAIL-05 |
| Không có CI | `.github/workflows/ci.yml` chạy `mvn verify` (**chưa chạy trên GitHub**, chỉ chạy tương đương cục bộ) | `mvn verify` |

## Còn tồn tại (chấp nhận cho lab / có chủ đích)

> **Ngoại lệ Zero Trust của lab (quan trọng):** tổ chức yêu cầu mọi sản phẩm theo Zero Trust. Chế độ **lab mặc định** cố ý KHÔNG xác thực API publish/GET và bật endpoint tạo lỗi — chỉ để thực hành trên máy cá nhân, bind localhost. **Không được** chạy cấu hình này ở môi trường dùng chung/thật, và **không** dùng repo này làm khuôn mẫu cho dịch vụ FLEX/ePayGW nếu chưa bật xác thực. Ngoài máy cá nhân, bắt buộc dùng `docker-compose.nolab.yml` (profile không-lab + `LAB_API_KEY` bắt buộc, TC-NOLAB-01..04) và đặt xác thực người dùng thật ở API gateway.

| Giới hạn | Ghi chú |
|---|---|
| Management UI trình duyệt cảnh báo chứng chỉ | CA tự ký của lab; import `docker/certs/ca.pem` vào trình duyệt nếu muốn hết cảnh báo. Production dùng CA nội bộ FSS |
| API publish/GET: mặc định không xác thực | **Quyết định: không cần Kong/IdP** (lab dùng trên máy cá nhân/mạng nội bộ). Chỉ bind localhost; muốn bảo vệ thì bật API key opt-in (`docker-compose.apikey.yml`, TC-AUTH). Kong (`docker-compose.kong.yml`, TC-GW) còn như ví dụ tuỳ chọn |
| Replay DLQ chỉ tới 4 queue nghiệp vụ, 1 lần/yêu cầu, ≤ 200 message | thiết kế an toàn, sau review lần 2 |
| Retry chỉ cho `lab.order.queue` | thiết kế: retry cần listener MANUAL ack; các queue khác dùng AUTO ack + DLX/delivery-limit. Mở rộng = thêm retry queue + listener MANUAL cho từng queue |
| Producer không tự retry khi NACK/TIMEOUT | client gửi lại cùng `messageId` |
| Retention idempotency phải > thời gian message có thể nằm chờ | đặt quá ngắn ⇒ mất khả năng khử trùng |
| `FailCounter` xóa toàn bộ khi > 10 000 entry; `PublishTracker` bị ghi đè khi gửi trùng `messageId` | chỉ ảnh hưởng công cụ test trong lab |
| `SPRING_PROFILES_ACTIVE` mặc định `lab` trong compose | lab là mục đích của repo; production phải đặt profile khác |
| Metrics/dashboard (Prometheus/Grafana) | bỏ khỏi spec v2; dùng Management UI + Actuator |
| Cờ `redelivered` mất tác dụng trên queue durable sau khi broker restart làm **mất message transient** (`delivery_mode=1`) | **Tái hiện được** (queue mới: đúng; sau restart với 1 message transient: `redelivered=false` vĩnh viễn, kể cả sau các restart sau, tới khi xóa và tạo lại queue). Nguyên nhân gốc trong broker **chưa xác nhận**, chưa kiểm xem có phải lỗi đã biết của RabbitMQ 4.2. Giảm thiểu: không gửi message transient vào queue durable quan trọng; không dùng `redelivered` làm tín hiệu nghiệp vụ (dùng `messageId`); TC-PERSIST-01 dùng queue tạm riêng |
| `x-overflow=reject-publish`: **tập message được giữ lại không cố định** (11/40 lần khác `1..5`; luôn đúng 5 message, 3 nack) | Hành vi quan sát được của broker; test chỉ kiểm số lượng. (Hiện tượng "thiếu 1 message trong thống kê" trước đây là **lỗi của code batch** — đọc tracker trước khi callback cập nhật — đã sửa, trạng thái suy ra từ kết quả confirm) |

## Chưa kiểm chứng (kế hoạch xử lý: `ROADMAP.md`)

TLS giữa các node (inter_node_tls); CI trên GitHub Actions; hành vi khi nâng phiên bản RabbitMQ/Spring AMQP (một số chỗ dùng `DirectFieldAccessor` để đọc cấu hình container).
