param(
    [ValidateSet("debug", "release", "both")]
    [string]$Variant = "both"
)

$ErrorActionPreference = "Stop"

$jdkDir = Get-ChildItem "$env:LOCALAPPDATA\Android\jdk-17" -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
if ($jdkDir) {
    $env:JAVA_HOME = $jdkDir.FullName
    $env:PATH = "$($env:JAVA_HOME)\bin;$env:PATH"
}
if (-not $env:ANDROID_HOME -and (Test-Path "$env:LOCALAPPDATA\Android\Sdk")) {
    $env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
    $env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
}

$appRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..\android-app")
Set-Location $appRoot

$tasks = switch ($Variant) {
    "debug"   { @("assembleDebug") }
    "release" { @("assembleRelease") }
    "both"    { @("assembleDebug", "assembleRelease") }
}

Write-Host "Compilando variante(s): $($tasks -join ', ')" -ForegroundColor Cyan
& .\gradlew.bat @tasks
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$outputs = @(
    "app\build\outputs\apk\debug\app-debug.apk",
    "app\build\outputs\apk\release\app-release.apk",
    "app\build\outputs\apk\release\app-release-unsigned.apk"
)

Write-Host "`nAPKs generadas y sus hashes SHA-256:" -ForegroundColor Green
foreach ($rel in $outputs) {
    $full = Join-Path $appRoot $rel
    if (Test-Path $full) {
        $item = Get-Item $full
        $hash = (Get-FileHash -Path $full -Algorithm SHA256).Hash.ToLower()
        Write-Host (" - {0} ({1:N2} MB)" -f $item.FullName, ($item.Length / 1MB))
        Write-Host ("   SHA-256: {0}" -f $hash)
    }
}
