$API_BASE = "http://localhost:8080/api"
$SCRIPT = Split-Path -Parent $MyInvocation.MyCommand.Path
$lats = @()

$hdrs = @{
    "Authorization" = "Bearer eyJhbGciOiJIUzUxMiJ9.eyJyb2xlIjoiVVNFUiIsInVzZXJJZCI6NCwidXNlcm5hbWUiOiJ1c2VyIiwiaWF0IjoxNzg3MDQwNzYyLCJleHAiOjE3ODcxMjcxNjJ9.ja7BKoXXfeByZrRO7eT2iAHWrIN1qhLhg6PRwwRJzgbVlwllFgFmivIuKmBT6jK5A13WoQgRwuvjxfJyx9nAcQ"
    "Content-Type" = "application/json"
}

# warmup
Invoke-RestMethod -Uri "$API_BASE/knowledge/ask" -Method POST -Headers $hdrs -Body (Get-Content "$SCRIPT\req_ask_lats.json" -Raw -Encoding UTF8) | Out-Null
Start-Sleep -Seconds 1

for ($i = 0; $i -lt 10; $i++) {
    $t0 = Get-Date
    $body = Get-Content "$SCRIPT\req_ask_lats.json" -Raw -Encoding UTF8
    try {
        $r = Invoke-RestMethod -Uri "$API_BASE/knowledge/ask" -Method POST -Headers $hdrs -Body $body -TimeoutSec 10
        $ms = [Math]::Round(((Get-Date) - $t0).TotalMilliseconds)
        $lats += $ms
        Write-Host "Ask $i : ${ms}ms citations=$($r.data.citations.Count)"
    } catch {
        $lats += 5000
        Write-Host "Ask $i : ERROR $($_.Exception.Message)"
    }
}
$sorted = $lats | Sort-Object
$len = $sorted.Count
$p50 = $sorted[[Math]::Floor($len * 0.5)]
$p95 = $sorted[[Math]::Ceiling($len * 0.95) - 1]
$max = $sorted[-1]
Write-Host ""
Write-Host "=== Latency ==="
Write-Host "P50=$p50 ms  P95=$p95 ms  MAX=$max ms"
Write-Host "All: $sorted"
