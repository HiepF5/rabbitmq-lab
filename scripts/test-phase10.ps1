# Phase 10 — Cluster 3 node + Failover. Yêu cầu: docker compose -f docker-compose.cluster.yml up -d --build
. "$PSScriptRoot\lab-lib.ps1"

$Dlq = 'lab.dlq.queue'
$Ports = @{ rabbit1 = 15672; rabbit2 = 15673; rabbit3 = 15674 }
function Dc { Invoke-Docker compose -f docker-compose.cluster.yml @args }
function Use-Node([string]$n) { $script:Mgmt = "http://localhost:$($Ports[$n])/api" }
function Alive-Node { foreach ($n in 'rabbit1', 'rabbit2', 'rabbit3') { try { Use-Node $n; Invoke-Mgmt Get 'overview' | Out-Null; return $n } catch {} }; $null }
function Short([string]$node) { $node -replace '^rabbit@', '' }
function Running-Nodes { Alive-Node | Out-Null; @(Invoke-Mgmt Get 'nodes' | ForEach-Object { $_ } | Where-Object { $_.running }) }
function Wait-Healthy { Wait-Until { try { (Invoke-RestMethod "$Consumer/actuator/health/liveness").status -eq 'UP' -and (Invoke-RestMethod "$Producer/actuator/health/liveness").status -eq 'UP' } catch { $false } } 120 | Out-Null }

Wait-Healthy
Alive-Node | Out-Null
Control-Listener 'order-listener' 'start'; Control-Listener 'basic-listener' 'start'
Clear-Received; Reset-Idempotency
foreach ($q in 'lab.payment.queue', 'lab.order.queue', $Dlq) { Clear-Queue $q }

# --- 01: cluster đủ 3 node
$nodes = @(Running-Nodes)
Assert-That 'TC-CLUSTER-01 cluster có 3 node đang chạy' ($nodes.Count -eq 3) "nodes=$(($nodes | ForEach-Object { Short $_.name }) -join ',')"

# --- 02: payment là quorum queue có 3 replica
$q = Get-QueueInfo 'lab.payment.queue'
Assert-That 'TC-CLUSTER-02 lab.payment.queue = quorum, 3 member, có leader' ($q.type -eq 'quorum' -and @($q.members).Count -eq 3 -and $q.leader) "type=$($q.type) members=$(@($q.members).Count) leader=$($q.leader)"

# --- 03: giết node leader của quorum queue khi có message tồn đọng -> không mất message
Control-Listener 'basic-listener' 'stop'
Start-Sleep 2
$ids = 1..20 | ForEach-Object { (Send-Msg direct 'payment' @{} 'PAYMENT' @{ n = $_ } $null $true).messageId }
Wait-Until { (Get-QueueInfo 'lab.payment.queue').messages -eq 20 } 20 | Out-Null
$leader = Short (Get-QueueInfo 'lab.payment.queue').leader
Dc stop $leader
Start-Sleep 3
Alive-Node | Out-Null
$newLeader = $null
Wait-Until { try { $script:newLeader = Short (Get-QueueInfo 'lab.payment.queue').leader; $script:newLeader -and $script:newLeader -ne $leader } catch { $false } } 60 | Out-Null
# publish trong lúc 1 node chết
$during = @(1..5 | ForEach-Object { try { (Send-Msg direct 'payment' @{} 'PAYMENT' @{ during = $_ } $null $true).messageId } catch { $null } } | Where-Object { $_ })
Control-Listener 'basic-listener' 'start'
$all = 25
$got = Wait-Until { (Get-Received 'lab.payment.queue').total -ge $all } 60
$total = (Get-Received 'lab.payment.queue').total
Assert-That 'TC-FAIL-01 kill leader quorum queue: leader mới được bầu, publish tiếp tục, đủ 25/25 message' ($newLeader -and $newLeader -ne $leader -and $during.Count -eq 5 -and $got) "leader cũ=$leader mới=$newLeader publish khi node chết=$($during.Count)/5 nhận=$total/$all"

# --- 04: node chết quay lại, tự rejoin làm follower
Dc start $leader
$back = Wait-Until { try { @((Get-QueueInfo 'lab.payment.queue').online).Count -eq 3 } catch { $false } } 120
Assert-That 'TC-FAIL-02 node quay lại cluster, replica đồng bộ (online=3)' $back "online=$(@((Get-QueueInfo 'lab.payment.queue').online).Count)"

# --- 05: classic queue chỉ nằm trên 1 node -> node đó chết thì queue không khả dụng (khác quorum)
$oq = Get-QueueInfo 'lab.order.queue'
$qNode = Short $oq.node
Dc stop $qNode
Start-Sleep 4
Alive-Node | Out-Null
$unavail = $false
try { $s = Get-QueueInfo 'lab.order.queue'; $unavail = ($s.state -ne 'running') } catch { $unavail = $true }
$pub = $null
try { $pub = (Send-Msg direct 'order' @{} 'ORDER_CREATED' @{ k = 'classic-down' } $null $true).status } catch { $pub = 'ERROR' }
Dc start $qNode
$back = Wait-Until { try { Alive-Node | Out-Null; (Get-QueueInfo 'lab.order.queue').state -eq 'running' } catch { $false } } 120
Assert-That 'TC-FAIL-03 classic queue: node chứa queue chết -> queue không khả dụng; node lên lại -> khôi phục' ($unavail -and $back) "queue nằm trên=$qNode không khả dụng khi chết=$unavail publish khi đó=$pub khôi phục=$back"

# --- 06: node mà consumer đang nối bị kill -> consumer tự nối sang node khác và vẫn xử lý được
Wait-Healthy
Alive-Node | Out-Null
Wait-Until { try { @(Invoke-Mgmt Get "connections" | ForEach-Object { $_ } | Where-Object { $_.user -eq $Env.RABBITMQ_CONSUMER_USER }).Count -ge 1 } catch { $false } } 120 | Out-Null
$conn = @(Invoke-Mgmt Get "connections" | ForEach-Object { $_ } | Where-Object { $_.user -eq $Env.RABBITMQ_CONSUMER_USER })
$cNode = if ($conn.Count) { Short $conn[0].node } else { $null }
if (-not $cNode) { Assert-That "TC-FAIL-04 điều kiện đầu: consumer có connection" $false "không tìm thấy connection của consumer"; Show-Summary }
Dc stop $cNode
Alive-Node | Out-Null
$re = Wait-Until { try { @(Invoke-Mgmt Get 'connections' | ForEach-Object { $_ } | Where-Object { $_.user -eq $Env.RABBITMQ_CONSUMER_USER -and (Short $_.node) -ne $cNode }).Count -ge 1 } catch { $false } } 120
$t0 = Get-Date
$resub = Wait-Until { try { (Get-QueueInfo "lab.payment.queue").consumers -ge 1 } catch { $false } } 150   # consumer đăng ký lại vào quorum queue (chờ bầu leader + backoff)
$resubSec = [math]::Round(((Get-Date) - $t0).TotalSeconds)
Clear-Received; Reset-Idempotency
$m = $null
$ok = Wait-Until { try { $script:m = Send-Msg direct 'payment' @{} 'PAYMENT' @{ k = 'after-failover' } $null $true; $true } catch { $false } } 60
$recv = Wait-Until { (Get-Received "lab.payment.queue").total -ge 1 } 90
Dc start $cNode
Assert-That 'TC-FAIL-04 kill node mà consumer đang nối: consumer reconnect sang node khác, đăng ký lại vào quorum queue, producer gửi được, message được nhận' ($re -and $resub -and $ok -and $recv) "consumer từng ở=$cNode reconnect=$re đăng ký lại queue=$resub (thêm ${resubSec}s) publish=$ok nhận=$recv"

Wait-Until { (Running-Nodes).Count -eq 3 } 150 | Out-Null
Wait-Healthy

function Pub-Code([string]$rk = 'payment') {
    try { (Invoke-WebRequest -Method Post -Uri "$Producer/api/v1/publish/direct?waitConfirm=true" -ContentType 'application/json' -UseBasicParsing -TimeoutSec 30 `
          -Body (@{ routingKey = $rk; type = 'PAYMENT'; payload = @{ t = (Get-Date).ToString('o') } } | ConvertTo-Json -Compress)).StatusCode }
    catch { if ($_.Exception.Response) { [int]$_.Exception.Response.StatusCode } else { -1 } }
}

# --- 07: load balancer — producer/consumer nối qua HAProxy (peer_host = IP haproxy)
Alive-Node | Out-Null
$hp = (docker inspect rabbitmq-lab-cluster-haproxy-1 --format '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}')
$conns = @(Invoke-Mgmt Get 'connections' | ForEach-Object { $_ } | Where-Object { $_.user -in $Env.RABBITMQ_PRODUCER_USER, $Env.RABBITMQ_CONSUMER_USER })
$viaLb = $conns.Count -ge 2 -and @($conns | Where-Object { $_.peer_host -ne $hp }).Count -eq 0
Assert-That 'TC-LB-01 producer + consumer kết nối qua HAProxy (peer_host = IP haproxy)' $viaLb "haproxy=$hp kết nối=$($conns.Count) qua LB=$viaLb"

# --- 08: partition 1 node (rabbit3 mất mạng): đa số (rabbit1+2) vẫn phục vụ; nối lại thì rejoin
Dc stop haproxy | Out-Null; Dc start haproxy | Out-Null
Wait-Healthy
$net = 'rabbitmq-lab-cluster-net'
Invoke-Docker network disconnect $net rabbitmq-lab-cluster-rabbit3-1
Start-Sleep 5
$pubDuring = $null
Wait-Until { $script:pubDuring = Pub-Code; $script:pubDuring -eq 200 } 60 | Out-Null
Use-Node 'rabbit1'
$seenDown = Wait-Until { try { @(Invoke-Mgmt Get 'nodes' | ForEach-Object { $_ } | Where-Object { $_.running }).Count -eq 2 } catch { $false } } 150
Invoke-Docker network connect $net rabbitmq-lab-cluster-rabbit3-1
$rejoin = Wait-Until { try { @(Invoke-Mgmt Get 'nodes' | ForEach-Object { $_ } | Where-Object { $_.running }).Count -eq 3 } catch { $false } } 240
$online = Wait-Until { try { @((Get-QueueInfo 'lab.payment.queue').online).Count -eq 3 } catch { $false } } 120
Assert-That 'TC-PARTITION-01 node rabbit3 mất mạng: đa số vẫn publish được, cluster phát hiện node mất, nối lại thì rejoin (3 node, quorum online=3)' ($pubDuring -eq 200 -and $seenDown -and $rejoin -and $online) "publish khi partition=$pubDuring phát hiện mất=$seenDown rejoin=$rejoin online=3=$online"

# --- 09: mất đa số quorum (2/3 node chết)
Wait-Healthy
Dc stop rabbit2 | Out-Null; Dc stop rabbit3 | Out-Null
Start-Sleep 5
$codeDown = Pub-Code
Dc start rabbit2 | Out-Null; Dc start rabbit3 | Out-Null
$recov = Wait-Until { (Pub-Code) -eq 200 } 240
Assert-That 'TC-FAIL-05 mất đa số (2/3 node): publish KHÔNG được xác nhận; node lên lại thì hồi phục' ($codeDown -ne 200 -and $recov) "http khi mất đa số=$codeDown hồi phục=$recov"

Wait-Until { (Running-Nodes).Count -eq 3 } 150 | Out-Null
Show-Summary
