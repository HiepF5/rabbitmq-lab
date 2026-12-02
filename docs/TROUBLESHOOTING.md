# TROUBLESHOOTING

> Bổ sung dần theo từng phase. Hiện có: lỗi hạ tầng Docker Compose (Phase 2).

| Triệu chứng | Nguyên nhân thường gặp | Cách xử lý |
|---|---|---|
| `required variable ... is missing a value` khi `docker compose up` | Thiếu biến trong `.env` | `cp .env.example .env`, điền đủ giá trị |
| `rabbitmq-init` exit 1, log `còn mật khẩu CHANGE_ME` | Chưa đổi mật khẩu mẫu | Sửa `.env` → `docker compose up -d` |
| `rabbitmq-init` exit 22 (curl) | Sai admin user/pass, hoặc volume RabbitMQ cũ đã tạo admin với mật khẩu khác (biến `RABBITMQ_DEFAULT_*` chỉ áp dụng lần khởi tạo đầu) | Dùng đúng mật khẩu cũ, hoặc reset: `scripts/reset-lab.sh` (xóa dữ liệu) |
| `init-lab.sh: \r: not found` / `bad interpreter` | Script bị đổi sang CRLF khi clone trên Windows | `.gitattributes` đã ép LF; với bản đã clone: `git rm --cached -r . && git reset --hard` hoặc đổi line ending sang LF trong IDE |
| Postgres không tạo user `CONSUMER_DB_USER` | Script initdb chỉ chạy khi volume trống | `docker compose down -v` (xóa dữ liệu) rồi `up` lại |
| RabbitMQ unhealthy lâu, log `Erlang cookie` / `node name` | Đổi `hostname` sau khi đã có volume | Giữ `hostname: rabbitmq`; hoặc reset volume |
| RabbitMQ không khởi động, log `unknown config key` | Key sai trong `docker/rabbitmq/rabbitmq.conf` | `docker compose logs rabbitmq`, sửa/bỏ key đó |
| Port 5672/15672/5432/8081/8082 bị chiếm | Dịch vụ khác trên máy | Đổi `RABBITMQ_AMQP_PORT`, `RABBITMQ_MGMT_PORT`, `POSTGRES_PORT`, `PRODUCER_PORT`, `CONSUMER_PORT` trong `.env` |
| Build image lỗi tải dependency | Máy không ra được Maven Central | Kiểm tra proxy công ty; cấu hình mirror Nexus (bổ sung khi cần) |
| Producer trả `503 BROKER_UNAVAILABLE` | Broker down / mất kết nối | `docker compose ps`, `docker compose logs rabbitmq`; broker lên lại producer tự nối, không cần restart |
| Publish `422 UNROUTABLE` | Không có binding khớp (consumer chưa khai báo topology, hoặc sai routing key) | Kiểm tra Management UI → Exchanges → Bindings; bật consumer-service |
| Message nằm mãi ở `unacked` | Listener không ACK (`NO_ACK`, lỗi code) hoặc xử lý chậm | `GET /api/v1/control/listeners`; stop/start listener để trả message về queue |
| Control API trả 401 | Thiếu/sai header `X-Lab-Token` | Dùng đúng `LAB_CONTROL_TOKEN` trong `.env` |
| Control API 404 | Không chạy profile `lab` | `SPRING_PROFILES_ACTIVE=lab` |
| Queue có DLX/TTL đổi argument ⇒ `PRECONDITION_FAILED inequivalent arg` | Không đổi được argument của queue đã tồn tại | Xóa queue trên UI (hoặc `scripts/reset-lab.*`) rồi khởi động lại consumer |
| `$home` / lỗi biến chỉ-đọc trong script PowerShell | `HOME` là biến có sẵn của PowerShell | Dùng tên biến khác |
| Script `.ps1` lỗi ký tự tiếng Việt | Windows PowerShell 5.1 đọc file UTF-8 không BOM sai | Lưu file `.ps1` với UTF-8 **có BOM** |
| Trạng thái queue trên Management API chậm ~5s | Chu kỳ thu thập thống kê mặc định 5s | Test dùng `Wait-Until` thay vì đọc ngay |
| `redelivered` luôn `false` trên một queue dù message bị giao lại | Queue durable từng mất message **transient** do broker restart (đã tái hiện) | Xóa và tạo lại queue (`docker compose` + xóa queue trên UI); tránh message transient trong queue durable; đừng dùng cờ này làm tín hiệu nghiệp vụ |
| Docker API trả `500 Internal Server Error` | Docker Desktop (VM) bị treo | Thoát hẳn Docker Desktop, `wsl --shutdown`, mở lại; `docker compose up -d` |
| `PRECONDITION_FAILED - inequivalent arg 'x-...' for queue ...` trong log consumer; listener dừng, `redelivered`/failover test fail | Đã đổi tham số queue (DLX, TTL, max-length…) trong `TopologyConfig` nhưng queue cũ trên broker vẫn giữ tham số cũ; RabbitMQ không cho đổi argument của queue đã tồn tại | Xóa queue cũ (Management UI / `DELETE /api/queues/lab/<q>`) rồi restart consumer, hoặc reset volume (`docker compose down -v`). **Sau mỗi lần đổi topology phải làm bước này** |
