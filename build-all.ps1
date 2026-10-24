$ErrorActionPreference = "Stop"

$services = @(
    "api-gateway",
    "user-service",
    "product-service",
    "cart-service",
    "inventory-service",
    "payment-service",
    "order-service"
)

$baseDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$mvnw = Join-Path $baseDir "mvnw.cmd"

Write-Host "==========================================================" -ForegroundColor Cyan
Write-Host " Building & Packaging All 7 Craftora 3D Microservices" -ForegroundColor Cyan
Write-Host "==========================================================" -ForegroundColor Cyan

foreach ($svc in $services) {
    $svcPath = Join-Path $baseDir "microservices\$svc"
    Write-Host "`n>>> Packaging $svc..." -ForegroundColor Yellow
    Push-Location $svcPath
    try {
        & $mvnw clean package -DskipTests
        if ($LASTEXITCODE -ne 0) {
            throw "Build failed for $svc with exit code $LASTEXITCODE"
        }
        Write-Host "SUCCESS: $svc packaged successfully." -ForegroundColor Green
    } finally {
        Pop-Location
    }
}

Write-Host "`n==========================================================" -ForegroundColor Green
Write-Host " All 7 Microservices Packaged Successfully!" -ForegroundColor Green
Write-Host "==========================================================" -ForegroundColor Green
