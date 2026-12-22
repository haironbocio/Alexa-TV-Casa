param(
    [Parameter(Mandatory = $true)]
    [int]$VersionCode,

    [Parameter(Mandatory = $true)]
    [string]$VersionName,

    [string]$Changelog = "Mejoras de estabilidad y compatibilidad.",

    [ValidateSet("debug", "release")]
    [string]$Variant = "debug",

    [string]$Repo = "haironbocio/Alexa-TV-Casa"
)

$ErrorActionPreference = "Stop"

# Añadir Git, GitHub CLI, JDK 17 y Android SDK al PATH de esta sesión
$extraPaths = @(
    "C:\Program Files\Git\cmd",
    "C:\Program Files\GitHub CLI"
) | Where-Object { Test-Path $_ }
$jdkDir = Get-ChildItem "$env:LOCALAPPDATA\Android\jdk-17" -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
if ($jdkDir) {
    $env:JAVA_HOME = $jdkDir.FullName
    $extraPaths += "$($env:JAVA_HOME)\bin"
}
if (-not $env:ANDROID_HOME -and (Test-Path "$env:LOCALAPPDATA\Android\Sdk")) {
    $env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
    $env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
}
if ($extraPaths.Count -gt 0) {
    $env:PATH = ($extraPaths -join ";") + ";" + $env:PATH
}

$projectRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
$androidRoot = Join-Path $projectRoot "android-app"
$gradleFile = Join-Path $androidRoot "app\build.gradle.kts"

# 1. Actualizar versionCode y versionName en app/build.gradle.kts
$gradleContent = Get-Content -Path $gradleFile -Raw
$gradleContent = [regex]::Replace($gradleContent, 'versionCode\s*=\s*\d+', "versionCode = $VersionCode")
$gradleContent = [regex]::Replace($gradleContent, 'versionName\s*=\s*"[^"]+"', "versionName = `"$VersionName`"")
Set-Content -Path $gradleFile -Value $gradleContent -Encoding UTF8 -NoNewline

# 2. Compilar APK
Set-Location $androidRoot
$task = if ($Variant -eq "release") { "assembleRelease" } else { "assembleDebug" }
Write-Host "Compilando $task (v$VersionName, código $VersionCode)..." -ForegroundColor Cyan
& .\gradlew.bat testDebugUnitTest $task
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$apkSource = if ($Variant -eq "release") {
    $signed = Join-Path $androidRoot "app\build\outputs\apk\release\app-release.apk"
    if (-not (Test-Path $signed)) {
        throw "No existe app-release.apk firmado. Configura android-app\keystore.properties o usa -Variant debug."
    }
    $signed
} else {
    Join-Path $androidRoot "app\build\outputs\apk\debug\app-debug.apk"
}

$assetName = "alexa-tv-controller-$VersionName.apk"
$tmpAsset = Join-Path $env:TEMP $assetName
Copy-Item -Path $apkSource -Destination $tmpAsset -Force
$sha256 = (Get-FileHash -Path $tmpAsset -Algorithm SHA256).Hash.ToLower()
$tag = "v$VersionName"
$downloadUrl = "https://github.com/$Repo/releases/download/$tag/$assetName"

# 3. Actualizar updates/latest.json
$manifestObj = [ordered]@{
    version_code = $VersionCode
    version_name = $VersionName
    apk_url      = $downloadUrl
    sha256       = $sha256
    changelog    = $Changelog
    mandatory    = $false
    published_at = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ssZ")
}
$manifestPath = Join-Path $projectRoot "updates\latest.json"
$jsonText = ($manifestObj | ConvertTo-Json -Depth 4) + "`n"
[System.IO.File]::WriteAllText($manifestPath, $jsonText, [System.Text.UTF8Encoding]::new($false))

# 4. Commit + Push a GitHub
Set-Location $projectRoot
git add "android-app/app/build.gradle.kts" "updates/latest.json"
git commit -m "chore(release): publish $tag (versionCode $VersionCode)"
git push origin main

# 5. Crear o actualizar Release en GitHub con la APK adjunta
$prevPref = $ErrorActionPreference
$ErrorActionPreference = "Continue"
gh release view $tag --repo $Repo *> $null
$releaseExists = ($LASTEXITCODE -eq 0)
$ErrorActionPreference = $prevPref
if ($releaseExists) {
    gh release upload $tag $tmpAsset --repo $Repo --clobber
} else {
    gh release create $tag $tmpAsset --repo $Repo --title "Alexa TV Controller $tag" --notes "$Changelog`n`nSHA-256: ``$sha256``"
}

Remove-Item -Path $tmpAsset -Force -ErrorAction SilentlyContinue
Write-Host "`nPUBLICADO EN GITHUB EXITOSAMENTE: $downloadUrl" -ForegroundColor Green
Write-Host "SHA-256: $sha256" -ForegroundColor Green
