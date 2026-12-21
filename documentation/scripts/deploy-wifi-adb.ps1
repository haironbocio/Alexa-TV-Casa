param(
    [Parameter(Mandatory = $true)]
    [string]$TvBoxIp,

    [int]$Port = 5555,

    [string]$ApkPath = "",

    [switch]$FollowLogs
)

$ErrorActionPreference = "Stop"

$adb = Get-Command adb -ErrorAction SilentlyContinue
if ($adb) {
    $adbExe = $adb.Source
} else {
    $candidate = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
    if (-not (Test-Path $candidate)) {
        throw "No se encontró adb.exe. Verifica Android SDK platform-tools."
    }
    $adbExe = $candidate
}

if ([string]::IsNullOrWhiteSpace($ApkPath)) {
    $projectRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
    $signedRelease = Join-Path $projectRoot "android-app\app\build\outputs\apk\release\app-release.apk"
    $debugApk = Join-Path $projectRoot "android-app\app\build\outputs\apk\debug\app-debug.apk"
    $ApkPath = if (Test-Path $signedRelease) { $signedRelease } else { $debugApk }
}

if (-not (Test-Path $ApkPath)) {
    throw "No se encontró el APK en: $ApkPath. Ejecuta primero build-apk.ps1."
}

$target = "${TvBoxIp}:${Port}"
Write-Host "1. Conectando al TV Box por Wi-Fi ($target)..." -ForegroundColor Cyan
& $adbExe connect $target

Write-Host "2. Comprobando versión real de Android en el TV Box..." -ForegroundColor Cyan
$releaseVer = (& $adbExe -s $target shell getprop ro.build.version.release).Trim()
$sdkInt = (& $adbExe -s $target shell getprop ro.build.version.sdk).Trim()
$model = (& $adbExe -s $target shell getprop ro.product.model).Trim()
Write-Host "   Dispositivo: $model | Android $releaseVer | SDK_INT real: $sdkInt" -ForegroundColor Yellow

Write-Host "3. Transfiriendo e instalando APK: $ApkPath" -ForegroundColor Cyan
& $adbExe -s $target install -r $ApkPath
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "4. Instalación completada correctamente." -ForegroundColor Green
Write-Host "   Abre 'Alexa TV Controller' en tu TV Box y completa la pestaña Permisos." -ForegroundColor Green

if ($FollowLogs) {
    Write-Host "`nMostrando logs en vivo (Ctrl+C para salir)..." -ForegroundColor Cyan
    & $adbExe -s $target logcat -v time TvAccessibilityService:I TvMediaNotifListener:I BackendWebSocketClient:I DeviceConfigStore:I BootReceiver:I *:S
}
