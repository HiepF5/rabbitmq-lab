# Sinh CA tự ký + chứng chỉ server + chứng chỉ client (mTLS) cho lab. CHỈ DÙNG CHO LAB. Cần Docker (image alpine/openssl).
# Kết quả trong docker/certs/ (bị .gitignore): ca.pem, server.pem/.key, client-producer.pem/.key, client-consumer.pem/.key.
# ca.key chỉ nằm trên host, KHÔNG mount vào container.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$out = Join-Path $root 'docker\certs'
New-Item -ItemType Directory -Force $out | Out-Null
$serverExt = @"
subjectAltName = DNS:rabbitmq,DNS:localhost,DNS:rabbit1,DNS:rabbit2,DNS:rabbit3,DNS:haproxy,IP:127.0.0.1
extendedKeyUsage = serverAuth
basicConstraints = CA:FALSE
"@
$clientExt = @"
extendedKeyUsage = clientAuth
basicConstraints = CA:FALSE
"@
Set-Content -Path (Join-Path $out 'server.ext') -Value $serverExt -Encoding ascii
Set-Content -Path (Join-Path $out 'client.ext') -Value $clientExt -Encoding ascii
$script = @'
set -e
cd /out
openssl genrsa -out ca.key 4096 2>/dev/null
openssl req -x509 -new -nodes -key ca.key -sha256 -days 825 -subj "/CN=RabbitMQ Lab CA" -out ca.pem
openssl genrsa -out server.key 2048 2>/dev/null
openssl req -new -key server.key -subj "/CN=rabbitmq" -out server.csr
openssl x509 -req -in server.csr -CA ca.pem -CAkey ca.key -CAcreateserial -out server.pem -days 365 -sha256 -extfile server.ext 2>/dev/null
# Key server thuộc uid 999 (user rabbitmq trong container), quyền 600.
chown 999:999 server.key 2>/dev/null || true
chmod 600 server.key 2>/dev/null || true
[ "$LAB_KEY_MODE" = "644" ] && chmod 644 server.key
# Chứng chỉ client (mTLS): mỗi service một cert riêng (CN = tên service). Service chạy bằng user không phải root trong container
# và cần đọc key qua bind mount → LAB: quyền 644 (key chỉ được mount vào đúng container sở hữu nó). Production: secret manager.
for n in producer consumer; do
  openssl genrsa -out client-$n.key 2048 2>/dev/null
  openssl req -new -key client-$n.key -subj "/CN=lab-$n" -out client-$n.csr
  openssl x509 -req -in client-$n.csr -CA ca.pem -CAkey ca.key -CAcreateserial -out client-$n.pem -days 365 -sha256 -extfile client.ext 2>/dev/null
  chmod 644 client-$n.key
  rm -f client-$n.csr
done
rm -f server.csr ca.srl
echo "[certs] ok"
'@
$tmp = Join-Path $out 'gen.sh'
[IO.File]::WriteAllText($tmp, ($script -replace "`r`n", "`n"))
docker run --rm -e LAB_KEY_MODE=$env:LAB_KEY_MODE --entrypoint sh -v "${out}:/out" alpine/openssl /out/gen.sh
Remove-Item $tmp, (Join-Path $out 'server.ext'), (Join-Path $out 'client.ext') -ErrorAction SilentlyContinue
Write-Host "Chứng chỉ ở $out (ca.key KHÔNG mount vào container)"
