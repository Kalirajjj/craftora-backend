param (
    [string]$CloudName = $env:CLOUDINARY_CLOUD_NAME,
    [string]$ApiKey = $env:CLOUDINARY_API_KEY,
    [string]$ApiSecret = $env:CLOUDINARY_API_SECRET,
    [string]$Folder = "craftora/products"
)

Write-Host "==========================================================================" -ForegroundColor Cyan
Write-Host " Craftora 3D: Cloudinary Product Image Migration Utility" -ForegroundColor Cyan
Write-Host "==========================================================================" -ForegroundColor Cyan

if ([string]::IsNullOrWhiteSpace($CloudName) -or [string]::IsNullOrWhiteSpace($ApiKey) -or [string]::IsNullOrWhiteSpace($ApiSecret)) {
    Write-Host "[ERROR] Missing Cloudinary credentials!" -ForegroundColor Red
    Write-Host "Please pass parameters or set environment variables:" -ForegroundColor Yellow
    Write-Host "  .\migrate-product-images-to-cloudinary.ps1 -CloudName 'xxx' -ApiKey 'yyy' -ApiSecret 'zzz'" -ForegroundColor Gray
    Write-Host "Or set in your terminal: `$env:CLOUDINARY_CLOUD_NAME = '...'` etc." -ForegroundColor Gray
    exit 1
}

$env:CLOUDINARY_CLOUD_NAME = $CloudName
$env:CLOUDINARY_API_KEY = $ApiKey
$env:CLOUDINARY_API_SECRET = $ApiSecret
$env:CLOUDINARY_FOLDER = $Folder
$env:CRAFTORA_MIGRATE_CLOUDINARY = "true"

$productServiceDir = Join-Path $PSScriptRoot "microservices\product-service"

Write-Host "[INFO] Starting Product Service with migration runner..." -ForegroundColor Green
Write-Host "  Cloud Name : $CloudName" -ForegroundColor Gray
Write-Host "  Folder     : $Folder" -ForegroundColor Gray
Write-Host "  Working Dir: $productServiceDir" -ForegroundColor Gray

Push-Location $productServiceDir
try {
    .\mvnw.cmd spring-boot:run `
        "-Dspring-boot.run.arguments=--craftora.migrate.cloudinary=true --server.port=0 --exit-after-migration=true" `
        "-Dspring.main.banner-mode=off"
}
finally {
    Pop-Location
}

Write-Host "[DONE] Migration execution completed." -ForegroundColor Cyan
