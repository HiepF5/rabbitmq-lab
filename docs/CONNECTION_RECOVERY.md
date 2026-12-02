# CONNECTION_RECOVERY — Mất kết nối, crash, restart

> Bản nháp, cần review.

## 1. Cơ chế

| Phía | Cơ chế | Cấu hình |
|---|---|---|
| Consumer | Listener container tự nối lại với **exponential backoff 1s → 30s** (chống reconnect storm); `RabbitAdmin` declare lại topology mỗi lần có connection mới | `ListenerFactoryConfig` |
| Producer | `CachingConnectionFactory` tạo lại connection khi publish; khi broker down ⇒ `503 BROKER_UNAVAILABLE` (không treo) | `connection-timeout: 5s` |
| Heartbeat | 30s — phát hiện kết nối chết | `requested-heartbeat` |
| Docker | `restart: on-failure:5` dựng lại service crash; `docker compose stop` thì **không** tự dậy | compose |

Spring AMQP tắt automatic recovery của client Java và dùng cơ chế của container — lab không bật cả hai để tránh chồng chéo.

## 2. Kết quả kiểm chứng (TC-RECOV-*)

| Tình huống | Kết quả |
|---|---|
| Broker restart khi rảnh | consumer tự nối lại, topology còn, producer gửi lại được (01) |
| Broker restart khi 10 message đang xử lý | 10/10 xử lý đúng 1 lần — message chưa ACK được giao lại, idempotency chặn trùng (02) |
| Consumer crash (`Runtime.halt`) trước xử lý | container dậy, message giao lại, xử lý 1 lần (03) |
| Consumer crash sau COMMIT, trước ACK | giao lại, bị phát hiện trùng, effect = 1 (04) |
| Consumer tắt | message dồn trong queue; bật lại xử lý đủ (05) |
| Broker down với producer | `503 BROKER_UNAVAILABLE`; broker lên lại, producer tự gửi được **không cần restart** (06) |
| Producer restart | message đã CONFIRMED vẫn còn trong queue (07) |

## 3. Điều chưa kiểm chứng

- Network partition **giữa các node RabbitMQ** (partition consumer↔broker đã test: TC-RECOV-08, phát hiện sau ~60–80s nhờ heartbeat 30s).
- Trạng thái publish của producer là in-memory: producer restart ⇒ mất lịch sử `PublishTracker` (message đã confirm vẫn an toàn trong broker).
