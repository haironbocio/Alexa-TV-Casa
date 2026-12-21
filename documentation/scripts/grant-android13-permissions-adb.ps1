param(
    [Parameter(Mandatory = $true)]
    [string]$TvBoxIp,

    [int]$Port = 5555
)

$ErrorActionPreference = "Stop"

$adb = Get-Command adb -ErrorAction SilentlyContinue
if ($adb) {
    $adbExe = $adb.Source
} else {
    $candidate = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
    if (-not (Test-Path $candidate)) {
        throw "No se encontró adb.exe en $candidate"
    }
    $adbExe = $candidate
}

$target = "${TvBoxIp}:${Port}"
Write-Host "1. Conectando al TV Box ($target)..." -ForegroundColor Cyan
& $adbExe connect $target

Write-Host "2. Leyendo información real del TV Box..." -ForegroundColor Cyan
$model = (& $adbExe -s $target shell getprop ro.product.model).Trim()
$release = (& $adbExe -s $target shell getprop ro.build.version.release).Trim()
$sdk = (& $adbExe -s $target shell getprop ro.build.version.sdk).Trim()
Write-Host "   Modelo: $model | Android $release | SDK_INT real: $sdk" -ForegroundColor Yellow

Write-Host "3. Concediendo permisos ocultos por el firmware OEM..." -ForegroundColor Cyan

# Permiso 1: POST_NOTIFICATIONS (Android 13+)
if ([int]$sdk -ge 33) {
    & $adbExe -s $target shell pm grant com.alexatv.controller android.permission.POST_NOTIFICATIONS 2>$null
}

# Permiso 2: Mostrar sobre otras apps (SYSTEM_ALERT_WINDOW - exención BAL)
& $adbExe -s $target shell appops set com.alexatv.controller SYSTEM_ALERT_WINDOW allow

# Permiso 3: Excluir de optimización de batería
& $adbExe -s $target shell dumpsys deviceidle whitelist +com.alexatv.controller

# Permiso 5: Acceso a Notificaciones (MediaSession PLAY_PAUSE)
if ([int]$sdk -ge 30) {
    & $adbExe -s $target shell cmd notification allow_listener com.alexatv.controller/com.alexatv.controller.services.TvMediaNotificationListenerService
} else {
    & $adbExe -s $target shell settings put secure enabled_notification_listeners com.alexatv.controller/com.alexatv.controller.services.TvMediaNotificationListenerService
}

# Permiso 6: Permitir instalar actualizaciones APK verificadas
& $adbExe -s $target shell appops set com.alexatv.controller REQUEST_INSTALL_PACKAGES allow

Write-Host "`n4. Verificación final:" -ForegroundColor Green
Write-Host " - SYSTEM_ALERT_WINDOW: " -NoNewline
(& $adbExe -s $target shell appops get com.alexatv.controller SYSTEM_ALERT_WINDOW).Trim()
Write-Host " - REQUEST_INSTALL_PACKAGES: " -NoNewline
(& $adbExe -s $target shell appops get com.alexatv.controller REQUEST_INSTALL_PACKAGES).Trim()
Write-Host " - ACCESSIBILITY SERVICES: " -NoNewline
(& $adbExe -s $target shell settings get secure enabled_accessibility_services).Trim()
Write-Host " - NOTIFICATION LISTENERS: " -NoNewline
(& $adbExe -s $target shell settings get secure enabled_notification_listeners).Trim()

Write-Host "`nListo. Ahora pulsa 'Comprobar' en la pestaña Permisos de Alexa TV Controller en el televisor." -ForegroundColor Green
