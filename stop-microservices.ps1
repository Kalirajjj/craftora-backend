# Craftora 3D Microservices Local Teardown Script
Write-Host "=========================================" -ForegroundColor Yellow
Write-Host " Stopping Craftora 3D Microservices" -ForegroundColor Yellow
Write-Host "=========================================" -ForegroundColor Yellow

$ports = 8080..8086

foreach ($port in $ports) {
    $conns = Get-NetTCPConnection -LocalPort $port -ErrorAction SilentlyContinue
    if ($conns) {
        $pids = $conns | Select-Object -ExpandProperty OwningProcess -Unique
        foreach ($pidToKill in $pids) {
            Write-Host "Stopping process PID $pidToKill listening on port $port..." -ForegroundColor Cyan
            Stop-Process -Id $pidToKill -Force -ErrorAction SilentlyContinue
        }
    } else {
        Write-Host "No process listening on port $port." -ForegroundColor Gray
    }
}

Write-Host "All Craftora microservices processes stopped." -ForegroundColor Green
