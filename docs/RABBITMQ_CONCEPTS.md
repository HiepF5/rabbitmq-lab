# RABBITMQ_CONCEPTS — Khái niệm nền tảng

> Bản nháp, cần review. Mỗi khẳng định về hành vi đều có testcase tương ứng trong `TEST_CASES.md`.

## 1. Mô hình

```
Producer ──publish──► Exchange ──binding(routing key / header)──► Queue ──deliver──► Consumer
                      (định tuyến)                               (lưu trữ)            (ACK)
```

- **Producer không gửi thẳng vào queue.** Nó gửi tới exchange; exchange quyết định queue nào nhận dựa trên binding.
- **Queue lưu message** cho tới khi consumer ACK (hoặc message hết hạn/bị dead-letter).
- **Message ≠ đã xử lý.** Ba mốc khác nhau, đừng nhầm:

| Mốc | Ý nghĩa | Cơ chế |
|---|---|---|
| Publisher Confirm | Broker đã nhận trách nhiệm | `publisher-confirm-type=correlated` |
| Routing | Có queue khớp | `mandatory` + `basic.return` |
| Consumer ACK | Consumer đã xử lý xong | `basicAck` |

## 2. Bảng thuật ngữ

| Thuật ngữ | Giải thích ngắn | Trong lab |
|---|---|---|
| vhost | Không gian tên cô lập (exchange/queue/user permission) | `lab` |
| Exchange | Bộ định tuyến: direct, fanout, topic, headers | `lab.*.exchange` |
| Binding | Luật nối exchange → queue | `TopologyConfig` |
| Durable | Định nghĩa exchange/queue còn sau restart | hầu hết queue |
| Persistent | Nội dung message ghi đĩa (`delivery_mode=2`) | mặc định của producer |
| Prefetch | Số message chưa ACK tối đa mỗi consumer được giữ | `lab.consumer.order.prefetch` |
| DLX / DLQ | Exchange / queue nhận message bị từ chối, hết hạn, tràn queue | `lab.dlx.exchange` / `lab.dlq.queue` |
| Quorum queue | Queue nhân bản bằng Raft, chịu lỗi node | `lab.payment.queue` |

## 3. Durable ≠ Persistent (hay nhầm)

Sống sót qua restart broker cần **cả hai**: queue durable **và** message persistent.
Kiểm chứng: `TC-PERSIST-01` (chỉ message persistent còn lại trong queue durable) và `TC-DUR-01` (queue non-durable mất hẳn dù message persistent).

## 4. Sơ đồ topology của lab

Xem `EXCHANGE_AND_QUEUE.md`.
