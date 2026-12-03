# TLS cho AMQP (single-node, docker-compose.tls.yml). Điều kiện: đã chạy gen-certs.ps1 và up với override TLS.
. "$PSScriptRoot\lab-lib.ps1"
$certs = Join-Path $Root 'docker\certs'
Use-MgmtTls   # Management API chỉ còn HTTPS (cổng 15671), xác thực bằng CA của lab
function Run-Cmd([string]$cmd) { (cmd /c "$cmd 2>&1") -join ' ' }   # cmd để stderr của docker không làm script dừng

# Producer chỉ mở connection khi publish lần đầu → gửi 1 message trước khi đếm connection
Control-Listener 'order-listener' 'start'; Clear-Received; Reset-Idempotency
$m = Send-Msg direct 'order' @{} 'ORDER_CREATED' @{ k = 'tls' } $null $true
$ok = Wait-Until { (Get-Effect $m.messageId).effectCount -eq 1 } 20
Assert-That 'TC-TLS-04 publish (confirm) + consume + idempotency chạy bình thường qua TLS' ($m.status -eq 'CONFIRMED' -and $ok) "status=$($m.status) effect ok=$ok"

# 01: kết nối của producer/consumer là TLS
function Get-AppConns { @(Invoke-Mgmt Get "connections" | ForEach-Object { $_ } | Where-Object { $_.user -in $Env.RABBITMQ_PRODUCER_USER, $Env.RABBITMQ_CONSUMER_USER }) }
Wait-Until { @(Get-AppConns | Select-Object -ExpandProperty user -Unique).Count -ge 2 } 20 | Out-Null   # thống kê management trễ ~5s
$conns = Get-AppConns
$users = ($conns | ForEach-Object { $_.user } | Sort-Object -Unique) -join ','
Assert-That 'TC-TLS-01 mọi kết nối producer + consumer dùng TLS (ssl=true, TLS 1.2/1.3)' ($users -match $Env.RABBITMQ_PRODUCER_USER -and $users -match $Env.RABBITMQ_CONSUMER_USER -and @($conns | Where-Object { -not $_.ssl }).Count -eq 0) "kết nối=$($conns.Count) user=$users protocol=$(($conns | ForEach-Object { $_.ssl_protocol } | Sort-Object -Unique) -join ',')"

# 02: listener plaintext 5672 không còn trong broker (kiểm từ trong mạng Docker, không qua port-proxy của host)
$plain = Run-Cmd "docker run --rm --network rabbitmq-lab-net alpine sh -c ""nc -z -w 3 rabbitmq 5672 && echo OPEN || echo CLOSED"""
$tls = Run-Cmd "docker run --rm --network rabbitmq-lab-net alpine sh -c ""nc -z -w 3 rabbitmq 5671 && echo OPEN || echo CLOSED"""
Assert-That 'TC-TLS-02 broker chỉ lắng nghe AMQPS: 5672 đóng, 5671 mở' ($plain -match 'CLOSED' -and $tls -match 'OPEN') "5672=$($plain.Trim()) 5671=$($tls.Trim())"

# 03: chuỗi chứng chỉ: đúng CA ⇒ verify OK; không có CA ⇒ từ chối
$good = Run-Cmd "docker run --rm --network rabbitmq-lab-net -v ""$certs\ca.pem:/certs/ca.pem:ro"" alpine/openssl s_client -connect rabbitmq:5671 -CAfile /certs/ca.pem -verify_hostname rabbitmq -verify_return_error -brief"
$bad = Run-Cmd "docker run --rm --network rabbitmq-lab-net alpine/openssl s_client -connect rabbitmq:5671 -verify_return_error -brief"
$goodOk = $good -match 'Verification: OK|Verification:\s*OK'
$badRejected = $bad -match 'verify error|unable to get local issuer|Verification error|certificate verify failed'
Assert-That 'TC-TLS-03 client có CA của lab ⇒ verify + hostname OK; client không có CA ⇒ từ chối chứng chỉ' ($goodOk -and $badRejected) "đúng CA ok=$goodOk | không CA bị từ chối=$badRejected"

# 05 (mTLS): client KHÔNG có chứng chỉ bị từ chối; client có chứng chỉ do CA lab ký thì bắt tay thành công
$noCert = Run-Cmd "docker run --rm --network rabbitmq-lab-net -v ""$certs\ca.pem:/certs/ca.pem:ro"" alpine/openssl s_client -connect rabbitmq:5671 -tls1_2 -CAfile /certs/ca.pem -verify_hostname rabbitmq -brief"
$withCert = Run-Cmd "docker run --rm --network rabbitmq-lab-net -v ""$certs\ca.pem:/certs/ca.pem:ro"" -v ""$certs\client-producer.pem:/certs/c.pem:ro"" -v ""$certs\client-producer.key:/certs/c.key:ro"" alpine/openssl s_client -connect rabbitmq:5671 -tls1_2 -CAfile /certs/ca.pem -cert /certs/c.pem -key /certs/c.key -verify_hostname rabbitmq -brief"
$rejected = $noCert -match 'alert|handshake failure|certificate required|peer did not return'
$accepted = $withCert -match 'Verification: OK' -and $withCert -notmatch 'alert'
Assert-That 'TC-TLS-05 mTLS: client không có chứng chỉ bị từ chối; client có chứng chỉ do CA lab ký được chấp nhận' ($rejected -and $accepted) "không cert bị từ chối=$rejected | có cert được nhận=$accepted"

# 06: Management UI/API chỉ HTTPS: HTTP (15672) đóng, HTTPS (15671) mở và xác thực được bằng CA lab; không có CA thì bị từ chối
$h = Run-Cmd "docker run --rm --network rabbitmq-lab-net alpine sh -c ""nc -z -w 3 rabbitmq 15672 && echo OPEN || echo CLOSED"""
$s = Run-Cmd "docker run --rm --network rabbitmq-lab-net alpine sh -c ""nc -z -w 3 rabbitmq 15671 && echo OPEN || echo CLOSED"""
$okWithCa = $false; try { $okWithCa = ((Invoke-Mgmt Get 'overview').rabbitmq_version) -ne $null } catch { $okWithCa = $false }
$probe = (powershell -NoProfile -File (Join-Path $PSScriptRoot "_probe-mgmt-noca.ps1") 2>&1) -join " "   # tiến trình riêng: không tin CA lab
$rejected = $probe -match "REJECTED"
Assert-That 'TC-TLS-06 Management chỉ HTTPS: HTTP 15672 đóng, HTTPS 15671 mở; xác thực được bằng CA lab, bị từ chối khi không tin CA' ($h -match 'CLOSED' -and $s -match 'OPEN' -and $okWithCa -and $rejected) "http=$($h.Trim()) https=$($s.Trim()) có CA ok=$okWithCa không CA bị từ chối=$rejected"

# 07: bộ kiểm tra chứng chỉ phía client KHÔNG chấp nhận chứng chỉ GIẢ tự xưng Issuer = DN của CA lab.
# Kịch bản tấn công thật: issuer name trùng CA lab, KHÔNG có Authority Key Identifier, chữ ký tạo bằng khóa khác (logic cũ bỏ qua kết quả Build() nên chấp nhận nhầm).
$realCa = New-Object Security.Cryptography.X509Certificates.X509Certificate2 (Join-Path $certs 'ca.pem')
$realServer = New-Object Security.Cryptography.X509Certificates.X509Certificate2 (Join-Path $certs 'server.pem')
$rsaFake = [Security.Cryptography.RSA]::Create(2048); $rsaLeaf = [Security.Cryptography.RSA]::Create(2048)
$hash = [Security.Cryptography.HashAlgorithmName]::SHA256; $pad = [Security.Cryptography.RSASignaturePadding]::Pkcs1
$gen = [Security.Cryptography.X509Certificates.X509SignatureGenerator]::CreateForRSA($rsaFake, $pad)   # ký bằng khóa GIẢ
$req = New-Object Security.Cryptography.X509Certificates.CertificateRequest 'CN=rabbitmq', $rsaLeaf, $hash, $pad
$forged = $req.Create($realCa.SubjectName, $gen, [DateTimeOffset]::UtcNow.AddDays(-1), [DateTimeOffset]::UtcNow.AddDays(10), [byte[]](9, 9, 9, 9))
[LabTls]::Ca = $realCa
$chainErr = [Net.Security.SslPolicyErrors]::RemoteCertificateChainErrors
$acceptReal = [LabTls]::Validate($null, $realServer, $null, $chainErr)
$acceptFake = [LabTls]::Validate($null, $forged, $null, $chainErr)
Assert-That 'TC-TLS-07 bộ kiểm tra chứng chỉ client: chấp nhận chứng chỉ do CA lab ký, TỪ CHỐI chứng chỉ giả (issuer trùng CA lab, sai chữ ký)' ($acceptReal -and -not $acceptFake) "thật=$acceptReal giả=$acceptFake"
Show-Summary
