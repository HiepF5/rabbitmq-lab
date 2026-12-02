# Phase 3 — routing 4 loại exchange. Chạy: powershell -File scripts\test-phase3.ps1
. "$PSScriptRoot\lab-lib.ps1"

function Run-Case([string]$Id, [scriptblock]$Send, [hashtable]$Expect) {
    Clear-Received
    foreach ($q in 'lab.order.queue','lab.payment.queue','lab.notification.queue','lab.audit.queue') { Clear-Queue $q }
    $resp = & $Send
    $total = ($Expect.Values | Measure-Object -Sum).Sum
    Wait-Until { (Get-Received).total -ge $total } 8 | Out-Null
    Start-Sleep -Milliseconds 700   # chờ thêm để bắt message thừa (routing sai)
    $r = Get-Received
    $got = @{}; foreach ($i in $r.items) { $got[$i.queue] = 1 + [int]$got[$i.queue] }
    $ok = $true
    foreach ($q in 'lab.order.queue','lab.payment.queue','lab.notification.queue','lab.audit.queue') {
        if ([int]$got[$q] -ne [int]$Expect[$q]) { $ok = $false }
    }
    $idOk = ($r.items | Where-Object { $_.messageId -ne $resp.messageId }).Count -eq 0
    $summary = ($got.GetEnumerator() | Sort-Object Name | ForEach-Object { "$($_.Name)=$($_.Value)" }) -join ', '
    Assert-That $Id ($ok -and $idOk) "nhận: [$summary]"
}

$none = @{}
Run-Case 'TC-ROUTE-01 direct order'   { Send-Msg direct 'order' } @{ 'lab.order.queue' = 1 }
Run-Case 'TC-ROUTE-02 direct payment' { Send-Msg direct 'payment' } @{ 'lab.payment.queue' = 1 }
Run-Case 'TC-ROUTE-03 direct không khớp (unroutable)' { Send-Msg direct 'khong-ton-tai' } @{}
Run-Case 'TC-ROUTE-04 fanout'         { Send-Msg fanout 'bo-qua' } @{ 'lab.notification.queue' = 1; 'lab.audit.queue' = 1 }
Run-Case 'TC-ROUTE-05 topic order.vn.created' { Send-Msg topic 'order.vn.created' } @{ 'lab.order.queue' = 1; 'lab.notification.queue' = 1 }
Run-Case 'TC-ROUTE-06 topic order.vn.hcm.created (* đúng 1 từ)' { Send-Msg topic 'order.vn.hcm.created' } @{ 'lab.order.queue' = 1 }
Run-Case 'TC-ROUTE-07 topic x.audit (#.audit)' { Send-Msg topic 'x.y.audit' } @{ 'lab.audit.queue' = 1 }
Run-Case 'TC-ROUTE-08 headers all khớp'  { Send-Msg headers '' @{ type = 'order'; region = 'vn' } } @{ 'lab.order.queue' = 1 }
Run-Case 'TC-ROUTE-09 headers all thiếu 1 header' { Send-Msg headers '' @{ type = 'order' } } @{}
Run-Case 'TC-ROUTE-10 headers any khớp 1'  { Send-Msg headers '' @{ vip = 'true' } } @{ 'lab.notification.queue' = 1 }

# Validation
try { Invoke-Json Post "$Producer/api/v1/publish/direct" @{ routingKey = 'a b'; type = 'X' } | Out-Null; Assert-That 'TC-ROUTE-11 validation' $false }
catch { Assert-That 'TC-ROUTE-11 routingKey sai định dạng -> HTTP 400' ($_.Exception.Response.StatusCode.value__ -eq 400) }

Show-Summary
