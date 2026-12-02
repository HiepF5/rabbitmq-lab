# Chế độ không-lab (docker-compose.nolab.yml): control API biến mất, header điều khiển bị bỏ qua.
. "$PSScriptRoot\lab-lib.ps1"
function Code([string]$Method, [string]$Url, $Headers = @{}) { try { [int](Invoke-WebRequest -Method $Method -Uri $Url -Headers $Headers -UseBasicParsing).StatusCode } catch { if ($_.Exception.Response) { [int]$_.Exception.Response.StatusCode } else { -1 } } }

$ctl = @{ 'X-Lab-Token' = $Env.LAB_CONTROL_TOKEN }
$codes = @(
    (Code Get "$Consumer/api/v1/control/listeners" $ctl),
    (Code Delete "$Consumer/api/v1/control/received" $ctl),
    (Code Post "$Consumer/api/v1/control/dlq/replay" $ctl),
    (Code Delete "$Producer/api/v1/control/publish-status" $ctl))
Assert-That 'TC-NOLAB-01 /api/v1/control/** không tồn tại ở profile không-lab (ngay cả khi có token đúng)' (@($codes | Where-Object { $_ -in 401, 404 }).Count -eq 4 -and @($codes | Where-Object { $_ -eq 200 -or $_ -eq 204 }).Count -eq 0) "mã trả về=$($codes -join ',')"

# Header scenario bị bỏ qua: POISON/CRASH không có tác dụng → message xử lý bình thường
$m = Send-Msg direct 'order' @{ 'x-test-scenario' = 'POISON'; 'x-process-ms' = '15000' } 'ORDER_CREATED' @{ k = 'nolab' } $null $true
$ok = Wait-Until { try { (Get-Effect $m.messageId).effectCount -eq 1 } catch { $false } } 15
$it = @((Get-Received 'lab.order.queue').items | Where-Object { $_.messageId -eq $m.messageId })
Assert-That 'TC-NOLAB-02 header x-test-scenario bị bỏ qua: POISON không vào DLQ, xử lý ACK bình thường, không bị trễ' ($ok -and $it.Count -eq 1 -and $it[0].ackAction -eq 'ACK') "effect ok=$ok deliveries=$($it.Count) action=$($it[0].ackAction)"

# Header điều khiển bị producer loại bỏ (không tới được consumer)
$hdr = $it[0].headers
Assert-That 'TC-NOLAB-03 producer loại header điều khiển: không còn trong message tới consumer' (-not ($hdr.PSObject.Properties.Name -contains 'x-test-scenario') -and -not ($hdr.PSObject.Properties.Name -contains 'x-process-ms')) "headers=$($hdr.PSObject.Properties.Name -join ',')"
Show-Summary
