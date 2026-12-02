# Phase 9 — TTL, Priority, Max Length, Durable/Transient/Auto-delete/Exclusive, Classic vs Quorum.
. "$PSScriptRoot\lab-lib.ps1"

$Dlq = 'lab.dlq.queue'
function Peek([string]$q, [int]$n = 10, [string]$mode = 'ack_requeue_true') { $r = Invoke-Mgmt Post "queues/$Vhost/$q/get" @{ count = $n; ackmode = $mode; encoding = 'auto' }; foreach ($x in $r) { foreach ($y in $x) { $y } } }
function Q404([string]$q) { try { Get-QueueInfo $q | Out-Null; $false } catch { $_.Exception.Response.StatusCode.value__ -eq 404 } }
function Get-Ready([string]$q) { (Get-QueueInfo $q).messages_ready }
function Reset-Queues { Control-Listener 'order-listener' 'start'; Clear-Received
    foreach ($q in $Dlq, 'lab.ttl.queue', 'lab.priority.queue', 'lab.maxlength.queue', 'lab.maxlength.reject.queue', 'lab.transient.queue', 'lab.payment.queue') { Clear-Queue $q } }
function Count-Dlq([int]$n) { Wait-Until { @(Peek $Dlq 20).Count -ge $n } 25 }
Reset-Queues

# --- TTL: queue-level 5s -> DLQ (expired)
$m = Send-Msg direct 'ttl' @{} 'TTL_TEST' @{ k = 'queue-ttl' } $null $true
$ok = Count-Dlq 1
$d = @(Peek $Dlq 5)
$death = $d[0].properties.headers.'x-death'
Assert-That 'TC-TTL-01 Message TTL của queue (5s): hết hạn -> DLQ, reason=expired' ($ok -and $death[0].reason -eq 'expired' -and $death[0].queue -eq 'lab.ttl.queue') "dlq=$((Get-QueueInfo $Dlq).messages) reason=$($death[0].reason) queue=$($death[0].queue)"

# --- TTL per-message 2s (ngắn hơn queue TTL 5s) -> hiệu lực là min()
Reset-Queues
$body = @{ routingKey = 'ttl'; type = 'TTL_TEST'; payload = @{ k = 'msg-ttl' }; expirationMs = 2000 }
Invoke-Json Post "$Producer/api/v1/publish/direct?waitConfirm=true" $body | Out-Null
$ok = Count-Dlq 1
$d = @(Peek $Dlq 5); $death = $d[0].properties.headers.'x-death'
$elapsed = [long]$death[0].time - [long]$d[0].properties.timestamp
Assert-That 'TC-TTL-02 per-message TTL 2s < queue TTL 5s: hết hạn sau ~2s' ($ok -and $death[0].'original-expiration' -eq '2000' -and $elapsed -ge 1 -and $elapsed -le 3) "original-expiration=$($death[0].'original-expiration') hết hạn sau $elapsed s"

# --- Queue TTL (x-expires): queue biến mất khi không dùng
Invoke-Mgmt Put "queues/$Vhost/lab.queue-ttl.queue" @{ durable = $true; arguments = @{ 'x-expires' = 20000 } } | Out-Null
$exists = -not (Q404 'lab.queue-ttl.queue')
$gone = Wait-Until { Q404 'lab.queue-ttl.queue' } 60
Assert-That 'TC-TTL-03 Queue TTL (x-expires=20s): queue tự bị xóa' ($exists -and $gone) "tồn tại lúc đầu=$exists bị xóa=$gone"

# --- Priority
Reset-Queues
foreach ($p in 1, 9, 5, 0) { Invoke-Json Post "$Producer/api/v1/publish/direct?waitConfirm=true" @{ routingKey = 'priority'; type = 'PRIO'; payload = @{ p = $p }; priority = $p } | Out-Null }
$got = Peek 'lab.priority.queue' 4 'ack_requeue_false'
$order = ($got | ForEach-Object { ($_.payload | ConvertFrom-Json).payload.p }) -join ','
Assert-That 'TC-PRIO-01 Priority: nhận theo thứ tự 9,5,1,0 dù gửi 1,9,5,0' ($order -eq '9,5,1,0') "thứ tự nhận=$order"

# --- Max length drop-head
Reset-Queues
$b = Invoke-Json Post "$Producer/api/v1/publish/batch" @{ exchange = 'DIRECT'; count = 8; routingKey = 'maxlen'; type = 'MAXLEN' }
Wait-Until { @(Peek $Dlq 20).Count -eq 3 -and (Get-QueueInfo "lab.maxlength.queue").messages -eq 5 } 25 | Out-Null
$kept = (Peek 'lab.maxlength.queue' 10 | ForEach-Object { ($_.payload | ConvertFrom-Json).payload.seq } | Sort-Object { [int]$_ }) -join ','
$d = @(Peek $Dlq 10)
Assert-That 'TC-MAXLEN-01 drop-head (max 5, gửi 8): giữ seq 4..8, 3 message cũ nhất -> DLQ reason=maxlen' ($b.states.CONFIRMED -eq 8 -and $kept -eq '4,5,6,7,8' -and $d.Count -eq 3 -and $d[0].properties.headers.'x-death'[0].reason -eq 'maxlen') "giữ=$kept dlq=$($d.Count) reason=$($d[0].properties.headers.'x-death'[0].reason)"

# --- Max length reject-publish
Reset-Queues
$b = Invoke-Json Post "$Producer/api/v1/publish/batch" @{ exchange = 'DIRECT'; count = 8; routingKey = 'maxlen.reject'; type = 'MAXLEN' }
$kept = (Peek 'lab.maxlength.reject.queue' 10 | ForEach-Object { ($_.payload | ConvertFrom-Json).payload.seq } | Sort-Object { [int]$_ }) -join ','
Assert-That 'TC-MAXLEN-02 reject-publish (max 5, gửi 8): 5 CONFIRMED, 3 NACKED, queue giữ đúng 5 message' ($b.states.CONFIRMED -eq 5 -and $b.states.NACKED -eq 3 -and @($kept -split ',').Count -eq 5) "confirmed=$($b.states.CONFIRMED) nacked=$($b.states.NACKED) giữ=$kept"

# --- Durable vs non-durable qua restart broker
Reset-Queues
Invoke-Json Post "$Producer/api/v1/publish/direct?waitConfirm=true" @{ routingKey = 'transient'; type = 'DUR'; payload = @{ q = 'transient' } } | Out-Null
Invoke-Json Post "$Producer/api/v1/publish/direct?waitConfirm=true" @{ routingKey = 'maxlen'; type = 'DUR'; payload = @{ q = 'durable' } } | Out-Null
Wait-Until { (Get-QueueInfo 'lab.transient.queue').messages -eq 1 -and (Get-QueueInfo 'lab.maxlength.queue').messages -eq 1 } 20 | Out-Null
$tInfo = Get-QueueInfo 'lab.transient.queue'; $dInfo = Get-QueueInfo 'lab.maxlength.queue'
Invoke-Docker compose restart rabbitmq
Wait-Until { try { (Get-QueueInfo 'lab.order.queue').consumers -ge 1 } catch { $false } } 120 | Out-Null
Start-Sleep 6
$t = Get-QueueInfo 'lab.transient.queue'; $dd = Get-QueueInfo 'lab.maxlength.queue'
Assert-That 'TC-DUR-01 restart broker: queue durable giữ message persistent, queue non-durable mất' ($tInfo.durable -eq $false -and $dInfo.durable -eq $true -and $dd.messages -eq 1 -and $t.messages -eq 0) "transient durable=$($tInfo.durable) trước=1 sau=$($t.messages) | durable sau=$($dd.messages)"

# --- Auto-delete
Reset-Queues
Control-Listener 'autodelete-listener' 'start'
$present = Wait-Until { try { (Get-QueueInfo 'lab.auto-delete.queue').consumers -eq 1 } catch { $false } } 20
$info = Get-QueueInfo 'lab.auto-delete.queue'
Control-Listener 'autodelete-listener' 'stop'
$gone = Wait-Until { Q404 'lab.auto-delete.queue' } 20
Assert-That 'TC-AUTODEL-01 auto-delete: queue bị xóa khi consumer cuối hủy đăng ký' ($present -and $info.auto_delete -and $gone) "có consumer=$present auto_delete=$($info.auto_delete) bị xóa=$gone"

# --- Exclusive
$ex = Get-QueueInfo 'lab.exclusive.queue'
$r = $null; try { Invoke-Json Post "$Producer/api/v1/publish/direct?waitConfirm=true" @{ routingKey = 'exclusive'; type = 'EX'; payload = @{ a = 1 } } | Out-Null; $routable = $true } catch { $routable = $false }
Invoke-Docker compose stop consumer-service
$gone = Wait-Until { Q404 'lab.exclusive.queue' } 40
Invoke-Docker compose start consumer-service
$back = Wait-Until { try { (Get-QueueInfo 'lab.exclusive.queue').exclusive } catch { $false } } 120
Assert-That 'TC-EXCL-01 exclusive: tồn tại cùng connection của consumer, mất khi consumer tắt, tái tạo khi bật lại' ($ex.exclusive -and $routable -and $gone -and $back) "exclusive=$($ex.exclusive) publish ok=$routable bị xóa khi tắt=$gone tái tạo=$back"

# --- Quorum: poison bị chặn bởi delivery-limit
Wait-Until { try { (Invoke-RestMethod "$Consumer/actuator/health/liveness").status -eq 'UP' } catch { $false } } 120 | Out-Null
Reset-Queues
$qi = Get-QueueInfo 'lab.payment.queue'
$m = Send-Msg direct 'payment' @{ 'x-test-scenario' = 'POISON' } 'PAYMENT_POISON' @{ k = 'q' } $null $true
$ok = Count-Dlq 1
$n = (Get-Received 'lab.payment.queue').total
$d = @(Peek $Dlq 5)
$reason = $d[0].properties.headers.'x-death'[0].reason
Assert-That 'TC-QUORUM-01 payment là quorum queue; poison bị giao 1 + 5 lần redelivery (delivery-limit=5) rồi dead-letter (delivery_limit)' ($qi.type -eq 'quorum' -and $ok -and $n -eq 6 -and $reason -eq 'delivery_limit') "type=$($qi.type) số lần giao=$n reason=$reason"

Reset-Queues
Show-Summary
