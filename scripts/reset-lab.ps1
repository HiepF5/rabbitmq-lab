# Reset môi trường lab trên Windows PowerShell: dừng container và XÓA volume.
$ErrorActionPreference = "Stop"
Set-Location (Join-Path $PSScriptRoot "..")
$ans = Read-Host "Xóa toàn bộ dữ liệu RabbitMQ + PostgreSQL của lab? [y/N]"
if ($ans -ne "y") { Write-Host "Hủy."; exit 0 }
docker compose down -v --remove-orphans
docker compose up -d --build
docker compose ps
