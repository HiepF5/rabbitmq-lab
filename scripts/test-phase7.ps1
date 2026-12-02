# Phase 7 — Idempotency + Duplicate detection (PostgreSQL).
. "$PSScriptRoot\lab-lib.ps1"

$Order = 'lab.order.queue'; $Dlq = 'lab.dlq.queue'
function Reset-All {
    Control-Listener 'order-listener' 'start'
    Clear-Received; Reset-Idempotency
    foreach ($q in $Order, $Dlq, 'lab.retry.queue.1', 'lab.retry.queue.2', 'lab.retry.queue.3') { Clear-Queue $q }
}
function Items { @((Get-Received $Order).items) | Sort-Object receivedAt }
function New-Id { [guid]::NewGuid().ToString() }

# --- 01: gửi trùng messageId 2 lần
Reset-All
$id = New-Id
Send-Msg direct 'order' @{} 'ORDER_CREATED' @{ orderId = 'SYN-I1' } $id $true | Out-Null
Send-Msg direct 'order' @{} 'ORDER_CREATED' @{ orderId = 'SYN-I1' } $id $true | Out-Null
Wait-Until { (Get-Received $Order).total -ge 2 } | Out-Null
Start-Sleep 1
$it = @(Items); $e = Get-Effect $id
$acts = ($it | ForEach-Object { $_.ackAction }) -join ' > '
Assert-That 'TC-IDEM-01 gửi trùng messageId: hiệu ứng nghiệp vụ đúng 1 lần' ($it.Count -eq 2 -and $it[0].ackAction -eq 'ACK' -and $it[1].ackAction -eq 'ACK_DUPLICATE_SKIPPED' -and $e.effectCount -eq 1) "$acts | effectCount=$($e.effectCount)"

# --- 02: 10 bản trùng, 3 consumer tranh nhau
Reset-All
Invoke-Json Post "$Consumer/api/v1/control/listeners/order-listener/tuning?prefetch=5&concurrency=3" $null $ControlHeaders | Out-Null
Control-Listener 'order-listener' 'stop'
$id = New-Id
1..10 | ForEach-Object { Send-Msg direct 'order' @{} 'ORDER_CREATED' @{ n = $_ } $id | Out-Null }
Wait-Until { (Get-QueueInfo $Order).messages -eq 10 } 15 | Out-Null
Control-Listener 'order-listener' 'start'
Wait-Until { (Get-Received $Order).total -ge 10 } 20 | Out-Null
Start-Sleep 1
$it = @(Items); $e = Get-Effect $id
$dups = @($it | Where-Object { $_.ackAction -eq 'ACK_DUPLICATE_SKIPPED' }).Count
$threads = @($it | Select-Object -ExpandProperty thread -Unique).Count
Assert-That 'TC-IDEM-02 10 bản trùng xử lý song song (3 consumer): effect = 1, 9 bị bỏ qua' ($e.effectCount -eq 1 -and $dups -eq 9) "effect=$($e.effectCount) duplicates=$dups threads=$threads"
Invoke-Json Post "$Consumer/api/v1/control/listeners/order-listener/tuning?prefetch=10&concurrency=1" $null $ControlHeaders | Out-Null

# --- 03: commit rồi 'chết' trước ACK -> redelivery -> duplicate bị phát hiện
Reset-All
$m = Send-Msg direct 'order' @{ 'x-test-scenario' = 'PROCESS_NO_ACK'; 'x-fail-times' = '1' } 'ORDER_CREATED' @{ orderId = 'SYN-I3' } $null $true
Wait-Until { (Get-QueueInfo $Order).messages_unacknowledged -eq 1 } 20 | Out-Null
$before = Get-Effect $m.messageId
Control-Listener 'order-listener' 'stop'    # đóng channel: unacked quay lại queue (giống consumer chết)
Wait-Until { (Get-QueueInfo $Order).messages_ready -eq 1 } 20 | Out-Null
Control-Listener 'order-listener' 'start'
Wait-Until { (Get-Received $Order).total -ge 2 } 20 | Out-Null
Start-Sleep 1
$it = @(Items); $after = Get-Effect $m.messageId
$acts = ($it | ForEach-Object { "$($_.ackAction)(redelivered=$($_.redelivered))" }) -join ' > '
Assert-That 'TC-IDEM-03 commit nhưng chưa ACK -> redeliver -> bỏ qua, effect vẫn = 1' ($before.effectCount -eq 1 -and $after.effectCount -eq 1 -and $it[-1].ackAction -eq 'ACK_DUPLICATE_SKIPPED' -and $it[-1].redelivered -and (Wait-Until { (Get-QueueInfo $Order).messages -eq 0 } 15)) "$acts | effect trước=$($before.effectCount) sau=$($after.effectCount)"

# --- 04: retry + idempotency
Reset-All
$m = Send-Msg direct 'order' @{ 'x-test-scenario' = 'FAIL'; 'x-fail-times' = '1' } 'ORDER_CREATED' @{ orderId = 'SYN-I4' } $null $true
Wait-Until { (Get-Received $Order).total -ge 2 } 15 | Out-Null
Start-Sleep 1
$e = Get-Effect $m.messageId
Assert-That 'TC-IDEM-04 lỗi 1 lần rồi retry thành công: effect = 1' ($e.effectCount -eq 1 -and $e.processed) "effect=$($e.effectCount)"

# --- 05: PostgreSQL tạm thời down -> retry -> thành công, không mất, không trùng
Reset-All
Invoke-Docker compose stop postgres
$m = Send-Msg direct 'order' @{} 'ORDER_CREATED' @{ orderId = 'SYN-I5' } $null $true
Start-Sleep 4
Invoke-Docker compose start postgres
$ok = Wait-Until { try { (Get-Effect $m.messageId).effectCount -eq 1 } catch { $false } } 90
$it = @(Items)
$acts = ($it | ForEach-Object { $_.ackAction }) -join ' > '
Assert-That 'TC-IDEM-05 DB down tạm thời: retry, sau đó xử lý đúng 1 lần' ($ok -and (Get-QueueInfo $Dlq).messages -eq 0) "$acts | effect ok=$ok"

Reset-All
Show-Summary
