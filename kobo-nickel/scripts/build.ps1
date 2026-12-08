<#
.SYNOPSIS
    Builds kobo-sync for Kobo ARM Linux and local Windows binaries for testing.
#>
[CmdletBinding()]
param(
    [ValidateSet("all", "kobo", "windows")]
    [string]$Target = "all",

    [string]$Version = ""
)

$ErrorActionPreference = "Stop"

$moduleRoot = Split-Path -Parent $PSScriptRoot
$repoRoot = Split-Path -Parent $moduleRoot
$distDir = Join-Path $moduleRoot "dist"

if ([string]::IsNullOrWhiteSpace($Version)) {
    $versionFile = Join-Path $repoRoot "VERSION"
    if (Test-Path $versionFile) {
        $Version = (Get-Content -Raw $versionFile).Trim().TrimStart('v')
    }
    else {
        $Version = "dev"
    }
}
else {
    $Version = $Version.Trim().TrimStart('v')
}

Push-Location $moduleRoot
try {
    if ($Target -in @("all", "kobo")) {
        $koboDir = Join-Path $distDir "kobo"
        New-Item -ItemType Directory -Force -Path $koboDir | Out-Null

        $nmConfig = Join-Path $moduleRoot "nickelmenu\anki_sync"
        $nmBytes = [System.IO.File]::ReadAllBytes($nmConfig)
        if ($nmBytes -contains 13) {
            throw "nickelmenu\anki_sync contains CRLF (CR) bytes. Convert it to Unix LF line endings before building."
        }

        Write-Host "Building kobo-sync v$Version for Kobo ARM Linux (linux/arm GOARM=7)..." -ForegroundColor Cyan
        $env:CGO_ENABLED = "0"
        $env:GOOS = "linux"
        $env:GOARCH = "arm"
        $env:GOARM = "7"

        go build -trimpath -ldflags="-s -w -X main.version=$Version" -o (Join-Path $koboDir "kobo-sync") ./cmd/kobo-sync
        if ($LASTEXITCODE -ne 0) { throw "Kobo ARM build failed." }

        Copy-Item -Force $nmConfig (Join-Path $koboDir "anki_sync")
        Write-Host "  -> $koboDir\kobo-sync" -ForegroundColor Green
        Write-Host "  -> $koboDir\anki_sync" -ForegroundColor Green
    }

    if ($Target -in @("all", "windows")) {
        $winDir = Join-Path $distDir "windows"
        New-Item -ItemType Directory -Force -Path $winDir | Out-Null

        Write-Host "Building local Windows binaries v$Version for testing..." -ForegroundColor Cyan
        $env:CGO_ENABLED = "0"
        $env:GOOS = "windows"
        $env:GOARCH = "amd64"
        Remove-Item Env:GOARM -ErrorAction SilentlyContinue

        go build -trimpath -ldflags="-X main.version=$Version" -o (Join-Path $winDir "kobo-sync.exe") ./cmd/kobo-sync
        if ($LASTEXITCODE -ne 0) { throw "Windows kobo-sync build failed." }

        go build -trimpath -o (Join-Path $winDir "sample-db.exe") ./cmd/sample-db
        if ($LASTEXITCODE -ne 0) { throw "Windows sample-db build failed." }

        Write-Host "  -> $winDir\kobo-sync.exe" -ForegroundColor Green
        Write-Host "  -> $winDir\sample-db.exe" -ForegroundColor Green
    }
}
finally {
    Remove-Item Env:CGO_ENABLED, Env:GOOS, Env:GOARCH, Env:GOARM -ErrorAction SilentlyContinue
    Pop-Location
}
