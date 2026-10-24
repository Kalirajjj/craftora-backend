$services = @('user-service', 'product-service', 'cart-service', 'order-service', 'payment-service', 'inventory-service', 'api-gateway')

foreach ($svc in $services) {
    Write-Host "=========================================="
    Write-Host "Packaging $svc ..."
    Write-Host "=========================================="
    Push-Location "c:\Real Projects\craftora-backend\microservices\$svc"
    & .\mvnw.cmd package -DskipTests
    if ($LASTEXITCODE -ne 0) {
        Write-Error "Build failed for $svc"
        Pop-Location
        exit 1
    }
    Pop-Location
    Write-Host "Package SUCCESS: $svc"
}

Write-Host "ALL 7 SERVICES PACKAGED SUCCESSFULLY!"
