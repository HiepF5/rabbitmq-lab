# Phase 11 — Performance & Throughput (single node). Số liệu đo trên máy chạy lab, KHÔNG phải benchmark chuẩn.
# Mỗi message của order queue = 1 DB transaction (processed_message + order_effect) + ACK thủ công.
. "$PSScriptRoot\lab-lib.ps1"

$N = 3000
$Order = 'lab.order.queue'
function Wait-Effects([int]$n, [int]$sec) { Wait-Until { try { (Invoke-Json Get "$Consumer/api/v1/idempotency/stats").orderEffects -ge $n } catch { $false } } $sec }
function Tune([int]$prefetch, [int]$conc) { Invoke-Json Post "$Consumer/api/v1/control/listeners/order-listener/tuning?prefetch=$prefetch&concurrency=$conc" $null $ControlHeaders | Out-Null }
$report = @()

# --- Publisher: persistent vs transient, có confirm (batch chờ confirm toàn bộ)
Control-Listener 'order-listener' 'stop'
foreach ($mode in @(@{ n = 'persistent'; p = $true }, @{ n = 'transient'; p = $false })) {
    Clear-Queue $Order; Start-Sleep 1
    $b = Invoke-Json Post "$Producer/api/v1/publish/batch" @{ exchange = 'DIRECT'; count = $N; routingKey = 'order'; type = 'PERF'; persistent = $mode.p }
    $ok = $b.states.CONFIRMED -eq $N
    $report += "publish $($mode.n): $N msg, $($b.totalMillis) ms, $($b.msgPerSecond) msg/s, CONFIRMED=$($b.states.CONFIRMED)"
    Assert-That "TC-PERF-01 publish $($mode.n) có confirm: $N/$N CONFIRMED" $ok "$($b.msgPerSecond) msg/s"
}

# --- Consumer: drain N message với các cấu hình khác nhau
$configs = @(@{ p = 1; c = 1 }, @{ p = 50; c = 1 }, @{ p = 50; c = 4 }, @{ p = 100; c = 8 })
foreach ($cfg in $configs) {
    Control-Listener 'order-listener' 'stop'
    Clear-Queue $Order; Reset-Idempotency; Clear-Received
    Invoke-Json Post "$Producer/api/v1/publish/batch" @{ exchange = 'DIRECT'; count = $N; routingKey = 'order'; type = 'PERF' } | Out-Null
    Wait-Until { (Get-QueueInfo $Order).messages_ready -ge $N } 30 | Out-Null
    Tune $cfg.p $cfg.c
    $t0 = Get-Date
    Control-Listener 'order-listener' 'start'
    $done = Wait-Effects $N 300
    $sec = ((Get-Date) - $t0).TotalSeconds
    $eff = (Invoke-Json Get "$Consumer/api/v1/idempotency/stats").orderEffects
    $rate = [math]::Round($N / $sec, 1)
    $report += "consume prefetch=$($cfg.p) concurrency=$($cfg.c): $N msg trong $([math]::Round($sec,1)) s = $rate msg/s (effects=$eff)"
    Assert-That "TC-PERF-02 consume prefetch=$($cfg.p) concurrency=$($cfg.c): xử lý đủ $N, mỗi message đúng 1 hiệu ứng" ($done -and $eff -eq $N) "$rate msg/s"
}

Tune 10 1; Control-Listener 'order-listener' 'start'
Write-Host "`n===== KẾT QUẢ ĐO =====" -ForegroundColor Cyan
$report | ForEach-Object { Write-Host $_ }
Show-Summary
