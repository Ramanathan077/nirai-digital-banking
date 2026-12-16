param(
    [string]$GatewayUrl = "http://127.0.0.1:8080",
    [string]$FrontendUrl = "http://127.0.0.1:3000",
    [string]$CorsOrigin = "",
    [string]$AdminEmail = $env:BANKING_AUTH_ADMIN_EMAIL,
    [string]$AdminPassword = $env:BANKING_AUTH_ADMIN_PASSWORD
)

$ErrorActionPreference = "Stop"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
if (-not $CorsOrigin) {
    $CorsOrigin = if ($FrontendUrl -like "https://*") { $FrontendUrl } else { "https://nirai-frontend.example.com" }
}

$envFile = Join-Path (Split-Path -Parent $PSScriptRoot) ".env"
if (Test-Path $envFile) {
    Get-Content $envFile | ForEach-Object {
        $parts = $_ -split '=', 2
        if ($parts.Length -eq 2) {
            $k = $parts[0].Trim(); $v = $parts[1].Trim()
            if (-not $AdminEmail -and $k -eq "BANKING_AUTH_ADMIN_EMAIL") { $AdminEmail = $v }
            if (-not $AdminPassword -and $k -eq "BANKING_AUTH_ADMIN_PASSWORD") { $AdminPassword = $v }
        }
    }
}
if (-not $AdminEmail -or -not $AdminPassword) {
    throw "AdminEmail and AdminPassword must be provided via parameters, environment variables, or .env"
}

function Invoke-Api {
    param(
        [string]$Method,
        [string]$Url,
        [object]$Body = $null,
        [string]$Token = $null,
        [hashtable]$Headers = @{}
    )
    $allHeaders = @{ "Accept" = "application/json" }
    foreach ($k in $Headers.Keys) { $allHeaders[$k] = $Headers[$k] }
    if ($Token) { $allHeaders["Authorization"] = "Bearer $Token" }

    $params = @{
        Method = $Method
        Uri = $Url
        Headers = $allHeaders
        UseBasicParsing = $true
        TimeoutSec = 30
    }
    if ($null -ne $Body) {
        $params["ContentType"] = "application/json"
        $params["Body"] = ($Body | ConvertTo-Json -Depth 10)
    }
    $resp = Invoke-WebRequest @params
    if ($resp.Content) {
        try { return ($resp.Content | ConvertFrom-Json) } catch { return $resp.Content }
    }
    return $null
}

function Wait-Until {
    param([scriptblock]$Condition, [int]$TimeoutSeconds = 35, [int]$IntervalMs = 500)
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        $result = & $Condition
        if ($result) { return $result }
        Start-Sleep -Milliseconds $IntervalMs
    }
    throw "Timed out waiting for condition after ${TimeoutSeconds}s"
}

Write-Host "1. Checking health & CORS..." -ForegroundColor Cyan
$health = Invoke-Api -Method "GET" -Url "$GatewayUrl/actuator/health"
if ($health.status -ne "UP") { throw "Gateway health not UP: $($health | ConvertTo-Json)" }
$fe = Invoke-WebRequest -Uri $FrontendUrl -UseBasicParsing -TimeoutSec 10
if ($fe.StatusCode -ne 200) { throw "Frontend returned $($fe.StatusCode)" }
$proxyHealth = Invoke-Api -Method "GET" -Url "$FrontendUrl/actuator/health"
if ($proxyHealth.status -ne "UP") { throw "Frontend nginx proxy to gateway failed" }

$corsResp = Invoke-WebRequest -Method OPTIONS -Uri "$GatewayUrl/api/v1/accounts" -Headers @{
    "Origin" = $CorsOrigin
    "Access-Control-Request-Method" = "GET"
    "Access-Control-Request-Headers" = "Authorization,Content-Type"
} -UseBasicParsing -TimeoutSec 10
if ($corsResp.StatusCode -ne 200 -and $corsResp.StatusCode -ne 204) {
    throw "CORS preflight failed with $($corsResp.StatusCode)"
}
Write-Host "   Health, Frontend proxy, and CORS OK" -ForegroundColor Green

$stamp = Get-Date -Format "yyyyMMddHHmmssfff"
$aliceEmail = "alice.e2e.$stamp@niraidemo.test"
$bobEmail = "bob.e2e.$stamp@niraidemo.test"
$pass = "BankingPass123!"

Write-Host "2. Registering & authenticating users..." -ForegroundColor Cyan
$null = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/auth/register" -Body @{ email = $aliceEmail; password = $pass }
$null = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/auth/register" -Body @{ email = $bobEmail; password = $pass }
$aliceToken = (Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/auth/login" -Body @{ email = $aliceEmail; password = $pass }).accessToken
$bobToken = (Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/auth/login" -Body @{ email = $bobEmail; password = $pass }).accessToken
$adminToken = (Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/auth/login" -Body @{ email = $AdminEmail; password = $AdminPassword }).accessToken
if (-not $aliceToken -or -not $bobToken -or -not $adminToken) { throw "Missing JWT token" }
Write-Host "   Auth OK" -ForegroundColor Green

Write-Host "3. Creating accounts..." -ForegroundColor Cyan
$aliceAcc = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/accounts" -Token $aliceToken -Body @{
    accountHolderName = "Alice E2E"
    email = $aliceEmail
    phone = "+919876543210"
    accountType = "SAVINGS"
    initialDeposit = 1000.00
}
$bobAcc = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/accounts" -Token $bobToken -Body @{
    accountHolderName = "Bob E2E"
    email = $bobEmail
    phone = "+919876543211"
    accountType = "CURRENT"
    initialDeposit = 500.00
}
Write-Host "   Alice: $($aliceAcc.accountNumber) (1000.00), Bob: $($bobAcc.accountNumber) (500.00)" -ForegroundColor Green

Write-Host "4. Testing Payment Order + Demo Settlement -> Account Credit..." -ForegroundColor Cyan
$order = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/payments/create-order" -Token $aliceToken -Body @{
    accountNumber = $aliceAcc.accountNumber
    amount = 500.00
    description = "E2E Top-Up"
}
if ($order.status -ne "CREATED") { throw "Unexpected payment status: $($order.status)" }
$aliceBalanceBeforeTransfer = [decimal]$aliceAcc.balance
if ($order.razorpayKeyId -eq "DEMO") {
    $settled = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/payments/$($order.paymentId)/demo-complete?outcome=COMPLETED" -Token $aliceToken
    if ($settled.status -ne "COMPLETED") { throw "Demo settlement failed" }
    $null = Wait-Until {
        $acc = Invoke-Api -Method "GET" -Url "$GatewayUrl/api/v1/accounts/$($aliceAcc.accountNumber)" -Token $aliceToken
        if ([decimal]$acc.balance -eq 1500.00) { return $acc }
        return $null
    }
    $aliceBalanceBeforeTransfer = 1500.00
    Write-Host "   Payment settled & Alice balance credited to 1500.00" -ForegroundColor Green
} else {
    Write-Host "   Live Razorpay mode active (order $($order.razorpayOrderId)); skipping demo settlement" -ForegroundColor Yellow
}

Write-Host "5. Testing Clean Transfer + Idempotency + Notifications..." -ForegroundColor Cyan
$idemKey = [guid]::NewGuid().ToString()
$txClean = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/transactions/transfer" -Token $aliceToken -Headers @{ "Idempotency-Key" = $idemKey } -Body @{
    senderAccountNumber = $aliceAcc.accountNumber
    receiverAccountNumber = $bobAcc.accountNumber
    amount = 200.00
    description = "E2E Clean Transfer"
}
$txRetry = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/transactions/transfer" -Token $aliceToken -Headers @{ "Idempotency-Key" = $idemKey } -Body @{
    senderAccountNumber = $aliceAcc.accountNumber
    receiverAccountNumber = $bobAcc.accountNumber
    amount = 200.00
    description = "E2E Clean Transfer"
}
if ($txRetry.id -ne $txClean.id) { throw "Idempotency check failed!" }

$completedTx = Wait-Until {
    $t = Invoke-Api -Method "GET" -Url "$GatewayUrl/api/v1/transactions/$($txClean.id)" -Token $aliceToken
    if ($t.status -eq "COMPLETED") { return $t }
    if ($t.status -eq "FAILED" -or $t.status -eq "FLAGGED") { throw "Clean transfer failed unexpectedly: $($t.failureReason)" }
    return $null
}
$null = Wait-Until {
    $bobAfter = Invoke-Api -Method "GET" -Url "$GatewayUrl/api/v1/accounts/$($bobAcc.accountNumber)" -Token $bobToken
    if ([decimal]$bobAfter.balance -eq 700.00) { return $bobAfter }
    return $null
}
Write-Host "   Clean transfer COMPLETED; Bob balance = 700.00" -ForegroundColor Green

Write-Host "6. Testing Fraud Detection (>90% balance) + OTP Verification..." -ForegroundColor Cyan
$aliceRemainingAfterClean = $aliceBalanceBeforeTransfer - 200.00
$fraudAmount = [math]::Round($aliceRemainingAfterClean * 0.95, 2)
$txSuspicious = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/transactions/transfer" -Token $aliceToken -Headers @{ "Idempotency-Key" = ([guid]::NewGuid().ToString()) } -Body @{
    senderAccountNumber = $aliceAcc.accountNumber
    receiverAccountNumber = $bobAcc.accountNumber
    amount = $fraudAmount
    description = "E2E Large Transfer OTP"
}
$pendingTx = Wait-Until {
    $t = Invoke-Api -Method "GET" -Url "$GatewayUrl/api/v1/transactions/$($txSuspicious.id)" -Token $aliceToken
    if ($t.status -eq "PENDING_VERIFICATION") { return $t }
    return $null
}
$otpItem = Wait-Until {
    $notifs = Invoke-Api -Method "GET" -Url "$GatewayUrl/api/v1/notifications/account/$($aliceAcc.accountNumber)" -Token $aliceToken
    return ($notifs | Where-Object { $_.category -eq "OTP_VERIFICATION" -and $_.otp } | Select-Object -First 1)
}
$verifiedTx = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/transactions/$($pendingTx.id)/verify?otp=$($otpItem.otp)" -Token $aliceToken
if ($verifiedTx.status -ne "COMPLETED") { throw "OTP verify did not complete transaction" }
$expectedBobAfterOtp = [decimal](700.00 + $fraudAmount)
$null = Wait-Until {
    $bobAfterOtp = Invoke-Api -Method "GET" -Url "$GatewayUrl/api/v1/accounts/$($bobAcc.accountNumber)" -Token $bobToken
    if ([decimal]$bobAfterOtp.balance -eq $expectedBobAfterOtp) { return $bobAfterOtp }
    return $null
}
Write-Host "   Fraud OTP step-up verified; Bob balance = $expectedBobAfterOtp" -ForegroundColor Green

Write-Host "7. Testing Wrong OTP -> Account Block, Refund & Admin Unblock..." -ForegroundColor Cyan
$aliceRemainingAfterOtp = $aliceRemainingAfterClean - $fraudAmount
$wrongOtpAmount = [math]::Round($aliceRemainingAfterOtp * 0.95, 2)
$txWrongOtp = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/transactions/transfer" -Token $aliceToken -Headers @{ "Idempotency-Key" = ([guid]::NewGuid().ToString()) } -Body @{
    senderAccountNumber = $aliceAcc.accountNumber
    receiverAccountNumber = $bobAcc.accountNumber
    amount = $wrongOtpAmount
    description = "E2E Wrong OTP Test"
}
$null = Wait-Until {
    $t = Invoke-Api -Method "GET" -Url "$GatewayUrl/api/v1/transactions/$($txWrongOtp.id)" -Token $aliceToken
    if ($t.status -eq "PENDING_VERIFICATION") { return $t }
    return $null
}
$flaggedTx = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/transactions/$($txWrongOtp.id)/verify?otp=000000" -Token $aliceToken
if ($flaggedTx.status -ne "FLAGGED") { throw "Expected FLAGGED, got $($flaggedTx.status)" }
$null = Wait-Until {
    $acc = Invoke-Api -Method "GET" -Url "$GatewayUrl/api/v1/accounts/$($aliceAcc.accountNumber)" -Token $aliceToken
    if ($acc.status -eq "BLOCKED" -and [decimal]$acc.balance -eq $aliceRemainingAfterOtp) { return $acc }
    return $null
}
$null = Invoke-Api -Method "PUT" -Url "$GatewayUrl/api/v1/accounts/$($aliceAcc.accountNumber)/unblock" -Token $adminToken
$aliceUnblocked = Invoke-Api -Method "GET" -Url "$GatewayUrl/api/v1/accounts/$($aliceAcc.accountNumber)" -Token $aliceToken
if ($aliceUnblocked.status -ne "ACTIVE") { throw "Unblock failed" }
Write-Host "   Wrong OTP refunded ($aliceRemainingAfterOtp), blocked, and Admin unblocked OK" -ForegroundColor Green

Write-Host "8. Verifying internal endpoint & notification IDOR protection..." -ForegroundColor Cyan
$blocked = $false
try {
    $null = Invoke-Api -Method "PUT" -Url "$GatewayUrl/api/v1/accounts/$($aliceAcc.accountNumber)/deduct?amount=10.00" -Token $aliceToken
} catch {
    if ($_.Exception.Response.StatusCode.value__ -eq 403) { $blocked = $true }
}
if (-not $blocked) { throw "Internal /deduct endpoint was not blocked by API Gateway!" }
$idorBlocked = $false
try {
    $null = Invoke-Api -Method "GET" -Url "$GatewayUrl/api/v1/notifications/account/$($aliceAcc.accountNumber)" -Token $bobToken
} catch {
    if ($_.Exception.Response.StatusCode.value__ -eq 403) { $idorBlocked = $true }
}
if (-not $idorBlocked) { throw "Notification IDOR protection failed (Bob could read Alice notifications)!" }
Write-Host "   Internal endpoint & notification IDOR blocked (403 Forbidden)" -ForegroundColor Green

Write-Host "9. Verifying live sandbox demo login & multi-account creation..." -ForegroundColor Cyan
$demoAuth = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/auth/demo-login"
if (-not $demoAuth.accessToken) { throw "Demo login did not return accessToken" }
$aliceCurrent = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/accounts" -Token $aliceToken -Body @{
    accountHolderName = "Alice E2E Current"
    email = $aliceEmail
    phone = "+919876543210"
    accountType = "CURRENT"
    initialDeposit = 250.00
}
if ($aliceCurrent.accountType -ne "CURRENT") { throw "Multi-account creation failed" }
Write-Host "   Live sandbox demo login & multi-account OK" -ForegroundColor Green

Write-Host "10. Verifying Ledger Trial Balance, 3-Way Reconciliation, Outbox & Proof Lab..." -ForegroundColor Cyan
$txInternalBlocked = $false
try {
    $null = Invoke-Api -Method "GET" -Url "$GatewayUrl/api/v1/transactions/internal/summary" -Token $aliceToken
} catch {
    if ($_.Exception.Response.StatusCode.value__ -eq 403) { $txInternalBlocked = $true }
}
if (-not $txInternalBlocked) { throw "Internal /transactions/internal/summary was not blocked by API Gateway!" }

$recon = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/ledger/reconciliation/repair" -Token $aliceToken
if ([int]$recon.missingCount -ne 0) { throw "Expected missingCount=0 after reconciliation repair, got $($recon.missingCount)" }

$tb = Invoke-Api -Method "GET" -Url "$GatewayUrl/api/v1/ledger/trial-balance" -Token $aliceToken
if (-not $tb.balanced -or [decimal]$tb.drift -ne 0) { throw "Trial balance not balanced: drift=$($tb.drift)" }

$outbox = Wait-Until {
    $ob = Invoke-Api -Method "GET" -Url "$GatewayUrl/api/v1/ledger/outbox" -Token $aliceToken
    if ([int]$ob.transactionOutbox.sentCount -ge 1 -and $null -ne $ob.paymentOutbox.totalCount) { return $ob }
    return $null
}
if ($order.razorpayKeyId -eq "DEMO" -and [int]$outbox.paymentOutbox.sentCount -lt 1) {
    throw "Expected sent payment outbox events in demo settlement mode"
}

$storm = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/ledger/proof-lab/idempotency-storm" -Token $aliceToken -Body @{
    senderAccountNumber = $aliceCurrent.accountNumber
    receiverAccountNumber = $bobAcc.accountNumber
    amount = 10.00
    concurrency = 4
}
if (-not $storm.passed -or [int]$storm.uniqueTransactionCount -ne 1 -or [decimal]$storm.drift -ne 0) {
    throw "Proof Lab idempotency storm failed: passed=$($storm.passed) uniqueTx=$($storm.uniqueTransactionCount) drift=$($storm.drift)"
}

$doubleSpend = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/ledger/proof-lab/double-spend" -Token $aliceToken -Body @{
    senderAccountNumber = $aliceCurrent.accountNumber
    receiverAccountNumber = $bobAcc.accountNumber
    concurrency = 4
}
if (-not $doubleSpend.passed -or [int]$doubleSpend.acceptedCount -gt 1 -or [decimal]$doubleSpend.drift -ne 0) {
    throw "Proof Lab double-spend race failed: passed=$($doubleSpend.passed) accepted=$($doubleSpend.acceptedCount) drift=$($doubleSpend.drift)"
}

$recovery = Invoke-Api -Method "POST" -Url "$GatewayUrl/api/v1/ledger/proof-lab/outbox-recovery" -Token $aliceToken
if (-not $recovery.recovered) {
    throw "Proof Lab outbox recovery failed"
}
Write-Host "   Trial balance zero-drift, 3-way reconciliation, outbox & all 3 Proof Labs OK" -ForegroundColor Green

Write-Host "`nALL END-TO-END CHECKS PASSED!" -ForegroundColor Green
