# Phase 8 — Connection Recovery, consumer crash, producer mất kết nối, broker restart.
# Script này restart/stop container thật; mất vài phút.
. "$PSScriptRoot\lab-lib.ps1"

$Order = 'lab.order.queue'; $Dlq = 'lab.dlq.queue'
function Reset-All {
    Control-Listener 'order-listener' 'start'
    Clear-Received; Reset-Idempotency
    foreach ($q in $Order, $Dlq, 'lab.retry.queue.1', 'lab.retry.queue.2', 'lab.retry.queue.3') { Clear-Queue $q }
}
function Post-Raw([string]$Path, $Body) {
    try { $r = Invoke-WebRequest -Method Post -Uri "$Producer$Path" -ContentType 'application/json' -Body ($Body | ConvertTo-Json -Depth 6 -Compress) -UseBasicParsing -TimeoutSec 30
          return @{ code = [int]$r.StatusCode; body = ($r.Content | ConvertFrom-Json) } }
    catch { $resp = $_.Exception.Response; if (-not $resp) { throw }
            $txt = (New-Object IO.StreamReader($resp.GetResponseStream())).ReadToEnd()
            return @{ code = [int]$resp.StatusCode; body = ($txt | ConvertFrom-Json) } }
}
function Wait-Broker { Wait-Until { try { (Get-QueueInfo $Order).state -eq 'running' } catch { $false } } 120 | Out-Null }
function Wait-Consumer([int]$sec = 120) { Wait-Until { try { (Invoke-RestMethod "$Consumer/actuator/health/liveness").status -eq 'UP' } catch { $false } } $sec }
function Consumers-On([string]$q) { try { (Get-QueueInfo $q).consumers } catch { -1 } }
$req = @{ routingKey = 'order'; type = 'ORDER_CREATED'; payload = @{ orderId = 'SYN-R' } }

# --- 01: broker restart khi consumer rảnh -> consumer tự nối lại, topology còn, nhận message mới
Reset-All
Invoke-Docker compose restart rabbitmq
Wait-Broker
$back = Wait-Until { (Consumers-On $Order) -ge 1 } 120
$m = $null
$sent = Wait-Until { try { $script:m = Send-Msg direct 'order' @{} 'ORDER_CREATED' @{ k = 'after-restart' } $null $true; $true } catch { $false } } 60
Wait-Until { (Get-Received $Order).total -ge 1 } 30 | Out-Null
$e = if ($m) { Get-Effect $m.messageId } else { @{ effectCount = -1 } }
Assert-That 'TC-RECOV-01 broker restart: consumer tự reconnect, producer gửi lại được, message được xử lý' ($back -and $sent -and $e.effectCount -eq 1) "consumer reconnect=$back publish ok=$sent effect=$($e.effectCount)"

# --- 02: broker restart khi 10 message đang xử lý (SLOW) -> không mất, không trùng hiệu ứng
Reset-All
$ids = 1..10 | ForEach-Object { (Send-Msg direct 'order' @{ 'x-test-scenario' = 'SLOW'; 'x-process-ms' = '1500' } 'ORDER_CREATED' @{ n = $_ } $null $true).messageId }
Start-Sleep 2
Invoke-Docker compose restart rabbitmq
Wait-Broker
$done = Wait-Until { @($ids | Where-Object { try { (Get-Effect $_).effectCount -eq 1 } catch { $false } }).Count -eq 10 } 180
$bad = @($ids | Where-Object { try { (Get-Effect $_).effectCount -ne 1 } catch { $true } }).Count
Assert-That 'TC-RECOV-02 broker restart giữa chừng: 10/10 message xử lý đúng 1 lần' ($done -and $bad -eq 0) "done=$done sai=$bad"

# --- 03: consumer crash TRƯỚC khi xử lý (halt) -> docker restart -> redelivery -> xử lý
Reset-All
$m = Send-Msg direct 'order' @{ 'x-test-scenario' = 'CRASH' } 'ORDER_CREATED' @{ k = 'crash' } $null $true
$ok = Wait-Until { try { (Get-Effect $m.messageId).effectCount -eq 1 } catch { $false } } 180
Wait-Until { try { (Get-QueueInfo $Order).messages -eq 0 } catch { $false } } 30 | Out-Null
$it = @((Get-Received $Order).items)
Assert-That 'TC-RECOV-03 consumer crash (halt) trước xử lý: container tự dậy, message được giao lại và xử lý 1 lần' ($ok -and $it.Count -ge 1 -and $it[0].redelivered) "effect ok=$ok redelivered=$($it[0].redelivered) action=$($it[0].ackAction)"

# --- 04: consumer crash SAU commit, TRƯỚC ack -> redelivery -> duplicate bị bỏ qua
Wait-Consumer | Out-Null
Reset-All
$m = Send-Msg direct 'order' @{ 'x-test-scenario' = 'CRASH_AFTER_COMMIT' } 'ORDER_CREATED' @{ k = 'crash2' } $null $true
$ok = Wait-Until { try { (Get-Received $Order).total -ge 1 -and ((Get-Received $Order).items | Where-Object { $_.ackAction -eq 'ACK_DUPLICATE_SKIPPED' }) } catch { $false } } 180
$e = Get-Effect $m.messageId
$it = @((Get-Received $Order).items)
Assert-That 'TC-RECOV-04 crash sau COMMIT trước ACK: redelivery bị phát hiện trùng, effect = 1' ($ok -and $e.effectCount -eq 1) "action=$($it[0].ackAction) redelivered=$($it[0].redelivered) effect=$($e.effectCount)"

# --- 05: consumer dừng -> message dồn trong queue -> bật lại xử lý hết
Wait-Consumer | Out-Null
Reset-All
Invoke-Docker compose stop consumer-service
$ids = 1..20 | ForEach-Object { (Send-Msg direct 'order' @{} 'ORDER_CREATED' @{ n = $_ } $null $true).messageId }
$ready = Wait-Until { (Get-QueueInfo $Order).messages_ready -eq 20 } 20
Invoke-Docker compose start consumer-service
Wait-Consumer | Out-Null
$done = Wait-Until { try { (Get-QueueInfo $Order).messages -eq 0 -and (Invoke-Json Get "$Consumer/api/v1/idempotency/stats").orderEffects -eq 20 } catch { $false } } 120
Assert-That 'TC-RECOV-05 consumer tắt: 20 message dồn queue, bật lại xử lý đủ 20' ($ready -and $done) "dồn=$ready xử lý đủ=$done"

# --- 06: producer mất kết nối (broker down) -> 503, broker lên lại -> tự gửi được (không restart producer)
Reset-All
Invoke-Docker compose stop rabbitmq
$r = Post-Raw '/api/v1/publish/direct?waitConfirm=true' $req
Assert-That 'TC-RECOV-06a broker down: producer trả 503 BROKER_UNAVAILABLE (không treo)' ($r.code -eq 503 -and $r.body.code -eq 'BROKER_UNAVAILABLE') "http=$($r.code) code=$($r.body.code)"
$st = Invoke-Json Get "$Producer/api/v1/publish/status?state=NACKED&limit=5"
Invoke-Docker compose start rabbitmq
Wait-Broker
$ok = Wait-Until { try { (Post-Raw '/api/v1/publish/direct?waitConfirm=true' $req).code -eq 200 } catch { $false } } 90
Assert-That 'TC-RECOV-06b broker lên lại: producer tự khôi phục kết nối, gửi thành công' $ok ''

# --- 07: producer restart -> message đã CONFIRMED vẫn còn trong queue
Wait-Consumer | Out-Null
Reset-All
Control-Listener 'order-listener' 'stop'
$ids = 1..5 | ForEach-Object { (Send-Msg direct 'order' @{} 'ORDER_CREATED' @{ n = $_ } $null $true).messageId }
Wait-Until { (Get-QueueInfo $Order).messages_ready -eq 5 } 20 | Out-Null
Invoke-Docker compose restart producer-service
$ready = (Get-QueueInfo $Order).messages_ready
Control-Listener 'order-listener' 'start'
$done = Wait-Until { try { (Invoke-Json Get "$Consumer/api/v1/idempotency/stats").orderEffects -eq 5 } catch { $false } } 60
Assert-That 'TC-RECOV-07 producer restart: 5 message đã confirm không mất, consumer xử lý đủ' ($ready -eq 5 -and $done) "trong queue=$ready xử lý đủ=$done"

Reset-All
Show-Summary
