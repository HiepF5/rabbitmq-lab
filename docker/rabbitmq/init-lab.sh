#!/bin/sh
# =============================================================================
# Khởi tạo vhost + user theo nguyên tắc least privilege qua Management HTTP API.
# Chạy 1 lần bởi service 'rabbitmq-init' (image curl). Idempotent: chạy lại không lỗi.
# Credential lấy từ biến môi trường, không hardcode.
# =============================================================================
set -eu

# Management API: HTTP (mặc định) hoặc HTTPS khi RABBITMQ_MGMT_SCHEME=https (kèm CA tại /certs/ca.pem)
SCHEME="${RABBITMQ_MGMT_SCHEME:-http}"
if [ "$SCHEME" = "https" ]; then PORT=15671; CURL_TLS="--cacert /certs/ca.pem"; else PORT=15672; CURL_TLS=""; fi
API="${SCHEME}://${RABBITMQ_MGMT_HOST:-rabbitmq}:${PORT}/api"
AUTH="${RABBITMQ_ADMIN_USER}:${RABBITMQ_ADMIN_PASSWORD}"
VHOST="${RABBITMQ_VHOST}"

# Fail-fast: không cho chạy với mật khẩu mẫu trong .env.example
for v in "$RABBITMQ_ADMIN_PASSWORD" "$RABBITMQ_PRODUCER_PASSWORD" "$RABBITMQ_CONSUMER_PASSWORD"; do
  if [ "$v" = "CHANGE_ME" ]; then
    echo "[init] LỖI: còn mật khẩu CHANGE_ME trong .env — hãy đổi trước khi chạy" >&2
    exit 1
  fi
done

for v in "$RABBITMQ_ADMIN_PASSWORD" "$RABBITMQ_PRODUCER_PASSWORD" "$RABBITMQ_CONSUMER_PASSWORD"; do
  case "$v" in
    *\"*|*\\*) echo "[init] LỖI: mật khẩu không được chứa dấu \" hoặc \ (hỏng JSON) — dùng chuỗi hex" >&2; exit 1 ;;
  esac
done

call() { # method path [json]
  if [ $# -eq 3 ]; then
    curl -fsS $CURL_TLS -u "$AUTH" -X "$1" -H "content-type: application/json" "$API$2" -d "$3" >/dev/null
  else
    curl -fsS $CURL_TLS -u "$AUTH" -X "$1" "$API$2" >/dev/null
  fi
}

echo "[init] tạo vhost '${VHOST}'"
call PUT "/vhosts/${VHOST}" '{"description":"RabbitMQ lab","default_queue_type":"classic"}'

echo "[init] admin có toàn quyền trên vhost lab (dùng cho Management UI)"
call PUT "/permissions/${VHOST}/${RABBITMQ_ADMIN_USER}" '{"configure":".*","write":".*","read":".*"}'

echo "[init] user producer: chỉ declare/publish lên exchange lab.*, không đọc queue"
call PUT "/users/${RABBITMQ_PRODUCER_USER}" "{\"password\":\"${RABBITMQ_PRODUCER_PASSWORD}\",\"tags\":\"\"}"
call PUT "/permissions/${VHOST}/${RABBITMQ_PRODUCER_USER}" \
  '{"configure":"^lab\\..*\\.exchange$","write":"^lab\\..*\\.exchange$","read":"^$"}'

echo "[init] user consumer: owner topology (exchange/queue/binding lab.* và queue server-named amq.gen-*)"
call PUT "/users/${RABBITMQ_CONSUMER_USER}" "{\"password\":\"${RABBITMQ_CONSUMER_PASSWORD}\",\"tags\":\"\"}"
call PUT "/permissions/${VHOST}/${RABBITMQ_CONSUMER_USER}" \
  '{"configure":"^(lab\\..*|amq\\.gen-.*)$","write":"^(lab\\..*|amq\\.gen-.*)$","read":"^(lab\\..*|amq\\.gen-.*)$"}'

echo "[init] hoàn tất"
