# TC-RECOV-08 — Network partition: cô lập consumer khỏi mạng Docker, chờ heartbeat timeout, nối lại. Mất ~3-4 phút.
. "$PSScriptRoot\lab-lib.ps1"

$Order = 'lab.order.queue'
$net = 'rabbitmq-lab-net'; $ctr = 'rabbitmq-lab-consumer-service-1'
Control-Listener 'order-listener' 'start'
Clear-Received; Reset-Idempotency; Clear-Queue $Order
Wait-Until { (Get-QueueInfo $Order).consumers -ge 1 } 30 | Out-Null

Invoke-Docker network disconnect $net $ctr
$t0 = Get-Date
# broker phát hiện consumer chết khi mất heartbeat (requested-heartbeat=30s ⇒ ~60s)
$dropped = Wait-Until { (Get-QueueInfo $Order).consumers -eq 0 } 150
$detectSec = [math]::Round(((Get-Date) - $t0).TotalSeconds)
$ids = 1..3 | ForEach-Object { (Send-Msg direct 'order' @{} 'ORDER_CREATED' @{ n = $_ } $null $true).messageId }
Invoke-Docker network connect $net $ctr
$back = Wait-Until { try { (Get-QueueInfo $Order).consumers -ge 1 } catch { $false } } 180
$done = Wait-Until { try { (Invoke-Json Get "$Consumer/api/v1/idempotency/stats").orderEffects -eq 3 } catch { $false } } 120
Assert-That 'TC-RECOV-08 network partition: broker phát hiện consumer chết (heartbeat), consumer tự nối lại, xử lý đủ 3 message dồn' ($dropped -and $back -and $done) "broker thấy consumers=0 sau ${detectSec}s=$dropped reconnect=$back xử lý đủ=$done"
Show-Summary
