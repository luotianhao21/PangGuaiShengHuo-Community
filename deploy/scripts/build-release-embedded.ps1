#requires -Version 5.1
<#
.SYNOPSIS
    Build the PUBLIC release APK that carries the upstream signing configuration embedded.

.DESCRIPTION
    One process, two credential sources, no secrets on any command line:

      1. dot-sources deploy\scripts\release-signing-env.ps1   -> PANGGUAI_KEYSTORE_*
      2. dot-sources deploy\scripts\upstream-operator-env.ps1 -> PANGGUAI_UPSTREAM_*  + embedded switch
      3. removes stale generated sources/build outputs that could carry the previous values
      4. runs `:app:assembleRelease --no-daemon --no-build-cache` with the embedded switch
      5. copies the APK to dist\PangGuaiShengHuo-Community-<version>.apk and runs verify_release_apk.ps1
      6. wipes the generated/intermediate artifacts that contain the embedded secrets,
         keeping only the signed APK in dist\

    It never prints a secret, never touches git and never uploads anything.

.PARAMETER Version
    Output name; default 0.1.2. Must match versionName in app/build.gradle.kts.

.PARAMETER UpstreamDir
    Passed through to upstream-operator-env.ps1.

.PARAMETER SkipClean
    Skip the pre-build cleanup (faster, but risks stale generated BuildConfig).

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File deploy\scripts\build-release-embedded.ps1
#>
[CmdletBinding()]
param(
    [string]$Version = '0.1.7',
    [string]$UpstreamDir = (Join-Path $env:USERPROFILE '.config\pangguai\upstream'),
    [switch]$SkipClean
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$repo = (Resolve-Path (Join-Path (Split-Path -Parent $MyInvocation.MyCommand.Path) '..\..')).Path
$scripts = Join-Path $repo 'deploy\scripts'
$apkOut = Join-Path $repo "dist\PangGuaiShengHuo-Community-v$Version.apk"

Write-Host "==> loading signing + upstream environment (values never printed)"
. (Join-Path $scripts 'release-signing-env.ps1')
. (Join-Path $scripts 'upstream-operator-env.ps1') -UpstreamDir $UpstreamDir

if (-not $env:PANGGUAI_KEYSTORE_FILE) { throw 'keystore environment missing' }
if (-not $env:PANGGUAI_UPSTREAM_APP_SECRET) { throw 'upstream environment missing' }
$env:PANGGUAI_EMBEDDED_UPSTREAM = 'true'

$generated = Join-Path $repo 'app\build\generated'
$intermediateBuildConfig = Join-Path $repo 'app\build\intermediates\build_config'
$releaseApkDir = Join-Path $repo 'app\build\outputs\apk\release'

if (-not $SkipClean) {
    Write-Host '==> removing stale generated sources / release outputs'
    foreach ($p in @($generated, $intermediateBuildConfig, $releaseApkDir)) {
        if (Test-Path $p) { Remove-Item $p -Recurse -Force -ErrorAction SilentlyContinue }
    }
}

& (Join-Path $scripts 'android-env.ps1') 2>&1 | Out-Null

Write-Host '==> gradle :app:assembleRelease (embedded upstream configuration)'
$gradle = Join-Path $repo '.tools\gradle\gradle-9.9.4\bin\gradle.bat'
$args = @(
    '-p', $repo, ':app:assembleRelease',
    '--no-daemon', '--no-build-cache', '--console=plain',
    '-Ppangguai.embeddedUpstream=true'
)
$prevEap = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
& $gradle @args 2>&1 | ForEach-Object { $_ } | Select-Object -Last 6
$gradleExit = $LASTEXITCODE
$ErrorActionPreference = $prevEap
if ($gradleExit -ne 0) { throw "gradle assembleRelease failed (exit $gradleExit)" }

$built = Join-Path $releaseApkDir 'app-release.apk'
if (-not (Test-Path $built)) { throw "release APK not produced at $built" }

New-Item -ItemType Directory -Force -Path (Join-Path $repo 'dist') | Out-Null
Copy-Item $built $apkOut -Force
$bytes = (Get-Item $apkOut).Length
$sha = (Get-FileHash $apkOut -Algorithm SHA256).Hash.ToLower()
Write-Host "==> artifact $apkOut"
Write-Host "    bytes  $bytes"
Write-Host "    sha256 $sha"

Write-Host '==> verify_release_apk.ps1'
& powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $scripts 'verify_release_apk.ps1') -Apk $apkOut
$verifyExit = $LASTEXITCODE
if ($verifyExit -ne 0) { throw "verify_release_apk.ps1 failed (exit $verifyExit)" }

# --- cleanup: drop anything generated that carries the embedded secrets ----------
Write-Host '==> cleaning generated artifacts that contain the embedded configuration'
$targets = @(
    (Join-Path $repo 'app\build\generated'),
    (Join-Path $repo 'app\build\intermediates\build_config'),
    (Join-Path $repo 'app\build\intermediates\compile_and_runtime_not_namespaced_r_class_jar\release'),
    (Join-Path $repo 'app\build\tmp\kotlin-classes\release'),
    (Join-Path $repo 'app\build\outputs\logs')
)
foreach ($t in $targets) {
    if (Test-Path $t) { Remove-Item $t -Recurse -Force -ErrorAction SilentlyContinue }
}

$env:PANGGUAI_UPSTREAM_APP_SECRET = $null
$env:PANGGUAI_UPSTREAM_LOCATION_SECRET = $null
$env:PANGGUAI_EMBEDDED_UPSTREAM = $null

Write-Host '==> done (signed APK kept in dist; generated sources with secrets removed)'
