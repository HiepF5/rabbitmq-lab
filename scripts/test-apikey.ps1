# Xác thực X-Api-Key (opt-in) — cần stack chạy với docker-compose.apikey.yml và LAB_API_KEY trong .env.
. "$PSScriptRoot\lab-lib.ps1"
if (-not $Env.LAB_API_KEY) { Write-Host 'Thiếu LAB_API_KEY trong .env'; exit 2 }
$key = @{ 'X-Api-Key' = $Env.LAB_API_KEY }; $bad = @{ 'X-Api-Key' = 'sai-key' }
function Code([string]$Method, [string]$Url, $Headers = @{}, $Body = $null) {
    try { $p = @{ Method = $Method; Uri = $Url; Headers = $Headers; UseBasicParsing = $true }
          if ($Body) { $p.Body = $Body; $p.ContentType = 'application/json' }
          [int](Invoke-WebRequest @p).StatusCode }
    catch { if ($_.Exception.Response) { [int]$_.Exception.Response.StatusCode } else { -1 } }
}
$body = '{"routingKey":"order","type":"AUTH_TEST","payload":{"k":"v"}}'
$pub = "$Producer/api/v1/publish/direct"

Assert-That 'TC-AUTH-01 publish không có X-Api-Key -> 401' ((Code Post $pub @{} $body) -eq 401) ''
Assert-That 'TC-AUTH-02 publish sai X-Api-Key -> 401' ((Code Post $pub $bad $body) -eq 401) ''
Assert-That 'TC-AUTH-03 publish đúng X-Api-Key -> 202' ((Code Post $pub $key $body) -eq 202) ''
Assert-That 'TC-AUTH-04 GET received / idempotency / publish status không key -> 401; có key -> 200' (
    (Code Get "$Consumer/api/v1/received") -eq 401 -and (Code Get "$Consumer/api/v1/idempotency/stats") -eq 401 -and (Code Get "$Producer/api/v1/publish/status") -eq 401 -and
    (Code Get "$Consumer/api/v1/received" $key) -eq 200 -and (Code Get "$Consumer/api/v1/idempotency/stats" $key) -eq 200 -and (Code Get "$Producer/api/v1/publish/status" $key) -eq 200) ''
Assert-That 'TC-AUTH-05 control API chỉ cần X-Lab-Token (không cần API key); thiếu token vẫn 401' ((Code Get "$Consumer/api/v1/control/listeners" $ControlHeaders) -eq 200 -and (Code Get "$Consumer/api/v1/control/listeners" $key) -eq 401) ''
Assert-That 'TC-AUTH-06 actuator và Swagger không bị ảnh hưởng (không cần key)' ((Code Get "$Producer/actuator/health/liveness") -eq 200 -and (Code Get "$Consumer/actuator/health/liveness") -eq 200 -and (Code Get "$Producer/v3/api-docs") -eq 200) ''
Show-Summary
