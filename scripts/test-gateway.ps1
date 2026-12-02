# Kong gateway (docker-compose.kong.yml): xác thực ở gateway, service chỉ tin gateway. Cần LAB_API_KEY và GATEWAY_CLIENT_KEY trong .env.
. "$PSScriptRoot\lab-lib.ps1"
foreach ($v in 'LAB_API_KEY', 'GATEWAY_CLIENT_KEY') { if (-not $Env[$v]) { Write-Host "Thiếu $v trong .env"; exit 2 } }
$GW = 'http://localhost:8000'
$good = @{ 'X-Gateway-Key' = $Env.GATEWAY_CLIENT_KEY }; $bad = @{ 'X-Gateway-Key' = 'sai' }
$internal = @{ 'X-Api-Key' = $Env.LAB_API_KEY }
function Code([string]$Method, [string]$Url, $Headers = @{}, $Body = $null) {
    try { $p = @{ Method = $Method; Uri = $Url; Headers = $Headers; UseBasicParsing = $true }
          if ($Body) { $p.Body = $Body; $p.ContentType = 'application/json' }
          [int](Invoke-WebRequest @p).StatusCode }
    catch { if ($_.Exception.Response) { [int]$_.Exception.Response.StatusCode } else { -1 } }
}
Wait-Until { (Code Get "$GW/api/v1/received") -in 401, 200 } 60 | Out-Null
$body = '{"routingKey":"order","type":"GW_TEST","payload":{"k":"v"}}'

Assert-That 'TC-GW-01 qua gateway: không key / sai key -> 401; đúng key -> 202' ((Code Post "$GW/api/v1/publish/direct" @{} $body) -eq 401 -and (Code Post "$GW/api/v1/publish/direct" $bad $body) -eq 401 -and (Code Post "$GW/api/v1/publish/direct" $good $body) -eq 202) ''
Assert-That 'TC-GW-02 GET received / idempotency qua gateway: không key 401; có key 200' ((Code Get "$GW/api/v1/received") -eq 401 -and (Code Get "$GW/api/v1/received" $good) -eq 200 -and (Code Get "$GW/api/v1/idempotency/stats" $good) -eq 200) ''
Assert-That 'TC-GW-03 /api/v1/control/** KHÔNG expose qua gateway (404 dù có key + token)' ((Code Get "$GW/api/v1/control/listeners" ($good + $ControlHeaders)) -eq 404 -and (Code Delete "$GW/api/v1/control/received" ($good + $ControlHeaders)) -eq 404) ''
Assert-That 'TC-GW-04 truy cập trực tiếp vào service (bỏ qua gateway) không có key nội bộ -> 401; key gateway không dùng được trực tiếp' ((Code Post "$Producer/api/v1/publish/direct" @{} $body) -eq 401 -and (Code Post "$Producer/api/v1/publish/direct" $good $body) -eq 401 -and (Code Get "$Consumer/api/v1/received" $internal) -eq 200) ''
# Client không giả mạo được key nội bộ: gửi X-Api-Key sai qua gateway vẫn được gateway ghi đè bằng key đúng (nếu qua key-auth)
Assert-That 'TC-GW-05 client gửi X-Api-Key giả qua gateway: bị gateway xóa và thay bằng key nội bộ (không ảnh hưởng kết quả), không có key gateway vẫn 401' ((Code Post "$GW/api/v1/publish/direct" ($good + @{ 'X-Api-Key' = 'gia-mao' }) $body) -eq 202 -and (Code Post "$GW/api/v1/publish/direct" @{ 'X-Api-Key' = $Env.LAB_API_KEY } $body) -eq 401) ''
# Nghiệp vụ end-to-end qua gateway
$r = Invoke-RestMethod -Method Post -Uri "$GW/api/v1/publish/direct?waitConfirm=true" -Headers $good -ContentType 'application/json' -Body $body
$ok = Wait-Until { (Invoke-RestMethod "$Consumer/api/v1/idempotency/messages/$($r.messageId)" -Headers $internal).effectCount -eq 1 } 20
Assert-That 'TC-GW-06 publish (confirm) qua gateway -> consumer xử lý đúng 1 lần' ($r.status -eq 'CONFIRMED' -and $ok) "status=$($r.status) effect ok=$ok"
Show-Summary
