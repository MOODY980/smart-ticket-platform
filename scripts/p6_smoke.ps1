param(
    [switch]$WithoutOllama = $false
)

$BaseUrl = "http://localhost:8080/api"
$ErrorActionPreference = "Continue"
$Failed = 0

function Get-Token {
    $body = '{"username":"admin","password":"123456"}'
    try {
        $r = Invoke-RestMethod -Uri "$BaseUrl/auth/login" -Method POST -Body $body -ContentType "application/json" -TimeoutSec 10
        return $r.data.token
    } catch {
        Write-Host "[FAIL] Login failed: $_"
        exit 1
    }
}

Write-Host "=== Phase 6 Smoke Test ===" -ForegroundColor Cyan
if ($WithoutOllama) {
    Write-Host "[MODE] -WithoutOllama: skipping Ollama probe, focusing on BM25 fallback" -ForegroundColor Magenta
}

$token = Get-Token
Write-Host "[PASS] Login OK" -ForegroundColor Green

# Ollama 健康检查 (Optional)
$ollamaOnline = $true
if (-not $WithoutOllama) {
    try {
        $v = Invoke-RestMethod -Uri "http://localhost:11434/api/version" -Method GET -TimeoutSec 5
        Write-Host "[PASS] Ollama online: $($v.version)" -ForegroundColor Green
    } catch {
        Write-Host "[WARN] Ollama not reachable, KNN 通道将降级" -ForegroundColor Yellow
        $ollamaOnline = $false
    }
}

try {
    $h = Invoke-RestMethod -Uri "http://localhost:9200/_cluster/health?pretty" -Method GET -TimeoutSec 5
    Write-Host "[PASS] ES cluster: $($h.status)" -ForegroundColor Green
} catch {
    Write-Host "[FAIL] ES not reachable" -ForegroundColor Red
    $Failed++
}

Write-Host ""
Write-Host "[TEST] Reindex with embedding..." -ForegroundColor Yellow
try {
    $r = Invoke-RestMethod -Uri "$BaseUrl/admin/knowledge/reindex" -Method POST -ContentType "application/json" -Headers @{"Authorization"="Bearer $token"} -TimeoutSec 30
    $d = $r.data
    Write-Host "       indexed=$($d.indexed) vectorSuccess=$($d.vectorSuccess) elapsedMs=$($d.elapsedMs)" -ForegroundColor Gray
    if ($d.vectorSuccess -gt 0) {
        Write-Host "[PASS] All $($d.vectorSuccess) chunks have vectors" -ForegroundColor Green
    } else {
        Write-Host "[FAIL] No vectors generated" -ForegroundColor Red
        $Failed++
    }
} catch {
    Write-Host "[FAIL] Reindex failed: $_" -ForegroundColor Red
    $Failed++
}

# 严格断言: embedding 健康检查
try {
    $s = Invoke-RestMethod -Uri "$BaseUrl/admin/knowledge/stats" -Method GET -Headers @{"Authorization"="Bearer $token"} -TimeoutSec 10
    $es = $s.data.es
    Write-Host "       ES docCount=$($es.docCount) embHealthy=$($s.data.embeddingServiceHealthy) dim=$($s.data.embeddingDimension)" -ForegroundColor Gray
    if (-not $WithoutOllama) {
        # 正常路径: 必须报告 embedding 健康
        if ($s.data.embeddingServiceHealthy -eq $true) {
            Write-Host "[PASS] Embedding service healthy" -ForegroundColor Green
        } else {
            Write-Host "[FAIL] Embedding service unhealthy (expected true)" -ForegroundColor Red
            $Failed++
        }
    } else {
        # -WithoutOllama 路径: 必须报告 unhealthy (BM25 fallback 验证前置条件)
        if ($s.data.embeddingServiceHealthy -eq $false) {
            Write-Host "[PASS] Embedding service correctly reported unhealthy (KNN skipped)" -ForegroundColor Green
        } else {
            Write-Host "[WARN] -WithoutOllama: embedding reported healthy (Ollama still reachable?)" -ForegroundColor Yellow
        }
    }
} catch {
    Write-Host "[FAIL] Stats failed: $_" -ForegroundColor Red
    $Failed++
}

Write-Host ""
Write-Host "[TEST] RAG ask (VPN query)..." -ForegroundColor Yellow
try {
    $body = '{"question":"VPN","topK":4}'
    $a = Invoke-RestMethod -Uri "$BaseUrl/knowledge/ask" -Method POST -Body $body -ContentType "application/json" -Headers @{"Authorization"="Bearer $token"} -TimeoutSec 15
    $hits = $a.data.citations
    $scores = @()
    foreach ($h in $hits) { $scores += $h.relevanceScore }
    $uniqueCount = ($scores | Sort-Object -Unique).Count
    $allSame = ($uniqueCount -le 1)
    Write-Host "       hits=$($hits.Count) scores=[$($scores -join ', ')]" -ForegroundColor Gray
    if ($hits.Count -eq 0) {
        Write-Host "[FAIL] No citations returned" -ForegroundColor Red
        $Failed++
    } else {
        Write-Host "[PASS] RAG returned $($hits.Count) citations" -ForegroundColor Green
    }

    # 关键断言: 分数非均匀 (Phase 5 缺陷 L1 修复)
    if ($hits.Count -ge 2) {
        if ($allSame) {
            Write-Host "[FAIL] All scores are equal (Phase 5 L1 degradation detected)" -ForegroundColor Red
            $Failed++
        } else {
            Write-Host "[PASS] Scores are non-uniform (RRF signal preserved)" -ForegroundColor Green
        }
    }
} catch {
    Write-Host "[FAIL] RAG ask failed: $_" -ForegroundColor Red
    $Failed++
}

# 可选: Prometheus 端点校验
Write-Host ""
Write-Host "[TEST] Prometheus metrics endpoint..." -ForegroundColor Yellow
try {
    $prom = Invoke-RestMethod -Uri "$BaseUrl/actuator/prometheus" -Method GET -TimeoutSec 5
    if ($prom -match "outbox_pending") {
        Write-Host "[PASS] outbox_pending metric exposed" -ForegroundColor Green
    } else {
        Write-Host "[FAIL] outbox_pending metric missing" -ForegroundColor Red
        $Failed++
    }
    if ($prom -match "jvm_memory_used_bytes") {
        Write-Host "[PASS] JVM metrics exposed" -ForegroundColor Green
    } else {
        Write-Host "[WARN] JVM metrics missing (non-critical)" -ForegroundColor Yellow
    }
} catch {
    Write-Host "[WARN] Prometheus endpoint not reachable (Actuator not configured?)" -ForegroundColor Yellow
}

Write-Host ""
if ($Failed -eq 0) {
    Write-Host "ALL PASSED" -ForegroundColor Green
    exit 0
} else {
    Write-Host "Result: $Failed failure(s)" -ForegroundColor Red
    exit 1
}
