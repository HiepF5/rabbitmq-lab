# API_DOCUMENTATION

> Swagger UI là nguồn chính: Producer http://localhost:8081/swagger-ui.html · Consumer http://localhost:8082/swagger-ui.html. Bản nháp, cần review.
> Endpoint tạo lỗi chỉ tồn tại ở profile `lab` và yêu cầu header `X-Lab-Token` (= `LAB_CONTROL_TOKEN` trong `.env`). Chỉ gửi dữ liệu synthetic.

## Producer (:8081)

| Method + path | Mục đích |
|---|---|
| `POST /api/v1/publish/direct` · `/fanout` · `/topic` · `/headers` | Publish 1 message. Query `waitConfirm=true` chờ confirm |
| `POST /api/v1/publish/batch` | Publish `count` (≤10 000) message, chờ confirm toàn bộ, trả thống kê + msg/s |
| `GET /api/v1/publish/status/{messageId}` · `GET /api/v1/publish/status?state=` · `DELETE …/status` | Trạng thái publish (in-memory) |

Body (`PublishRequest`): `routingKey`, `type` (bắt buộc), `payload`, `headers`, `persistent` (mặc định true), `messageId` (UUID, để gửi trùng), `expirationMs`, `priority` (0..10).

| HTTP | Khi |
|---|---|
| 202 | async, trạng thái `PENDING` |
| 200 | `waitConfirm=true`, `CONFIRMED` |
| 422 | `UNROUTABLE` (basic.return 312) |
| 503 | `NACKED` / `TIMEOUT` / `BROKER_UNAVAILABLE` |
| 400 | validation |

Ví dụ:
```bash
curl -X POST "http://localhost:8081/api/v1/publish/direct?waitConfirm=true" -H "Content-Type: application/json" \
  -d '{"routingKey":"order","type":"ORDER_CREATED","payload":{"orderId":"SYN-0001"}}'
```

Header điều khiển consumer (đặt trong `headers`): `x-test-scenario` ∈ `OK, SLOW, NACK_REQUEUE, REJECT_REQUEUE, NACK_DROP, REJECT_DROP, NO_ACK, FAIL, POISON, PROCESS_NO_ACK, CRASH, CRASH_AFTER_COMMIT`; `x-process-ms`; `x-fail-times`.

## Consumer (:8082)

| Method + path | Mục đích |
|---|---|
| `GET /api/v1/received?queue=&limit=` | Mỗi lần giao (kể cả redelivery): `ackAction`, `redelivered`, `thread` |
| `DELETE /api/v1/control/received` | Xóa lịch sử đã nhận (`X-Lab-Token`) |
| `GET /api/v1/idempotency/stats` · `GET /api/v1/idempotency/messages/{id}` | Số dòng DB; `effectCount` của 1 message |
| `GET /api/v1/control/listeners` · `POST …/{id}/stop` · `…/start` · `…/tuning?prefetch=&concurrency=` | Điều khiển listener (`X-Lab-Token`) |
| `DELETE /api/v1/control/idempotency` | Xóa dữ liệu idempotency (`X-Lab-Token`) |

Listener id: `order-listener` (manual ACK), `basic-listener`, `ack-auto-listener`, `ack-none-listener`, `autodelete-listener`.

Actuator: `/actuator/health`, `/actuator/health/liveness`, `/actuator/metrics`.

## Giới hạn và quy tắc bảo vệ (từ review)

- Cổng host bind `127.0.0.1` (chỉ máy chạy lab truy cập được).
- Producer **chỉ chuyển tiếp** header `x-test-scenario`, `x-process-ms`, `x-fail-times` khi `lab.scenarios-enabled=true` (profile `lab`); header nội bộ `x-retry-count`, `x-original-routing-key` luôn bị loại.
- `payload` tối đa 64 KB (HTTP 413); `x-process-ms` tối đa 20 000 ms.
- Token `LAB_CONTROL_TOKEN=CHANGE_ME` bị coi như chưa cấu hình → mọi control API trả 401.

## Bổ sung (phase 12)

| Method + path | Mục đích |
|---|---|
| `POST /api/v1/control/dlq/replay?max=&stripScenario=` | Replay DLQ về exchange/routing key gốc (`X-Lab-Token`). Message không rõ đích được giữ lại, đếm ở `skippedNoOrigin` |
| `POST /api/v1/control/idempotency/cleanup?olderThanSeconds=` | Dọn `processed_message` quá hạn (`X-Lab-Token`). Job nền tự chạy với retention 24h |
| `DELETE /api/v1/control/publish-status` (producer) | Xóa trạng thái publish (`X-Lab-Token`; thay cho `DELETE /api/v1/publish/status` cũ) |
| `DELETE /api/v1/control/received` (consumer) | Xóa lịch sử đã nhận (`X-Lab-Token`) |

## Xác thực API (opt-in)

Đặt `LAB_API_KEY` và chạy với `docker-compose.apikey.yml` ⇒ mọi `/api/**` (trừ `/api/v1/control/**`) cần header `X-Api-Key: <LAB_API_KEY>`; thiếu/sai ⇒ 401. Control API vẫn dùng `X-Lab-Token`. Actuator và Swagger không cần key. `LAB_API_KEY=CHANGE_ME` bị coi là cấu hình sai (từ chối tất cả). Swagger UI: dùng nút *Authorize*/thêm header thủ công khi bật chế độ này.
