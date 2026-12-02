#!/bin/bash
# =============================================================================
# Chạy 1 lần khi volume PostgreSQL còn trống (cơ chế docker-entrypoint-initdb.d).
# Tạo user ứng dụng riêng (không dùng superuser) cho consumer-service.
# Bảng nghiệp vụ do consumer-service tạo ở Phase 4 (schema.sql).
# =============================================================================
set -euo pipefail

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
  -v app_user="$CONSUMER_DB_USER" -v app_pass="$CONSUMER_DB_PASSWORD" <<'SQL'
CREATE ROLE :"app_user" LOGIN PASSWORD :'app_pass';
CREATE SCHEMA IF NOT EXISTS lab AUTHORIZATION :"app_user";
REVOKE ALL ON SCHEMA public FROM PUBLIC;
ALTER ROLE :"app_user" SET search_path = lab;
SQL
