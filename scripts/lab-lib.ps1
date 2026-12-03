# Thư viện dùng chung cho các script kiểm thử. Dot-source: . "$PSScriptRoot\lab-lib.ps1"
# Đọc credential từ .env (không hardcode). Chỉ dùng dữ liệu synthetic.
$ErrorActionPreference = 'Stop'
$script:Root = Split-Path $PSScriptRoot -Parent
$script:Env = @{}
Get-Content (Join-Path $Root '.env') | ForEach-Object { if ($_ -match '^(\w+)=(.*)$') { $script:Env[$Matches[1]] = $Matches[2] } }

$script:Producer = if ($Env.PRODUCER_PORT) { "http://localhost:$($Env.PRODUCER_PORT)" } else { 'http://localhost:8081' }
$script:Consumer = if ($Env.CONSUMER_PORT) { "http://localhost:$($Env.CONSUMER_PORT)" } else { 'http://localhost:8082' }
$script:Mgmt = "http://localhost:$(if ($Env.RABBITMQ_MGMT_PORT) { $Env.RABBITMQ_MGMT_PORT } else { 15672 })/api"
$script:Vhost = if ($Env.RABBITMQ_VHOST) { $Env.RABBITMQ_VHOST } else { 'lab' }
$script:MgmtHeaders = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes("$($Env.RABBITMQ_ADMIN_USER):$($Env.RABBITMQ_ADMIN_PASSWORD)")) }
$script:ControlHeaders = @{ 'X-Lab-Token' = $Env.LAB_CONTROL_TOKEN }
$script:Pass = 0; $script:Fail = 0

function Invoke-Json($Method, $Url, $Body = $null, $Headers = @{}) {
    if ($script:Env.LAB_API_KEY -and -not $Headers.ContainsKey('X-Api-Key')) { $Headers = $Headers + @{ 'X-Api-Key' = $script:Env.LAB_API_KEY } }
    $p = @{ Method = $Method; Uri = $Url; Headers = $Headers; ContentType = 'application/json' }
    if ($null -ne $Body) { $p.Body = ($Body | ConvertTo-Json -Depth 8 -Compress) }
    Invoke-RestMethod @p
}

function Send-Msg([string]$Kind, [string]$RoutingKey = '', [hashtable]$Headers = @{}, [string]$Type = 'ORDER_CREATED', [hashtable]$Payload = @{ orderId = 'SYN-0001' }, [string]$MessageId = $null, [bool]$WaitConfirm = $false) {
    $body = @{ routingKey = $RoutingKey; type = $Type; payload = $Payload; headers = $Headers }
    if ($MessageId) { $body.messageId = $MessageId }
    Invoke-Json Post "$Producer/api/v1/publish/${Kind}?waitConfirm=$($WaitConfirm.ToString().ToLower())" $body
}

function Get-Received([string]$Queue = $null, [int]$Limit = 100) {
    $u = "$Consumer/api/v1/received?limit=$Limit"; if ($Queue) { $u += "&queue=$Queue" }
    Invoke-Json Get $u
}
function Clear-Received { Invoke-Json Delete "$Consumer/api/v1/control/received" $null $ControlHeaders | Out-Null }

# Chờ tới khi điều kiện đúng (poll), trả $true/$false
function Wait-Until([scriptblock]$Cond, [int]$TimeoutSec = 15) {
    $end = (Get-Date).AddSeconds($TimeoutSec)
    while ((Get-Date) -lt $end) { if (& $Cond) { return $true }; Start-Sleep -Milliseconds 300 }
    return $false
}

function Get-QueueInfo([string]$Name) { Invoke-Json Get "$Mgmt/queues/$Vhost/$([uri]::EscapeDataString($Name))" -Headers $MgmtHeaders }
function Invoke-Mgmt($Method, $Path, $Body = $null) { Invoke-Json $Method "$Mgmt/$Path" $Body $MgmtHeaders }
function Clear-Queue([string]$Name) { try { Invoke-Json Delete "$Mgmt/queues/$Vhost/$([uri]::EscapeDataString($Name))/contents" -Headers $MgmtHeaders | Out-Null } catch {} }

function Assert-That([string]$Id, [bool]$Cond, [string]$Detail = '') {
    if ($Cond) { $script:Pass++; Write-Host "[PASS] $Id $Detail" -ForegroundColor Green }
    else { $script:Fail++; Write-Host "[FAIL] $Id $Detail" -ForegroundColor Red }
}
function Show-Summary { Write-Host "`nTổng: $Pass pass, $Fail fail"; if ($Fail -gt 0) { exit 1 } }

# Chạy docker (stderr của docker không được làm script dừng). Ví dụ: Invoke-Docker compose restart rabbitmq
function Invoke-Docker { $old = $ErrorActionPreference; $ErrorActionPreference = 'Continue'; Push-Location $script:Root; try { & docker @args 2>&1 | Out-Null } finally { Pop-Location; $ErrorActionPreference = $old } }

function Get-Effect([string]$Id) { Invoke-Json Get "$Consumer/api/v1/idempotency/messages/$Id" }
function Reset-Idempotency { Invoke-Json Delete "$Consumer/api/v1/control/idempotency" $null $ControlHeaders | Out-Null }
function Control-Listener([string]$Id, [string]$Action) { Invoke-Json Post "$Consumer/api/v1/control/listeners/$Id/$Action" $null $ControlHeaders | Out-Null }

# Chờ producer + consumer sẵn sàng trước khi test (phase trước có thể vừa crash/restart service)
function Wait-Stack([int]$Sec = 180) {
    $ok = Wait-Until { try { (Invoke-RestMethod "$Consumer/actuator/health/liveness").status -eq 'UP' -and (Invoke-RestMethod "$Producer/actuator/health/liveness").status -eq 'UP' } catch { $false } } $Sec
    if (-not $ok) { Write-Host '[WARN] producer/consumer chưa sẵn sàng sau khi chờ' -ForegroundColor Yellow }
}
Wait-Stack

# --- Management API qua HTTPS (khi dùng docker-compose.tls.yml / cluster.tls): xác thực chứng chỉ server bằng CA của lab ---
if (-not ('LabTls' -as [type])) {
    Add-Type -TypeDefinition @"
using System;
using System.Net.Security;
using System.Security.Cryptography.X509Certificates;
public static class LabTls {
    public static X509Certificate2 Ca;
    public static bool Validate(object sender, X509Certificate cert, X509Chain chain, SslPolicyErrors errors) {
        if (errors == SslPolicyErrors.None) return true;
        if (Ca == null) return false;
        // Chỉ chấp nhận lỗi 'chuỗi không tin cậy' (CA tự ký); sai hostname hoặc không có chứng chỉ thì từ chối.
        if ((errors & ~SslPolicyErrors.RemoteCertificateChainErrors) != 0) return false;
        var c = new X509Chain();
        c.ChainPolicy.RevocationMode = X509RevocationMode.NoCheck;
        c.ChainPolicy.VerificationFlags = X509VerificationFlags.AllowUnknownCertificateAuthority;
        c.ChainPolicy.ExtraStore.Add(Ca);
        // Build() trả false khi chữ ký/hạn dùng/mục đích không hợp lệ (vd chứng chỉ giả tự xưng Issuer = CA lab nhưng sai chữ ký).
        // Với AllowUnknownCertificateAuthority, lỗi "gốc không tin cậy" được bỏ qua nhưng mọi lỗi khác vẫn làm Build trả false.
        if (!c.Build(new X509Certificate2(cert))) return false;
        if (c.ChainElements.Count < 2) return false;   // phải có ít nhất leaf + CA
        var root = c.ChainElements[c.ChainElements.Count - 1].Certificate;
        return root.Thumbprint == Ca.Thumbprint;       // chuỗi (đã xác minh chữ ký) phải kết thúc đúng tại CA của lab
    }
    public static RemoteCertificateValidationCallback Callback { get { return Validate; } }
}
"@
}
function Use-MgmtTls([int]$Port = 0) {
    # ServicePointManager callback chỉ áp dụng cho Windows PowerShell 5.1 (PowerShell 7 dùng HttpClient và bỏ qua nó)
    if ($PSVersionTable.PSEdition -eq 'Core') { throw 'Use-MgmtTls cần Windows PowerShell 5.1 (không hỗ trợ PowerShell 7). Chạy script bằng powershell.exe.' }
    if ($Port -le 0) { $Port = if ($script:Env.RABBITMQ_MGMT_TLS_PORT) { [int]$script:Env.RABBITMQ_MGMT_TLS_PORT } else { 15671 } }
    [LabTls]::Ca = New-Object Security.Cryptography.X509Certificates.X509Certificate2 (Join-Path $script:Root 'docker\certs\ca.pem')
    [Net.ServicePointManager]::ServerCertificateValidationCallback = [LabTls]::Callback
    $script:Mgmt = "https://localhost:$Port/api"
}
