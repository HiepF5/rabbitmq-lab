# Phase 12 — DLX cho notification/audit, JSON hỏng, replay DLQ, dọn idempotency.
. "$PSScriptRoot\lab-lib.ps1"

$Order = 'lab.order.queue'; $Dlq = 'lab.dlq.queue'
function Peek([string]$q, [int]$n = 10) { $r = Invoke-Mgmt Post "queues/$Vhost/$q/get" @{ count = $n; ackmode = 'ack_requeue_true'; encoding = 'auto' }; foreach ($x in $r) { foreach ($y in $x) { $y } } }
function Reset-All { Control-Listener 'order-listener' 'start'; Control-Listener 'basic-listener' 'start'; Clear-Received; Reset-Idempotency
    foreach ($q in $Order, $Dlq, 'lab.notification.queue', 'lab.audit.queue', 'lab.retry.queue.1', 'lab.retry.queue.2', 'lab.retry.queue.3') { Clear-Queue $q } }
function Raw-Publish([string]$Queue, [string]$Body, [hashtable]$Headers = @{}, [string]$Id = ([guid]::NewGuid().ToString())) {
    Invoke-Mgmt Post "exchanges/$Vhost/amq.default/publish" @{ properties = @{ delivery_mode = 2; message_id = $Id; content_type = 'application/json'; headers = $Headers }; routing_key = $Queue; payload = $Body; payload_encoding = 'string' } | Out-Null; $Id }

# --- 01: poison ở notification + audit (fanout) -> DLQ, không lặp vô hạn
Reset-All
$m = Send-Msg fanout '' @{ 'x-test-scenario' = 'POISON' } 'POISON_FANOUT' @{ k = 'p' } $null $true
$ok = Wait-Until { @(Peek $Dlq 10).Count -ge 2 } 25
Start-Sleep 3
$d = @(Peek $Dlq 10)
$queues = ($d | ForEach-Object { $_.properties.headers.'x-death'[0].queue } | Sort-Object) -join ','
$deliv = (Get-Received).total
Assert-That 'TC-DLQ-03 poison ở notification/audit: mỗi queue giao 1 lần rồi vào DLQ (không lặp vô hạn)' ($ok -and $d.Count -eq 2 -and $queues -eq 'lab.audit.queue,lab.notification.queue' -and $deliv -eq 2) "dlq=$($d.Count) queues=$queues số lần giao=$deliv"

# --- 02: JSON hỏng -> reject không requeue -> DLQ
Reset-All
$bad = Raw-Publish 'lab.audit.queue' 'khong-phai-json'
$ok = Wait-Until { @(Peek $Dlq 10).Count -ge 1 } 25
$d = @(Peek $Dlq 10)
Assert-That 'TC-DLQ-04 JSON hỏng ở audit queue: vào DLQ, không mất, không lặp' ($ok -and $d.Count -eq 1 -and $d[0].properties.message_id -eq $bad -and (Get-QueueInfo 'lab.audit.queue').messages -eq 0) "dlq=$($d.Count) reason=$($d[0].properties.headers.'x-death'[0].reason)"

# --- 03: replay DLQ về exchange/routing key gốc
Reset-All
$m = Send-Msg direct 'order' @{ 'x-test-scenario' = 'POISON' } 'ORDER_CREATED' @{ k = 'replay' } $null $true
Wait-Until { @(Peek $Dlq 10).Count -ge 1 } 25 | Out-Null
$before = (Get-Effect $m.messageId).effectCount
$r = Invoke-Json Post "$Consumer/api/v1/control/dlq/replay?stripScenario=true" $null $ControlHeaders
$done = Wait-Until { (Get-Effect $m.messageId).effectCount -eq 1 } 25
$dlqLeft = Wait-Until { @(Peek $Dlq 10).Count -eq 0 } 15
Assert-That 'TC-DLQ-05 replay DLQ: message về order queue, xử lý đúng 1 lần, DLQ rỗng' ($before -eq 0 -and $r.replayed -eq 1 -and $done -and $dlqLeft) "trước=$before replayed=$($r.replayed) xử lý=$done dlq rỗng=$dlqLeft"

# --- 04: replay không có đích (message thiếu x-death) -> giữ lại trong DLQ
Reset-All
Raw-Publish $Dlq 'x' | Out-Null
$r = Invoke-Json Post "$Consumer/api/v1/control/dlq/replay" $null $ControlHeaders
Assert-That 'TC-DLQ-06 replay message không rõ đích gốc: không mất, giữ lại DLQ' ($r.replayed -eq 0 -and $r.skippedNoOrigin -eq 1 -and @(Peek $Dlq 10).Count -eq 1) "replayed=$($r.replayed) skipped=$($r.skippedNoOrigin)"

# --- 05: dọn processed_message
Reset-All
$m = Send-Msg direct 'order' @{} 'ORDER_CREATED' @{ k = 'cleanup' } $null $true
Wait-Until { (Get-Effect $m.messageId).processed } 20 | Out-Null
Start-Sleep 3
$c = Invoke-Json Post "$Consumer/api/v1/control/idempotency/cleanup?olderThanSeconds=1" $null $ControlHeaders
$e = Get-Effect $m.messageId
Assert-That 'TC-IDEM-06 dọn processed_message quá hạn: dòng bị xóa, hiệu ứng nghiệp vụ giữ nguyên' ($c.deleted -ge 1 -and -not $e.processed -and $e.effectCount -eq 1) "deleted=$($c.deleted) processed=$($e.processed) effect=$($e.effectCount)"


# --- 06: replay message từ fanout chỉ vào ĐÚNG queue đã lỗi (không fan-out lại sang queue khác)
Reset-All
Send-Msg fanout '' @{ 'x-test-scenario' = 'POISON' } 'POISON_FANOUT' @{ k = 'fan' } $null $true | Out-Null
Wait-Until { @(Peek $Dlq 10).Count -ge 2 } 25 | Out-Null
Clear-Received
$r = Invoke-Json Post "$Consumer/api/v1/control/dlq/replay?stripScenario=true" $null $ControlHeaders
Wait-Until { (Get-Received).total -ge 2 } 15 | Out-Null
Start-Sleep 3
$rec = (Get-Received).items; $byQ = @{}; foreach ($i in $rec) { $byQ[$i.queue] = 1 + [int]$byQ[$i.queue] }
$summary = ($byQ.GetEnumerator() | Sort-Object Name | ForEach-Object { "$($_.Name)=$($_.Value)" }) -join ', '
Assert-That 'TC-DLQ-07 replay message từ fanout: mỗi message về đúng 1 queue đã lỗi, tổng 2 lần giao (không nhân bản)' ($r.replayed -eq 2 -and (Get-Received).total -eq 2 -and $byQ['lab.audit.queue'] -eq 1 -and $byQ['lab.notification.queue'] -eq 1) "replayed=$($r.replayed) nhận: [$summary]"

# --- 07: đích giả mạo (x-death trỏ tới queue/exchange không thuộc whitelist) KHÔNG được replay
Reset-All
$forged = @{ 'x-death' = @(@{ queue = 'lab.dlx.exchange'; exchange = 'lab.dlx.exchange'; reason = 'rejected'; count = 1; 'routing-keys' = @('lab.dlq') }) }
Raw-Publish $Dlq '{"messageId":"x","type":"FORGED"}' $forged | Out-Null
$r = Invoke-Json Post "$Consumer/api/v1/control/dlq/replay" $null $ControlHeaders
Assert-That 'TC-DLQ-08 x-death giả mạo trỏ tới đích ngoài whitelist: không replay, message giữ lại trong DLQ' ($r.replayed -eq 0 -and $r.skippedNoOrigin -eq 1 -and @(Peek $Dlq 10).Count -eq 1) "replayed=$($r.replayed) skipped=$($r.skippedNoOrigin)"

Reset-All
Show-Summary
