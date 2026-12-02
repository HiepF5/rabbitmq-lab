# Phase 6 — Retry, Exponential Backoff (1s/4s/16s), DLX/DLQ, poison message.
. "$PSScriptRoot\lab-lib.ps1"

$Order = 'lab.order.queue'; $Dlq = 'lab.dlq.queue'
function Reset-All {
    Clear-Received
    foreach ($q in $Order, $Dlq, 'lab.retry.queue.1', 'lab.retry.queue.2', 'lab.retry.queue.3') { Clear-Queue $q }
}
function Items { @((Get-Received $Order).items) | Sort-Object receivedAt }
function Gaps($items) { for ($i = 1; $i -lt $items.Count; $i++) { [math]::Round(([datetime]$items[$i].receivedAt - [datetime]$items[$i-1].receivedAt).TotalSeconds, 1) } }
function Peek-Dlq { $r = Invoke-Mgmt Post "queues/$Vhost/$Dlq/get" @{ count = 5; ackmode = 'ack_requeue_true'; encoding = 'auto' }; foreach ($x in $r) { foreach ($y in $x) { $y } } }

Invoke-Json Post "$Consumer/api/v1/control/listeners/order-listener/start" $null $ControlHeaders | Out-Null

# --- Retry rồi thành công: lỗi 2 lần
Reset-All
$m = Send-Msg direct 'order' @{ 'x-test-scenario' = 'FAIL'; 'x-fail-times' = '2' }
Wait-Until { (Get-Received $Order).total -ge 3 } 25 | Out-Null
$it = @(Items); $g = @(Gaps $it)
$acts = ($it | ForEach-Object { $_.ackAction }) -join ' > '
$ok = $it.Count -eq 3 -and $it[0].ackAction -eq 'RETRY_SCHEDULED_1' -and $it[1].ackAction -eq 'RETRY_SCHEDULED_2' -and $it[2].ackAction -eq 'ACK' -and $it[2].headers.'x-retry-count' -eq 2
$okGap = $g.Count -eq 2 -and $g[0] -ge 0.8 -and $g[0] -le 3 -and $g[1] -ge 3.5 -and $g[1] -le 7
Assert-That 'TC-RETRY-01 lỗi 2 lần -> retry 1s,4s -> thành công' ($ok -and $okGap) "$acts | gaps(s)=$($g -join ',') (kỳ vọng ~1, ~4)"
Assert-That 'TC-RETRY-01b DLQ rỗng' ((Get-QueueInfo $Dlq).messages -eq 0) ''
Assert-That 'TC-RETRY-01c cùng messageId qua mọi lần retry' (@($it | Select-Object -ExpandProperty messageId -Unique).Count -eq 1 -and $it[0].messageId -eq $m.messageId) ''

# --- Hết retry -> DLQ
Reset-All
$m = Send-Msg direct 'order' @{ 'x-test-scenario' = 'FAIL'; 'x-fail-times' = '99' }
Wait-Until { (Get-Received $Order).total -ge 4 } 40 | Out-Null
$it = @(Items); $g = @(Gaps $it)
$acts = ($it | ForEach-Object { $_.ackAction }) -join ' > '
$okFlow = $it.Count -eq 4 -and $it[3].ackAction -eq 'DLQ_EXHAUSTED'
$okGap = $g.Count -eq 3 -and $g[0] -ge 0.8 -and $g[0] -le 3 -and $g[1] -ge 3.5 -and $g[1] -le 7 -and $g[2] -ge 15 -and $g[2] -le 20
Assert-That 'TC-RETRY-02 hết 3 lần retry (1s,4s,16s) -> DLQ_EXHAUSTED' ($okFlow -and $okGap) "$acts | gaps(s)=$($g -join ',') (kỳ vọng ~1, ~4, ~16)"
$dlqOk = Wait-Until { (Get-QueueInfo $Dlq).messages -eq 1 } 20
$d = @(Peek-Dlq)
$death = $d[0].properties.headers.'x-death'
Assert-That 'TC-DLQ-01 DLQ có 1 message, x-death reason=rejected, x-retry-count=3' ($dlqOk -and $d.Count -eq 1 -and $death[0].reason -eq 'rejected' -and $death[0].queue -eq $Order -and $d[0].properties.headers.'x-retry-count' -eq 3) "dlq=$((Get-QueueInfo $Dlq).messages) x-death.reason=$($death[0].reason) queue=$($death[0].queue) messageId khớp=$($d[0].properties.message_id -eq $m.messageId)"

# --- Poison: DLQ ngay, không retry
Reset-All
$m = Send-Msg direct 'order' @{ 'x-test-scenario' = 'POISON' }
Wait-Until { (Get-QueueInfo $Dlq).messages -eq 1 } 20 | Out-Null
Start-Sleep 3
$it = @(Items)
Assert-That 'TC-DLQ-02 poison: 1 lần giao, DLQ_POISON, không retry' ($it.Count -eq 1 -and $it[0].ackAction -eq 'DLQ_POISON' -and (Get-QueueInfo $Dlq).messages -eq 1) "deliveries=$($it.Count) dlq=$((Get-QueueInfo $Dlq).messages)"

Reset-All
Show-Summary
