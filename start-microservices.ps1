param(
    [switch]$Detached
)

# Craftora 3D Microservices Local Startup Script
Write-Host "=========================================" -ForegroundColor Cyan
Write-Host " Starting Craftora 3D Microservices Suite" -ForegroundColor Cyan
Write-Host "=========================================" -ForegroundColor Cyan

$services = @(
    @{ Name = "User Service";      Port = 8081; Jar = "microservices\user-service\target\user-service-0.0.1-SNAPSHOT.jar" },
    @{ Name = "Product Service";   Port = 8082; Jar = "microservices\product-service\target\product-service-0.0.1-SNAPSHOT.jar" },
    @{ Name = "Cart Service";      Port = 8083; Jar = "microservices\cart-service\target\cart-service-0.0.1-SNAPSHOT.jar" },
    @{ Name = "Order Service";     Port = 8084; Jar = "microservices\order-service\target\order-service-0.0.1-SNAPSHOT.jar" },
    @{ Name = "Payment Service";   Port = 8085; Jar = "microservices\payment-service\target\payment-service-0.0.1-SNAPSHOT.jar" },
    @{ Name = "Inventory Service"; Port = 8086; Jar = "microservices\inventory-service\target\inventory-service-0.0.1-SNAPSHOT.jar" },
    @{ Name = "API Gateway";       Port = 8080; Jar = "microservices\api-gateway\target\api-gateway-0.0.1-SNAPSHOT.jar" }
)

$logDir = if ($env:LOG_DIR) { $env:LOG_DIR } else { Join-Path $PSScriptRoot "logs" }
if (-not (Test-Path $logDir)) { New-Item -ItemType Directory -Path $logDir | Out-Null }

$envFile = Join-Path $PSScriptRoot "infrastructure\docker\.env"
$envMap = @{}
if (Test-Path $envFile) {
    Get-Content $envFile | Where-Object { $_ -match '^[a-zA-Z_][a-zA-Z0-9_]*=' } | ForEach-Object {
        $parts = $_ -split '=', 2
        $key = $parts[0].Trim()
        $val = $parts[1].Trim()
        $envMap[$key] = $val
    }
}

$jobs = @()
foreach ($svc in $services) {
    $fullJar = Join-Path $PSScriptRoot $svc.Jar
    if (Test-Path $fullJar) {
        Write-Host "Starting $($svc.Name) on port $($svc.Port)..." -ForegroundColor Yellow
        $job = Start-Job -Name ($svc.Name -replace ' ', '') -ArgumentList $svc.Port, $fullJar, $logDir, $envMap, $PSScriptRoot -ScriptBlock {
            param($port, $jarPath, $logs, $envs, $workDir)
            Set-Location $workDir
            foreach ($k in $envs.Keys) {
                [System.Environment]::SetEnvironmentVariable($k, $envs[$k], "Process")
            }
            & java "-Dserver.port=$port" "-DLOG_DIR=$logs" -jar $jarPath
        }
        $jobs += $job
    } else {
        Write-Warning "JAR for $($svc.Name) not found at $($fullJar). Please build it first."
    }
}

Write-Host "All microservices launched. Gateway entrypoint: http://localhost:8080" -ForegroundColor Green
Write-Host "Jobs: $(($jobs.Name) -join ', ')" -ForegroundColor Cyan

while ($true) {
    Start-Sleep -Seconds 30
}
