#!/bin/sh
# Reset toàn bộ môi trường lab: dừng container và XÓA volume (queue, message, DB).
# Dùng sau các test destructive hoặc khi đổi mật khẩu admin.
set -eu
cd "$(dirname "$0")/.."
printf "Xóa toàn bộ dữ liệu RabbitMQ + PostgreSQL của lab? [y/N] "
read -r ans
[ "$ans" = "y" ] || { echo "Hủy."; exit 0; }
docker compose down -v --remove-orphans
docker compose up -d --build
docker compose ps
