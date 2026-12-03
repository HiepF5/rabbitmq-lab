# Cluster 3 node + HAProxy với mTLS (docker-compose.cluster.yml + docker-compose.cluster.tls.yml).
. "$PSScriptRoot\lab-lib.ps1"
$certs = Join-Path $Root 'docker\certs'
$net = 'rabbitmq-lab-cluster-net'
function Run-Cmd([string]$cmd) { (cmd /c "$cmd 2>&1") -join ' ' }
function Port([string]$host_, [int]$port) { (Run-Cmd "docker run --rm --network $net alpine sh -c ""nc -z -w 3 $host_ $port && echo OPEN || echo CLOSED""").Trim() }
function Dc { Invoke-Docker compose -f docker-compose.cluster.yml -f docker-compose.cluster.tls.yml @args }

Control-Listener 'order-listener' 'start'; Clear-Received; Reset-Idempotency

# 01: mọi kết nối của producer VÀ consumer (user lấy từ .env) trên toàn cluster đều TLS
Send-Msg direct 'order' @{} 'ORDER_CREATED' @{ k = 'warm' } $null $true | Out-Null   # producer chỉ mở connection khi publish lần đầu
function Get-AppSsl { $t = Run-Cmd 'docker exec rabbitmq-lab-cluster-rabbit1-1 rabbitmqctl list_connections user ssl'; foreach ($u in $Env.RABBITMQ_PRODUCER_USER, $Env.RABBITMQ_CONSUMER_USER) { [regex]::Matches($t, '(?m)' + [regex]::Escape($u) + '\s+(true|false)') | ForEach-Object { "$u=$($_.Groups[1].Value)" } } }
$hasBoth = { $c = @(Get-AppSsl); ($c | Where-Object { $_ -like "$($Env.RABBITMQ_PRODUCER_USER)=*" }) -and ($c | Where-Object { $_ -like "$($Env.RABBITMQ_CONSUMER_USER)=*" }) }
Wait-Until $hasBoth 60 | Out-Null
$appLines = @(Get-AppSsl)
$prodTls = @($appLines | Where-Object { $_ -eq "$($Env.RABBITMQ_PRODUCER_USER)=true" }).Count -ge 1
$consTls = @($appLines | Where-Object { $_ -eq "$($Env.RABBITMQ_CONSUMER_USER)=true" }).Count -ge 1
$noPlain = @($appLines | Where-Object { $_ -match '=false' }).Count -eq 0
Assert-That 'TC-CTLS-01 producer và consumer (mỗi bên ít nhất 1 kết nối) đều dùng TLS (ssl=true), không có kết nối plaintext' ($prodTls -and $consTls -and $noPlain) "kết nối: $($appLines -join ', ')"

# 02: plaintext 5672 đóng ở mọi node và ở HAProxy; AMQPS 5671 mở
$p = @('rabbit1', 'rabbit2', 'rabbit3', 'haproxy') | ForEach-Object { "$_=$(Port $_ 5672)" }
$s = @('rabbit1', 'rabbit2', 'rabbit3', 'haproxy') | ForEach-Object { "$_=$(Port $_ 5671)" }
Assert-That 'TC-CTLS-02 cổng plaintext 5672 đóng ở mọi node + HAProxy; AMQPS 5671 mở' (@($p | Where-Object { $_ -notmatch 'CLOSED' }).Count -eq 0 -and @($s | Where-Object { $_ -notmatch 'OPEN' }).Count -eq 0) "5672: $($p -join ' ') | 5671: $($s -join ' ')"

# 03: mTLS qua HAProxy: không chứng chỉ client bị từ chối, có chứng chỉ được nhận, hostname 'haproxy' hợp lệ
$noCert = Run-Cmd "docker run --rm --network $net -v ""$certs\ca.pem:/certs/ca.pem:ro"" alpine/openssl s_client -connect haproxy:5671 -tls1_2 -CAfile /certs/ca.pem -verify_hostname haproxy -brief"
$withCert = Run-Cmd "docker run --rm --network $net -v ""$certs\ca.pem:/certs/ca.pem:ro"" -v ""$certs\client-producer.pem:/certs/c.pem:ro"" -v ""$certs\client-producer.key:/certs/c.key:ro"" alpine/openssl s_client -connect haproxy:5671 -tls1_2 -CAfile /certs/ca.pem -cert /certs/c.pem -key /certs/c.key -verify_hostname haproxy -brief"
$rej = $noCert -match 'alert|handshake failure|certificate required|peer did not return'
$acc = $withCert -match 'Verification: OK' -and $withCert -notmatch 'alert'
Assert-That 'TC-CTLS-03 mTLS đầu-cuối qua HAProxy: không có chứng chỉ client bị từ chối; có chứng chỉ do CA lab ký được nhận' ($rej -and $acc) "không cert bị từ chối=$rej | có cert được nhận=$acc"

# 04: Management chỉ HTTPS trên từng node
$mg = @('rabbit1', 'rabbit2', 'rabbit3') | ForEach-Object { "$_ http=$(Port $_ 15672) https=$(Port $_ 15671)" }
Assert-That 'TC-CTLS-04 Management chỉ HTTPS (15672 đóng, 15671 mở) trên cả 3 node' (@($mg | Where-Object { $_ -notmatch 'http=CLOSED https=OPEN' }).Count -eq 0) ($mg -join ' | ')

# 05: nghiệp vụ end-to-end qua TLS
$m = Send-Msg direct 'order' @{} 'ORDER_CREATED' @{ k = 'ctls' } $null $true
$e2e = Wait-Until { (Get-Effect $m.messageId).effectCount -eq 1 } 25
Assert-That 'TC-CTLS-05 publish (confirm) + consume + idempotency qua cluster mTLS' ($m.status -eq 'CONFIRMED' -and $e2e) "status=$($m.status) effect ok=$e2e"

# 06: failover vẫn hoạt động với TLS: dừng 1 node, vẫn publish và xử lý được; node lên lại
Dc stop rabbit2 | Out-Null
$pubOk = Wait-Until { try { $script:m2 = Send-Msg direct 'payment' @{} 'PAYMENT' @{ k = 'ctls-failover' } $null $true; $script:m2.status -eq 'CONFIRMED' } catch { $false } } 90
$recv = Wait-Until { (Get-Received 'lab.payment.queue').total -ge 1 } 60
Dc start rabbit2 | Out-Null
$back = Wait-Until { (Run-Cmd 'docker exec rabbitmq-lab-cluster-rabbit1-1 rabbitmqctl cluster_status') -match 'rabbit@rabbit2' } 120
Assert-That 'TC-CTLS-06 failover với TLS: dừng 1 node vẫn publish (CONFIRMED) và nhận được; node lên lại rejoin' ($pubOk -and $recv -and $back) "publish=$pubOk nhận=$recv rejoin=$back"

# 07: giao tiếp giữa các node dùng TLS (Erlang distribution = inet_tls) và cluster vẫn đủ 3 node
$dist = @('rabbit1', 'rabbit2', 'rabbit3') | ForEach-Object { "$_=" + ((Run-Cmd "docker exec rabbitmq-lab-cluster-$_-1 rabbitmqctl eval ""init:get_argument(proto_dist)."""))  }
$tlsDist = @($dist | Where-Object { $_ -match 'inet_tls' }).Count -eq 3
$status = Run-Cmd 'docker exec rabbitmq-lab-cluster-rabbit1-1 rabbitmqctl cluster_status'
$three = ($status -match 'rabbit@rabbit1') -and ($status -match 'rabbit@rabbit2') -and ($status -match 'rabbit@rabbit3')
Assert-That 'TC-CTLS-07 giao tiếp giữa các node dùng inet_tls (cả 3 node) và cluster đủ 3 node' ($tlsDist -and $three) "inet_tls trên 3 node=$tlsDist cluster đủ 3=$three"

# 08: cổng distribution (25672) nói TLS: client TLS 1.2 không có chứng chỉ bị từ chối bằng alert (không phải 'wrong version' như khi plaintext)
$d = Run-Cmd "docker run --rm --network $net alpine/openssl s_client -connect rabbit1:25672 -tls1_2 -brief"
Assert-That 'TC-CTLS-08 cổng Erlang distribution 25672 yêu cầu TLS + chứng chỉ client (không còn plaintext)' (($d -match 'alert|handshake failure|certificate required') -and ($d -notmatch 'wrong version number|unknown protocol')) ($d.Substring(0, [Math]::Min(140, $d.Length)))
Show-Summary
