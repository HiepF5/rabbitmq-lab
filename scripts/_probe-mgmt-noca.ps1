# Phép thử phụ của test-tls: gọi Management HTTPS mà KHÔNG tin CA của lab (chạy trong tiến trình riêng, không có kết nối đã xác thực).
# In đúng 1 trong: REJECTED (bị từ chối vì chứng chỉ/tin cậy), ACCEPTED (sai: lẽ ra phải từ chối), ERROR:<lý do> (lỗi khác, không kết luận được).
. "$PSScriptRoot\lab-lib.ps1"
Use-MgmtTls
[LabTls]::Ca = $null
try { Invoke-RestMethod -Uri "$Mgmt/overview" -Headers $MgmtHeaders -DisableKeepAlive | Out-Null; 'ACCEPTED' }
catch {
    $m = $_.Exception.Message
    if ($_.Exception.InnerException) { $m += ' ' + $_.Exception.InnerException.Message }
    if ($m -match 'trust relationship|certificate|SSL|TLS|secure channel|validation') { 'REJECTED' } else { "ERROR:$($m.Substring(0, [Math]::Min(100, $m.Length)))" }
}
