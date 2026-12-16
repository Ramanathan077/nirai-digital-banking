$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
Push-Location $root
try {
    Write-Host "Building backend Maven artifacts..." -ForegroundColor Cyan
    & "$root\mvnw.cmd" package -T 2 -DskipTests -B -q
    if ($LASTEXITCODE -ne 0) { throw "Backend Maven build failed" }

    Write-Host "Building frontend production bundle..." -ForegroundColor Cyan
    Push-Location "$root\frontend"
    npm run build
    if ($LASTEXITCODE -ne 0) { throw "Frontend Vite build failed" }
    Pop-Location

    Write-Host "Starting optimized Docker stack (staggered for low-CPU hosts)..." -ForegroundColor Cyan
    $env:COMPOSE_BAKE = "false"
    $env:COMPOSE_PARALLEL_LIMIT = "2"
    docker compose up -d --build --remove-orphans
    if ($LASTEXITCODE -ne 0) { throw "docker compose up failed" }

    Write-Host "Waiting for API Gateway health check on http://127.0.0.1:8080/actuator/health..." -ForegroundColor Cyan
    $deadline = (Get-Date).AddMinutes(4)
    while ((Get-Date) -lt $deadline) {
        try {
            $resp = Invoke-RestMethod -Uri "http://127.0.0.1:8080/actuator/health" -TimeoutSec 5
            if ($resp.status -eq "UP") {
                Write-Host "API Gateway is UP!" -ForegroundColor Green
                break
            }
        } catch {
            Start-Sleep -Seconds 5
        }
    }

    docker compose ps
} finally {
    Pop-Location
}
