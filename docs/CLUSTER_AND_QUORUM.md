# CLUSTER_AND_QUORUM — Cluster 3 node, Quorum Queue, Failover

> Bản nháp, cần review.

## 1. Chạy cluster

```bash
docker compose down                                        # dừng single-node (trùng cổng)
docker compose -f docker-compose.cluster.yml up -d --build
```

Cần `RABBITMQ_ERLANG_COOKIE` trong `.env` (cùng giá trị trên 3 node). 3 node `rabbit1..3` (AMQP 5672/5673/5674, UI 15672/15673/15674), hình thành cluster bằng `classic_config`, `cluster_partition_handling = pause_minority`.
Producer/consumer nối qua **HAProxy** (`RABBITMQ_ADDRESSES=haproxy:5672`). Muốn failover phía client thay thế: `rabbit1:5672,rabbit2:5672,rabbit3:5672`.

## 2. Classic vs Quorum

| | Classic | Quorum |
|---|---|---|
| Vị trí dữ liệu | **1 node** | nhân bản Raft trên nhiều node (lab: 3) |
| Node chết | queue **không khả dụng** tới khi node lên lại | bầu leader mới, tiếp tục phục vụ |
| Giới hạn giao lại | không | `x-delivery-limit` |
| Phù hợp | dữ liệu tạm, throughput cao, priority | dữ liệu quan trọng (payment) |

## 3. Kết quả kiểm chứng (TC-CLUSTER/FAIL)

- **TC-FAIL-01**: kill node leader của `lab.payment.queue` khi có 20 message tồn đọng ⇒ leader mới được bầu, publish tiếp 5 message khi 1 node chết đều CONFIRMED, consumer nhận đủ **25/25**.
- **TC-FAIL-02**: node quay lại ⇒ replica đồng bộ (`online=3`).
- **TC-FAIL-03**: classic queue nằm trên node chết ⇒ không khả dụng, publish tới nó lỗi (`ERROR`); node lên lại ⇒ phục hồi.
- **TC-FAIL-04**: kill node mà consumer đang nối ⇒ consumer tự nối sang node khác, producer vẫn gửi được.

## 4. Quorum cần đa số

3 node chịu được mất 1. Mất 2 node ⇒ mất đa số ⇒ quorum queue ngừng phục vụ (TC-FAIL-05). `pause_minority` ưu tiên nhất quán hơn khả dụng.

## 5. Load balancer, partition, mất đa số (đã test)

- **HAProxy** (`docker/haproxy/haproxy.cfg`, TCP, health check 2s) đứng trước 3 node; producer/consumer nối `haproxy:5672`; cổng ngoài `127.0.0.1:5670`. TC-LB-01.
- **Partition 1 node** (rabbit3 mất mạng): đa số (rabbit1+2) vẫn phục vụ, publish 200; rabbit3 tạm dừng (`pause_minority`); nối lại thì rejoin. TC-PARTITION-01 (phát hiện chậm ~60s do net tick).
- **Mất đa số** (2/3 node chết): publish **không** được xác nhận; node lên lại thì hồi phục. TC-FAIL-05.

## 6. Chưa kiểm chứng

TLS giữa client↔broker và giữa các node; thay đổi thành viên quorum thủ công; partition kéo dài (nhiều giờ).
