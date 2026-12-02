# Phase 4 — ACK modes, NACK/Reject/Requeue, Prefetch, Concurrency. Cần profile lab (X-Lab-Token).
. "$PSScriptRoot\lab-lib.ps1"

$Order = 'lab.order.queue'; $Dlq = 'lab.dlq.queue'
function Reset-All {
    Clear-Received
    foreach ($q in $Order, $Dlq, 'lab.ack.auto.queue', 'lab.ack.none.queue') { Clear-Queue $q }
}
function Control($Path, $Method = 'Post') { Invoke-Json $Method "$Consumer/api/v1/control/listeners$Path" $null $ControlHeaders }
function Items([string]$q) { @((Get-Received $q).items) | Sort-Object receivedAt }
function QStat([string]$q) { Get-QueueInfo $q }
function WaitQ([string]$qn, [scriptblock]$pred, [int]$sec = 20) { $sb = { $info = QStat $qn; & $pred $info }.GetNewClosure(); Wait-Until $sb $sec }

Control '/order-listener/tuning?prefetch=10&concurrency=1' | Out-Null
Reset-All

# --- Manual ACK
$m = Send-Msg direct 'order' @{ 'x-test-scenario' = 'OK' }
Wait-Until { (Get-Received $Order).total -ge 1 } | Out-Null
$i = @(Items $Order)
Assert-That 'TC-ACK-01 manual ACK' ($i.Count -eq 1 -and $i[0].ackAction -eq 'ACK') "action=$($i[0].ackAction)"
Assert-That 'TC-ACK-01b queue rỗng sau ACK' (WaitQ $Order { param($q) $q.messages -eq 0 }) ''

# --- NACK requeue / REJECT requeue: lần 1 requeue, lần 2 được giao lại và ACK (cờ redelivered chỉ báo cáo, không đảm bảo)
foreach ($sc in 'NACK_REQUEUE', 'REJECT_REQUEUE') {
    Reset-All
    Send-Msg direct 'order' @{ 'x-test-scenario' = $sc; 'x-fail-times' = '1' } | Out-Null
    Wait-Until { (Get-Received $Order).total -ge 2 } | Out-Null
    $i = @(Items $Order)
    $ok = $i.Count -eq 2 -and $i[0].ackAction -eq $sc -and -not $i[0].redelivered -and $i[1].ackAction -eq 'ACK' -and $i[1].redelivered
    Assert-That "TC-ACK-02 $sc -> redelivery" $ok "$(($i | ForEach-Object { "$($_.ackAction)/redelivered=$($_.redelivered)" }) -join ' | ')"
}

# --- NACK / REJECT requeue=false -> DLQ
foreach ($sc in 'NACK_DROP', 'REJECT_DROP') {
    Reset-All
    Send-Msg direct 'order' @{ 'x-test-scenario' = $sc } | Out-Null
    $ok = WaitQ $Dlq { param($q) $q.messages -eq 1 } 20
    $oq = QStat $Order
    Assert-That "TC-ACK-03 $sc -> DLQ" ($ok -and $oq.messages -eq 0) "dlq=$((QStat $Dlq).messages) order=$($oq.messages)"
}

# --- NO_ACK: unacked, stop listener -> trả về ready, start -> redelivered=true
Reset-All
Send-Msg direct 'order' @{ 'x-test-scenario' = 'NO_ACK' } | Out-Null
$ok1 = WaitQ $Order { param($q) $q.messages_unacknowledged -eq 1 } 20
Control '/order-listener/stop' | Out-Null
$ok2 = WaitQ $Order { param($q) $q.messages_ready -eq 1 -and $q.messages_unacknowledged -eq 0 } 20
Clear-Received
Control '/order-listener/start' | Out-Null
Wait-Until { (Get-Received $Order).total -ge 1 } | Out-Null
$i = @(Items $Order)
Assert-That 'TC-ACK-04 NO_ACK -> unacked -> redelivered khi consumer dừng/chạy lại' ($ok1 -and $ok2 -and $i.Count -ge 1 -and $i[0].redelivered) "unacked=$ok1 requeued=$ok2 redelivered=$($i[0].redelivered)"
Control '/order-listener/stop' | Out-Null; Clear-Queue $Order; Control '/order-listener/start' | Out-Null

# --- Spring AUTO: exception -> NACK requeue -> redelivered
Reset-All
Send-Msg direct 'ack.auto' @{ 'x-test-scenario' = 'FAIL'; 'x-fail-times' = '1' } | Out-Null
Wait-Until { (Get-Received 'lab.ack.auto.queue').total -ge 2 } | Out-Null
$i = @(Items 'lab.ack.auto.queue')
Assert-That 'TC-ACK-05 Spring AUTO: exception -> redelivery' ($i.Count -eq 2 -and $i[1].redelivered -and $i[1].ackAction -eq 'AUTO_ACK') "$(($i | ForEach-Object { $_.ackAction }) -join ' | ')"

# --- NONE (RabbitMQ autoAck): exception -> message MẤT
Reset-All
Send-Msg direct 'ack.none' @{ 'x-test-scenario' = 'FAIL' } | Out-Null
Wait-Until { (Get-Received 'lab.ack.none.queue').total -ge 1 } | Out-Null
Start-Sleep 3
$i = @(Items 'lab.ack.none.queue'); $q = QStat 'lab.ack.none.queue'
Assert-That 'TC-ACK-06 NONE autoAck: lỗi -> mất message, không redeliver' ($i.Count -eq 1 -and $q.messages -eq 0) "deliveries=$($i.Count) queue=$($q.messages)"

# --- Prefetch: unacked tối đa = prefetch
Reset-All
Control '/order-listener/tuning?prefetch=1&concurrency=1' | Out-Null
1..20 | ForEach-Object { Send-Msg direct 'order' @{ 'x-test-scenario' = 'SLOW'; 'x-process-ms' = '3000' } | Out-Null }
$ok1 = WaitQ $Order { param($q) $q.messages_unacknowledged -eq 1 } 20
Control '/order-listener/tuning?prefetch=4&concurrency=1' | Out-Null
$ok4 = WaitQ $Order { param($q) $q.messages_unacknowledged -eq 4 } 20
Assert-That 'TC-PREFETCH-01 unacked == prefetch (1 rồi 4)' ($ok1 -and $ok4) "prefetch1=$ok1 prefetch4=$ok4"
Control '/order-listener/stop' | Out-Null; Clear-Queue $Order

# --- Concurrency: 3 consumer => 3 thread
Reset-All
Control '/order-listener/tuning?prefetch=1&concurrency=3' | Out-Null; Control '/order-listener/start' | Out-Null
$t0 = Get-Date
1..9 | ForEach-Object { Send-Msg direct 'order' @{ 'x-test-scenario' = 'SLOW'; 'x-process-ms' = '500' } | Out-Null }
Wait-Until { (Get-Received $Order).total -ge 9 } 30 | Out-Null
$dur = ((Get-Date) - $t0).TotalSeconds
$threads = @((Items $Order) | Select-Object -ExpandProperty thread -Unique)
Assert-That 'TC-CONC-01 concurrency=3 -> 3 thread xử lý song song' ($threads.Count -eq 3 -and $dur -lt 4.0) "threads=$($threads.Count) tổng=$([math]::Round($dur,1))s (tuần tự sẽ ~4.5s)"

Control '/order-listener/tuning?prefetch=10&concurrency=1' | Out-Null
Show-Summary
