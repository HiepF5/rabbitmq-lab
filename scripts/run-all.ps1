# Chạy toàn bộ testcase tự động trên stack single-node (docker compose up -d). Mất ~15-20 phút.
# Cluster (phase 10) chạy riêng: docker compose -f docker-compose.cluster.yml up -d --build ; scripts\test-phase10.ps1
$phases = 3, 4, 5, 6, 7, 8, 9, 11, 12
$failed = @()
foreach ($p in $phases) {
    Write-Host "`n########## PHASE $p ##########" -ForegroundColor Cyan
    & powershell -NoProfile -File "$PSScriptRoot\test-phase$p.ps1"
    if ($LASTEXITCODE -ne 0) { $failed += $p }
}
Write-Host "`n===== TỔNG KẾT =====" -ForegroundColor Cyan
if ($failed.Count -eq 0) { Write-Host "Tất cả phase PASS" -ForegroundColor Green } else { Write-Host "Phase FAIL: $($failed -join ', ')" -ForegroundColor Red; exit 1 }
