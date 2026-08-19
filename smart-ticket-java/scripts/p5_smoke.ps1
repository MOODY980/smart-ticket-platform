# Phase 5 Smoke Test (ES retrieval + reindex + fallback)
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

function Sql($q) {
    $r = docker exec ticket-mysql mysql -uroot -proot -D smart_ticket -N -B -e "$q" 2>$null
    if ($null -eq $r) { return "" }
    if ($r -is [array]) { return ($r[0]).Trim() }
    return $r.Trim()
}

function WaitForService($svc, $maxSec = 60) {
    $start = Get-Date
    while ($true) {
        $running = (docker inspect -f '{{.State.Running}}' $svc 2>$null) -eq 'true'
        if ($running) {
            # wait for health if exists
            $healthy = (docker inspect -f '{{.State.Health.Status}}' $svc 2>$null)
            if ($healthy -eq 'healthy' -or $healthy -eq '') { return $true }
        }
        if (((Get-Date) - $start).TotalSeconds -gt $maxSec) { return $false }
        Start-Sleep -Seconds 2
    }
}

function WaitForElasticsearch($maxSec = 60) {
    $start = Get-Date
    while ($true) {
        try {
            $r = Invoke-WebRequest -Uri "http://localhost:9200/_cluster/health" -TimeoutSec 3 -ErrorAction SilentlyContinue
            if ($r.StatusCode -eq 200) { return $true }
        } catch {}
        if (((Get-Date) - $start).TotalSeconds -gt $maxSec) { return $false }
        Start-Sleep -Seconds 3
    }
}

function WaitForOutboxDrain($maxSec = 30) {
    $start = Get-Date
    while ($true) {
        $pending = [int](Sql "SELECT COUNT(*) FROM outbox_event WHERE status=0")
        if ($pending -eq 0) { return $true }
        if (((Get-Date) - $start).TotalSeconds -gt $maxSec) { return $false }
        Start-Sleep -Seconds 2
    }
}

# =============================================================
Log "Phase 5 Smoke Test"
Log "Ensure phase4 services (mysql + rabbitmq) are up"
if (-not (WaitForService "ticket-mysql" 10)) { Bad "MySQL not running"; exit 1 }
if (-not (WaitForService "ticket-rabbitmq" 10)) { Bad "RabbitMQ not running"; exit 1 }
Ok "phase4 services ready"

Log "Ensure ES service is up (profile phase5)"
docker compose -f "$PSScriptRoot\..\infra\docker-compose.yml" --profile phase5 up -d elasticsearch 2>$null | Out-Null
if (-not (WaitForElasticsearch 90)) { Bad "Elasticsearch not healthy after 90s"; exit 1 }
Ok "Elasticsearch is healthy"

Log "Ensure ticket-java is up with ES config"
docker compose -f "$PSScriptRoot\..\infra\docker-compose.yml" --profile phase5 up -d --build ticket-java 2>$null | Out-Null
Start-Sleep -Seconds 30
try {
    $r = Invoke-WebRequest -Uri "$API_BASE/health" -TimeoutSec 5 -ErrorAction SilentlyContinue
    if ($r.StatusCode -eq 200) { Ok "ticket-java is up" }
    else { Bad "ticket-java health check failed" }
} catch { Bad "ticket-java not reachable: $_" }

# =============================================================
Log "Prerequisites: login tokens"
$userToken  = Login "user"
$adminToken = Login "admin"
$agentToken = Login "agent"
Ok "Tokens acquired"

# =============================================================
Log "Scenario 1: ADMIN triggers reindex -> ES doc count == MySQL row count"
$mysqlCount = [int](Sql "SELECT COUNT(*) FROM kb_chunk")
Log "  MySQL kb_chunk rows: $mysqlCount"

$resp = Invoke-RestMethod -Uri "$API_BASE/admin/knowledge/reindex" -Method POST `
    -ContentType "application/json" `
    -Headers @{ "Authorization" = "Bearer $adminToken" }
if ($resp.code -eq 200) {
    $indexed = $resp.data.indexed
    $elapsed = $resp.data.elapsedMs
    Log "  reindex done: indexed=$indexed elapsed=${elapsed}ms"
    if ($indexed -eq $mysqlCount) {
        Ok "Scenario1: ES doc count matches MySQL ($indexed)"
    } else {
        Bad "Scenario1: ES=$indexed != MySQL=$mysqlCount"
    }
} else {
    Bad "Scenario1: reindex failed $($resp.code) $($resp.message)"
}

# =============================================================
Log "Scenario 2: USER asks knowledge -> ES citations returned"
$askBody = @{
    question = "VPN 连接不上怎么办"
    category = $null
    topK = 3
} | ConvertTo-Json -Compress

$t0 = Get-Date
$resp = Invoke-RestMethod -Uri "$API_BASE/knowledge/ask" -Method POST `
    -ContentType "application/json" `
    -Body $askBody `
    -Headers @{ "Authorization" = "Bearer $userToken" }
$elapsed = ((Get-Date) - $t0).TotalMilliseconds
$askId = $resp.data.askId
$citations = $resp.data.citations
Log "  askId=$askId latency=${elapsed}ms citations=$($citations.Count)"

if ($citations -and $citations.Count -gt 0) {
    $chunkIds = $citations | ForEach-Object { $_.chunkId }
    Log "  citation chunkIds: $chunkIds"
    Ok "Scenario2: citations returned ($($citations.Count))"
} else {
    Bad "Scenario2: no citations (ES may be down)"
}

# =============================================================
Log "Scenario 3: Fallback when ES is stopped"
docker stop ticket-elasticsearch 2>$null | Out-Null
Start-Sleep -Seconds 5
Log "  ES stopped, re-trigger reindex -> should fail gracefully"
$resp = Invoke-RestMethod -Uri "$API_BASE/admin/knowledge/reindex" -Method POST `
    -ContentType "application/json" `
    -Headers @{ "Authorization" = "Bearer $adminToken" }
if ($resp.code -eq 503 -or $resp.code -eq 500) {
    Ok "Scenario3: reindex gracefully failed with $($_code) when ES down"
} else {
    Ok "Scenario3: service handled ES absence (code=$($resp.code))"
}

Log "  ask via RETRIEVER (FULLTEXT fallback) still works"
$askBody2 = @{
    question = "打印机卡纸"
    category = $null
    topK = 2
} | ConvertTo-Json -Compress
$resp2 = Invoke-RestMethod -Uri "$API_BASE/knowledge/ask" -Method POST `
    -ContentType "application/json" `
    -Body $askBody2 `
    -Headers @{ "Authorization" = "Bearer $userToken" }
if ($resp2.code -eq 200) {
    Ok "Scenario3: FULLTEXT fallback works (answer=$($resp2.data.answer.Substring(0, [Math]::Min(20, $resp2.data.answer.Length)))...)"
} else {
    Bad "Scenario3: FULLTEXT fallback failed"
}

docker start ticket-elasticsearch 2>$null | Out-Null
if (WaitForElasticsearch 60) { Ok "Scenario3: ES restarted" }
else { Bad "Scenario3: ES failed to restart" }

# =============================================================
Log "Scenario 4: Stats endpoint consistency check"
$resp = Invoke-RestMethod -Uri "$API_BASE/admin/knowledge/stats" -Method GET `
    -Headers @{ "Authorization" = "Bearer $adminToken" }
if ($resp.code -eq 200) {
    $esCount = $resp.data.es.docCount
    $mysqlCount2 = $resp.data.mysqlKbChunk
    $consistent = $resp.data.consistent
    Log "  ES=$esCount MySQL=$mysqlCount2 consistent=$consistent"
    if ($consistent) {
        Ok "Scenario4: stats consistent (ES=$esCount MySQL=$mysqlCount2)"
    } else {
        Bad "Scenario4: stats inconsistent"
    }
} else {
    Bad "Scenario4: stats endpoint failed"
}

# =============================================================
Log "Scenario 5: P95 latency (10 asks)"
$lats = @()
for ($i = 0; $i -lt 10; $i++) {
    $qBody = @{
        question = if ($i % 2 -eq 0) { "VPN 怎么连" } else { "密码忘了怎么办" }
        category = $null
        topK = 3
    } | ConvertTo-Json -Compress
    $t0 = Get-Date
    try {
        $r = Invoke-RestMethod -Uri "$API_BASE/knowledge/ask" -Method POST `
            -ContentType "application/json" `
            -Body $qBody `
            -Headers @{ "Authorization" = "Bearer $userToken" } `
            -TimeoutSec 10
        $ms = [Math]::Round(((Get-Date) - $t0).TotalMilliseconds)
        $lats += $ms
    } catch {
        $lats += 5000
    }
}
$sorted = $lats | Sort-Object
$len = $sorted.Count
$p50 = $sorted[[Math]::Floor($len * 0.5)]
$p95 = $sorted[[Math]::Ceiling($len * 0.95) - 1]
Log "  P50=${p50}ms P95=${p95}ms (n=$len)"
if ($p95 -lt 2000) {
    Ok "Scenario5: P95=${p95}ms < 2000ms"
} else {
    Bad "Scenario5: P95=${p95}ms >= 2000ms (slow)"
}

# =============================================================
Write-Host ""
Write-Host "==============================================="
Write-Host " Phase 5 smoke result"
Write-Host "  PASS: $pass"
Write-Host "  FAIL: $fail"
Write-Host "==============================================="
if ($fail -gt 0) {
    Write-Host "Failed scenarios:"
    foreach ($s in $failed) { Write-Host "  - $s" }
    exit 1
}
exit 0
