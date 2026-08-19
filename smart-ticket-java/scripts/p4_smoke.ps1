# Phase 4 Smoke Test (English only to avoid encoding issues)
$ErrorActionPreference = "Continue"
$API_BASE = "http://localhost:8080/api"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$pass = 0
$fail = 0
$failed = @()

function Log($msg) { Write-Host "[smoke] $msg" -ForegroundColor Cyan }
function Ok($msg)   { Write-Host "[ OK ] $msg" -ForegroundColor Green; $script:pass++ }
function Bad($msg)  { Write-Host "[FAIL] $msg" -ForegroundColor Red; $script:fail++; $script:failed += $msg }

function Login($user) {
    $body = Get-Content "$ScriptDir\login.json" -Raw -Encoding UTF8
    $body = $body.Replace('"admin"', '"' + $user + '"')
    $resp = Invoke-RestMethod -Uri "$API_BASE/auth/login" -Method POST -ContentType "application/json" -Body $body
    return $resp.data.token
}

function ReadBody($file) {
    return Get-Content "$ScriptDir$file" -Raw -Encoding UTF8
}

function Sql($q) {
    $r = docker exec ticket-mysql mysql -uroot -proot -D smart_ticket -N -B -e "$q" 2>$null
    return ($r | Select-Object -First 1).Trim()
}

function CountOutboxPending()      { return [int](Sql "SELECT COUNT(*) FROM outbox_event WHERE status=0") }
function CountOutboxPublished()    { return [int](Sql "SELECT COUNT(*) FROM outbox_event WHERE status=1") }
function CountAnalytics()          { return [int](Sql "SELECT COUNT(*) FROM event_analytics") }
function CountEventType($et)       { return [int](Sql "SELECT COUNT(*) FROM event_analytics WHERE event_type='$et'") }

function WaitForOutboxDrain($maxSec = 20) {
    $start = Get-Date
    while ($true) {
        $pending = CountOutboxPending
        if ($pending -eq 0) { return $true }
        if (((Get-Date) - $start).TotalSeconds -gt $maxSec) { return $false }
        Start-Sleep -Seconds 1
    }
}

Log "Login as 4 users"
$userToken = Login "user"
$adminToken = Login "admin"
$agentToken = Login "agent"
Ok "4 tokens acquired"

$baselinePublished = CountOutboxPublished
$baselineAnalytics = CountAnalytics
Log "Baseline: outbox_published=$baselinePublished analytics=$baselineAnalytics"

# Scenario 1: USER creates ticket
Log "Scenario 1: USER creates ticket"
$body = ReadBody "\req_create.json"
$resp = Invoke-RestMethod -Uri "$API_BASE/tickets" -Method POST -ContentType "application/json" -Body $body -Headers @{ "Authorization" = "Bearer $userToken" }
$ticketId = $resp.data.id
$ticketNo = $resp.data.ticketNo
Log "  -> ticketId=$ticketId ticketNo=$ticketNo"

if (WaitForOutboxDrain 25) {
    $newPublished = CountOutboxPublished
    if ($newPublished -gt $baselinePublished) {
        Ok "Scenario1: outbox published ($newPublished)"
    } else {
        Bad "Scenario1: outbox not published"
    }
    $newAnalytics = CountAnalytics
    if ($newAnalytics -gt $baselineAnalytics) {
        Ok "Scenario1: event_analytics inserted ($newAnalytics)"
    } else {
        Bad "Scenario1: event_analytics not inserted"
    }
} else {
    Bad "Scenario1: outbox drain timeout"
}

$baselinePublished = CountOutboxPublished
$baselineAnalytics = CountAnalytics

# Scenario 2: ADMIN assigns
Log "Scenario 2: ADMIN assigns ticket $ticketId to agent(2)"
$body = ReadBody "\req_assign.json"
$resp = Invoke-RestMethod -Uri "$API_BASE/tickets/$ticketId/assign" -Method POST -ContentType "application/json" -Body $body -Headers @{ "Authorization" = "Bearer $adminToken" }
if ($resp.data.assigneeId -eq 2) { Ok "Scenario2: ADMIN assign OK" } else { Bad "Scenario2: assign response bad" }

if (WaitForOutboxDrain 15) {
    $cnt = CountEventType "TicketAssigned"
    if ($cnt -ge 1) { Ok "Scenario2: TicketAssigned in analytics ($cnt)" } else { Bad "Scenario2: TicketAssigned missing" }
} else {
    Bad "Scenario2: outbox drain timeout"
}

$baselinePublished = CountOutboxPublished
$baselineAnalytics = CountAnalytics

# Scenario 3: AGENT closes
Log "Scenario 3: AGENT closes ticket"
$resp = Invoke-RestMethod -Uri "$API_BASE/tickets/$ticketId/close?remark=smoke+close" -Method POST -Headers @{ "Authorization" = "Bearer $agentToken" }
if ($resp.data.status -eq "CLOSED") { Ok "Scenario3: AGENT close OK" } else { Bad "Scenario3: close bad status=$($resp.data.status)" }

if (WaitForOutboxDrain 15) {
    $cnt = CountEventType "TicketClosed"
    if ($cnt -ge 1) { Ok "Scenario3: TicketClosed in analytics ($cnt)" } else { Bad "Scenario3: TicketClosed missing" }
} else {
    Bad "Scenario3: outbox drain timeout"
}

$baselinePublished = CountOutboxPublished
$baselineAnalytics = CountAnalytics

# Scenario 4: RAG ask
Log "Scenario 4: USER asks knowledge base"
$body = ReadBody "\req_ask.json"
$resp = Invoke-RestMethod -Uri "$API_BASE/knowledge/ask" -Method POST -ContentType "application/json" -Body $body -Headers @{ "Authorization" = "Bearer $userToken" }
$askId = $resp.data.askId
$latency = $resp.data.latencyMs
Log "  -> askId=$askId latency=${latency}ms"

if (WaitForOutboxDrain 15) {
    $cnt = CountEventType "RagAsked"
    if ($cnt -ge 1) { Ok "Scenario4: RagAsked in analytics ($cnt)" } else { Bad "Scenario4: RagAsked missing" }
} else {
    Bad "Scenario4: outbox drain timeout"
}

$baselinePublished = CountOutboxPublished
$baselineAnalytics = CountAnalytics

# Scenario 5: RabbitMQ failure
Log "Scenario 5: Stop RabbitMQ -> outbox should stay pending"
docker stop ticket-rabbitmq 2>$null | Out-Null
Start-Sleep -Seconds 2
$body = ReadBody "\req_err.json"
$resp = Invoke-RestMethod -Uri "$API_BASE/tickets" -Method POST -ContentType "application/json" -Body $body -Headers @{ "Authorization" = "Bearer $userToken" }
$errTicketNo = $resp.data.ticketNo
Log "  -> errTicketNo=$errTicketNo"
Start-Sleep -Seconds 12
$pendingNow = CountOutboxPending
if ($pendingNow -gt 0) {
    Ok "Scenario5: outbox has pending ($pendingNow), RabbitMQ stopped"
    $attempts = Sql "SELECT attempts FROM outbox_event WHERE aggregate_id='$errTicketNo' ORDER BY id DESC LIMIT 1"
    Log "  attempts=$attempts"
} else {
    Bad "Scenario5: expected pending>0, got 0"
}

# Scenario 6: Restart RabbitMQ
Log "Scenario 6: Restart RabbitMQ, wait for auto-redelivery"
docker start ticket-rabbitmq 2>$null | Out-Null
Log "  waiting RabbitMQ health..."
for ($i=0; $i -lt 30; $i++) {
    docker exec ticket-rabbitmq rabbitmq-diagnostics -q ping 2>$null | Out-Null
    if ($LASTEXITCODE -eq 0) { break }
    Start-Sleep -Seconds 2
}
Start-Sleep -Seconds 8
if (WaitForOutboxDrain 30) {
    Ok "Scenario6: outbox auto-redelivered, pending=0"
    $publishedNow = CountOutboxPublished
    $analyticsNow = CountAnalytics
    Log "  Total: outbox_published=$publishedNow analytics=$analyticsNow"
} else {
    Bad "Scenario6: outbox still has pending"
}

Write-Host ""
Write-Host "==============================================="
Write-Host " Phase 4 smoke result"
Write-Host "  PASS: $pass"
Write-Host "  FAIL: $fail"
Write-Host "==============================================="
if ($fail -gt 0) {
    Write-Host "Failed scenarios:"
    foreach ($s in $failed) { Write-Host "  - $s" }
    exit 1
}
exit 0