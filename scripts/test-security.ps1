# Kiểm thử các biện pháp bảo vệ của lab (Zero Trust mức lab). Chạy trên stack single-node, profile lab.
. "$PSScriptRoot\lab-lib.ps1"

function Status([string]$Method, [string]$Url, $Headers = @{}, $Body = $null) {
    try { $p = @{ Method = $Method; Uri = $Url; Headers = $Headers; UseBasicParsing = $true }
          if ($Body) { $p.Body = $Body; $p.ContentType = 'application/json' }
          [int](Invoke-WebRequest @p).StatusCode }
    catch { if ($_.Exception.Response) { [int]$_.Exception.Response.StatusCode } else { -1 } }
}
$ctl = "$Consumer/api/v1/control"

Assert-That 'TC-SEC-01 control API không token -> 401' ((Status Get "$ctl/listeners") -eq 401 -and (Status Delete "$ctl/received") -eq 401 -and (Status Delete "$ctl/idempotency") -eq 401) ''
Assert-That 'TC-SEC-02 control API sai token -> 401' ((Status Get "$ctl/listeners" @{ 'X-Lab-Token' = 'sai' }) -eq 401) ''
Assert-That 'TC-SEC-03 control API đúng token -> 200' ((Status Get "$ctl/listeners" $ControlHeaders) -eq 200) ''

# Payload > 64KB bị từ chối
$big = @{ routingKey = 'order'; type = 'BIG'; payload = @{ blob = ('x' * 70000) } } | ConvertTo-Json -Compress
Assert-That 'TC-SEC-04 payload > 64KB -> 413' ((Status Post "$Producer/api/v1/publish/direct" @{} $big) -eq 413) ''

# Không giả mạo được x-retry-count qua producer
Control-Listener 'order-listener' 'start'; Clear-Received; Reset-Idempotency; Clear-Queue 'lab.order.queue'
$m = Send-Msg direct 'order' @{ 'x-retry-count' = '3'; 'x-test-scenario' = 'FAIL'; 'x-fail-times' = '1' } 'ORDER_CREATED' @{ k = 'forge' } $null $true
Wait-Until { (Get-Received 'lab.order.queue').total -ge 2 } 20 | Out-Null
$it = @((Get-Received 'lab.order.queue').items) | Sort-Object receivedAt
Assert-That 'TC-SEC-05 x-retry-count giả mạo bị loại: vẫn retry bình thường (RETRY_SCHEDULED_1 rồi ACK), không vào DLQ' ($it.Count -ge 2 -and $it[0].ackAction -eq 'RETRY_SCHEDULED_1' -and $it[-1].ackAction -eq 'ACK') "($(($it | ForEach-Object { $_.ackAction }) -join ' > '))"

# Cổng chỉ bind localhost
$bind = (docker compose -f "$Root\docker-compose.yml" ps --format '{{.Ports}}' 2>$null) -join ' '
Assert-That 'TC-SEC-06 cổng publish ra host chỉ bind 127.0.0.1' ($bind -match '127\.0\.0\.1:8081' -and $bind -notmatch '0\.0\.0\.0:(8081|8082|5672|15672|5432)') $bind.Substring(0, [Math]::Min(120, $bind.Length))

# Producer: xóa trạng thái publish cần token
Assert-That "TC-SEC-07 producer DELETE publish-status: không token 401, đúng token 204" ((Status Delete "$Producer/api/v1/control/publish-status") -eq 401 -and (Status Delete "$Producer/api/v1/control/publish-status" $ControlHeaders) -eq 204) ""

# __TypeId__ độc hại không được dùng để chọn lớp deserialize (TypePrecedence.INFERRED)
Control-Listener "order-listener" "start"; Clear-Received; Reset-Idempotency
$id = [guid]::NewGuid().ToString()
$env = (@{ messageId = $id; correlationId = $id; type = "TYPEID"; occurredAt = (Get-Date).ToUniversalTime().ToString("o"); payload = @{ k = "v" } } | ConvertTo-Json -Compress)
Invoke-Mgmt Post "exchanges/$Vhost/amq.default/publish" @{ properties = @{ delivery_mode = 2; message_id = $id; content_type = "application/json"; headers = @{ "__TypeId__" = "java.lang.ProcessBuilder" } }; routing_key = "lab.order.queue"; payload = $env; payload_encoding = "string" } | Out-Null
$ok = Wait-Until { (Get-Effect $id).effectCount -eq 1 } 20
Assert-That "TC-SEC-08 header __TypeId__ độc hại bị bỏ qua: message vẫn được xử lý bình thường (không deserialize theo lớp do client chỉ định)" $ok ""

# Giới hạn batch đồng thời (mặc định 2): batch thứ 3+ cùng lúc ⇒ 429
$jobs = 1..5 | ForEach-Object { Start-Job -ArgumentList $Producer -ScriptBlock { param($p)
    try { (Invoke-WebRequest -Method Post -Uri "$p/api/v1/publish/batch" -ContentType 'application/json' -UseBasicParsing -TimeoutSec 120 `
          -Body '{"exchange":"DIRECT","count":10000,"routingKey":"khong-co-queue","type":"B"}').StatusCode }
    catch { if ($_.Exception.Response) { [int]$_.Exception.Response.StatusCode } else { -1 } } } }
$res = @($jobs | Wait-Job -Timeout 150 | Receive-Job); $jobs | Remove-Job -Force
Assert-That 'TC-SEC-09 giới hạn batch đồng thời: 5 batch cùng lúc ⇒ có request bị 429, các request còn lại 200' (@($res | Where-Object { $_ -eq 429 }).Count -ge 1 -and @($res | Where-Object { $_ -eq 200 }).Count -ge 1) "mã=$($res -join ',')"

# Header scenario bị bỏ qua nếu không ở profile lab: kiểm bằng unit test (ScenarioDirectiveTest, MessagePublisherHeaderTest)

# Lỗi do CLIENT phải là 4xx, không được là 500: sai Content-Type, JSON hỏng, route/phương thức không tồn tại
function Raw([string]$Method, [string]$Url, [string]$CType, [string]$Body) {
    try { $p = @{ Method = $Method; Uri = $Url; UseBasicParsing = $true }; if ($CType) { $p.ContentType = $CType }; if ($Body) { $p.Body = $Body }; [int](Invoke-WebRequest @p).StatusCode }
    catch { if ($_.Exception.Response) { [int]$_.Exception.Response.StatusCode } else { -1 } }
}
$pubUrl = "$Producer/api/v1/publish/direct"
$badType = Raw Post $pubUrl 'application/x-www-form-urlencoded' 'a=b'
$badJson = Raw Post $pubUrl 'application/json' '{khong-phai-json'
$noRoute = Raw Get "$Producer/api/v1/khong-ton-tai" '' ''
$badMethod = Raw Delete $pubUrl '' ''
Assert-That 'TC-SEC-10 lỗi do client là 4xx (không phải 500): sai Content-Type 415, JSON hỏng 400, route lạ 404, sai phương thức 405' ($badType -eq 415 -and $badJson -eq 400 -and $noRoute -eq 404 -and $badMethod -eq 405) "Content-Type=$badType JSON hỏng=$badJson route lạ=$noRoute phương thức=$badMethod"
Show-Summary
