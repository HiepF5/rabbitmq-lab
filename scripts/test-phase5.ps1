# Phase 5 — Publisher Confirm, Mandatory/Return, Persistent, Batch.
. "$PSScriptRoot\lab-lib.ps1"

function Post-Raw([string]$Path, $Body) {
    # trả (statusCode, body) kể cả khi HTTP != 2xx
    try { $r = Invoke-WebRequest -Method Post -Uri "$Producer$Path" -ContentType 'application/json' -Body ($Body | ConvertTo-Json -Depth 6 -Compress) -UseBasicParsing
          return @{ code = [int]$r.StatusCode; body = ($r.Content | ConvertFrom-Json) } }
    catch { $resp = $_.Exception.Response
            if (-not $resp) { throw }
            $sr = New-Object IO.StreamReader($resp.GetResponseStream()); $txt = $sr.ReadToEnd()
            return @{ code = [int]$resp.StatusCode; body = ($txt | ConvertFrom-Json) } }
}
$req = @{ routingKey = 'order'; type = 'ORDER_CREATED'; payload = @{ orderId = 'SYN-C1' } }

Invoke-Json Delete "$Producer/api/v1/control/publish-status" $null $ControlHeaders | Out-Null
Invoke-Json Post "$Consumer/api/v1/control/listeners/order-listener/start" $null $ControlHeaders | Out-Null
Clear-Queue 'lab.order.queue'; Clear-Received

# 01: confirm đồng bộ
$r = Post-Raw '/api/v1/publish/direct?waitConfirm=true' $req
Assert-That 'TC-CONFIRM-01 waitConfirm -> 200 CONFIRMED' ($r.code -eq 200 -and $r.body.status -eq 'CONFIRMED') "http=$($r.code) status=$($r.body.status)"

# 02: unroutable -> mandatory + return
$r = Post-Raw '/api/v1/publish/direct?waitConfirm=true' @{ routingKey = 'khong-co-binding'; type = 'X'; payload = @{ a = 1 } }
$st = Invoke-Json Get "$Producer/api/v1/publish/status/$($r.body.messageId)"
Assert-That 'TC-CONFIRM-02 unroutable -> 422 UNROUTABLE (basic.return 312 NO_ROUTE)' ($r.code -eq 422 -and $r.body.status -eq 'UNROUTABLE' -and "$($r.body.detail)" -match '312') "http=$($r.code) detail=$($r.body.detail) tracker=$($st.state)"

# 03: async -> 202 PENDING, sau đó CONFIRMED
$r = Post-Raw '/api/v1/publish/direct' $req
$ok = Wait-Until { (Invoke-Json Get "$Producer/api/v1/publish/status/$($r.body.messageId)").state -eq 'CONFIRMED' } 10
Assert-That 'TC-CONFIRM-03 async: 202 PENDING -> CONFIRMED' ($r.code -eq 202 -and $r.body.status -eq 'PENDING' -and $ok) "http=$($r.code) status=$($r.body.status) confirmed=$ok"

# 04: batch 500 -> 500 CONFIRMED, consumer nhận đủ
Clear-Received
$b = Invoke-Json Post "$Producer/api/v1/publish/batch" @{ exchange = 'DIRECT'; count = 500; routingKey = 'order'; type = 'BATCH' }
Wait-Until { (Get-Received 'lab.order.queue').total -ge 500 } 30 | Out-Null
$got = (Get-Received 'lab.order.queue').total
Assert-That 'TC-BATCH-01 batch 500: 500 CONFIRMED, consumer nhận đủ' ($b.states.CONFIRMED -eq 500 -and $got -eq 500) "confirmed=$($b.states.CONFIRMED) received=$got rate=$($b.msgPerSecond) msg/s"

# 05: batch tới routing key không khớp -> toàn bộ UNROUTABLE
$b = Invoke-Json Post "$Producer/api/v1/publish/batch" @{ exchange = 'DIRECT'; count = 50; routingKey = 'khong-co'; type = 'BATCH' }
Assert-That 'TC-BATCH-02 batch unroutable: 50 UNROUTABLE' ($b.states.UNROUTABLE -eq 50) "states.UNROUTABLE=$($b.states.UNROUTABLE)"

# 06: persistent vs transient qua restart broker (queue durable).
# DÙNG QUEUE TẠM RIÊNG, không dùng lab.order.queue: quan sát được rằng sau khi broker restart làm mất 1 message transient trong
# queue durable, queue đó mất theo dõi cờ `redelivered` vĩnh viễn (xem docs/KNOWN_LIMITATIONS.md). Queue tạm tránh làm hỏng order queue.
$T = 'lab.persist-test.queue'
Invoke-Mgmt Put "queues/$Vhost/$T" @{ durable = $true; arguments = @{} } | Out-Null
Invoke-Mgmt Post "bindings/$Vhost/e/lab.direct.exchange/q/$T" @{ routing_key = 'persist-test' } | Out-Null
$p1 = Post-Raw '/api/v1/publish/direct?waitConfirm=true' @{ routingKey = 'persist-test'; type = 'PERSISTENT_MSG'; payload = @{ k = 'P' }; persistent = $true }
$p2 = Post-Raw '/api/v1/publish/direct?waitConfirm=true' @{ routingKey = 'persist-test'; type = 'TRANSIENT_MSG'; payload = @{ k = 'T' }; persistent = $false }
Wait-Until { (Get-QueueInfo $T).messages -eq 2 } 15 | Out-Null
Invoke-Docker compose restart rabbitmq
$up = Wait-Until { try { $qi = Get-QueueInfo $T; $qi.state -eq "running" -and $null -ne $qi.messages } catch { $false } } 120   # thống kê management có thể trễ sau restart
$count = if ($up) { (Get-QueueInfo $T).messages } else { -1 }
$got = @(Invoke-Mgmt Post "queues/$Vhost/$T/get" @{ count = 5; ackmode = 'ack_requeue_false'; encoding = 'auto' } | ForEach-Object { $_ } | ForEach-Object { $_ })
$types = ($got | ForEach-Object { ($_.payload | ConvertFrom-Json).type }) -join ','
Invoke-Mgmt Delete "queues/$Vhost/$T" | Out-Null
Wait-Stack 150
Assert-That 'TC-PERSIST-01 sau restart broker: chỉ còn message persistent' ($count -eq 1 -and $types -eq 'PERSISTENT_MSG') "queue=$count (trước restart=2) nhận=$types"

Show-Summary
