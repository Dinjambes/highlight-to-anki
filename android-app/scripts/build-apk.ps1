<#
.SYNOPSIS
    Runs unit tests and builds a sideloadable debug or signed release APK for Kobo Anki Sync.
#>
[CmdletBinding()]
param(
    [ValidateSet("debug", "release")]
    [string]$BuildType = "debug",

    [string]$Version = "",

    [switch]$SkipTests
)

$ErrorActionPreference = "Stop"

$projectRoot = Split-Path -Parent $PSScriptRoot
$repoRoot = Split-Path -Parent $projectRoot
$distDir = Join-Path $projectRoot "dist"

if ([string]::IsNullOrWhiteSpace($Version)) {
    $versionFile = Join-Path $repoRoot "VERSION"
    if (Test-Path $versionFile) {
        $Version = (Get-Content -Raw $versionFile).Trim().TrimStart('v')
    }
    else {
        $Version = "0.3.0"
    }
}
else {
    $Version = $Version.Trim().TrimStart('v')
}

# Auto-detect JDK 21 and Android SDK if environment variables are not already set.
if (-not $env:JAVA_HOME) {
    $jdkCandidate = "C:\Program Files\Java\jdk-21"
    if (Test-Path $jdkCandidate) { $env:JAVA_HOME = $jdkCandidate }
}
if (-not $env:ANDROID_HOME) {
    $sdkCandidate = Join-Path $env:LOCALAPPDATA "Android\Sdk"
    if (Test-Path $sdkCandidate) { $env:ANDROID_HOME = $sdkCandidate }
}

if (-not $env:ANDROID_HOME -or -not (Test-Path $env:ANDROID_HOME)) {
    throw "ANDROID_HOME not found. Install Android SDK (platform android-36 & build-tools 36.0.0) or set ANDROID_HOME."
}

Push-Location $projectRoot
try {
    if (-not $SkipTests) {
        Write-Host "Running Android unit tests..." -ForegroundColor Cyan
        & ".\gradlew.bat" testDebugUnitTest "-PversionName=$Version"
        if ($LASTEXITCODE -ne 0) { throw "Unit tests failed." }
    }

    New-Item -ItemType Directory -Force -Path $distDir | Out-Null

    if ($BuildType -eq "release") {
        Write-Host "Building signed release APK v$Version..." -ForegroundColor Cyan
        & ".\gradlew.bat" assembleRelease "-PversionName=$Version"
        if ($LASTEXITCODE -ne 0) { throw "Release APK build failed." }

        $builtApk = Join-Path $projectRoot "app\build\outputs\apk\release\app-release.apk"
        if (-not (Test-Path $builtApk)) {
            throw "Release APK is unsigned (app-release.apk not found). Configure ANDROID_KEYSTORE_PATH, ANDROID_KEYSTORE_PASSWORD, and ANDROID_KEY_ALIAS in local.properties or environment variables."
        }
        $destApk = Join-Path $distDir "kobo-anki-sync-v$Version.apk"
    }
    else {
        Write-Host "Building debug APK v$Version..." -ForegroundColor Cyan
        & ".\gradlew.bat" assembleDebug "-PversionName=$Version"
        if ($LASTEXITCODE -ne 0) { throw "Debug APK build failed." }

        $builtApk = Join-Path $projectRoot "app\build\outputs\apk\debug\app-debug.apk"
        $destApk = Join-Path $distDir "kobo-anki-sync-debug.apk"
    }

    Copy-Item -Force $builtApk $destApk
    Write-Host "APK ready -> $destApk" -ForegroundColor Green
}
finally {
    Pop-Location
}
