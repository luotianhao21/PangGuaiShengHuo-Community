#requires -Version 5.1
<#
.SYNOPSIS
    Repository-local Android emulator + AVD provisioning (no system-wide changes).

.DESCRIPTION
    Installs the `emulator` package and one x86_64 system image into
    .tools/android-sdk, then creates an isolated AVD under .work/build/avd.

    Isolation guarantees:
      * ANDROID_AVD_HOME / ANDROID_USER_HOME point inside the repository, so
        %USERPROFILE%\.android\avd is never written and existing AVDs are never
        touched.
      * Nothing is installed system-wide; no Windows optional feature, driver,
        registry value or PATH entry is modified.
      * Re-running is idempotent: an installed package or an existing AVD is
        reused as-is.

.PARAMETER AvdName
    AVD name. Default: pangguai-qa

.PARAMETER SystemImage
    Default: system-images;android-35;google_apis;x86_64

.PARAMETER Device
    avdmanager device profile. Default: pixel_6

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File deploy/scripts/android-emulator-setup.ps1
#>
[CmdletBinding()]
param(
    [string]$RepoRoot,
    [string]$AvdName = 'pangguai-qa',
    [string]$SystemImage = 'system-images;android-35;google_apis;x86_64',
    [string]$Device = 'pixel_6'
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

if (-not $RepoRoot) {
    $scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
    $RepoRoot = (Resolve-Path (Join-Path $scriptDir '..\..')).Path
}

$SdkRoot  = Join-Path $RepoRoot '.tools\android-sdk'
$JdkHome  = Join-Path $RepoRoot '.tools\jdk\jdk-21.0.13.1+2'
$AvdHome  = Join-Path $RepoRoot '.work\build\avd'
$UserHome = Join-Path $RepoRoot '.work\build\android-user'

function Write-Step([string]$Text) { Write-Host "==> $Text" -ForegroundColor Cyan }

New-Item -ItemType Directory -Force -Path $AvdHome, $UserHome | Out-Null

$env:JAVA_HOME        = $JdkHome
$env:ANDROID_HOME     = $SdkRoot
$env:ANDROID_SDK_ROOT = $SdkRoot
$env:ANDROID_AVD_HOME = $AvdHome
$env:ANDROID_USER_HOME = $UserHome
$env:PATH             = "$JdkHome\bin;$SdkRoot\platform-tools;$SdkRoot\emulator;$SdkRoot\cmdline-tools\latest\bin;$env:PATH"

$sdkmanager  = Join-Path $SdkRoot 'cmdline-tools\latest\bin\sdkmanager.bat'
$avdmanager  = Join-Path $SdkRoot 'cmdline-tools\latest\bin\avdmanager.bat'
$emulatorExe = Join-Path $SdkRoot 'emulator\emulator.exe'
$imageDir    = Join-Path $SdkRoot ('system-images\' + (($SystemImage -split ';')[1..3] -join '\'))

if (-not (Test-Path $sdkmanager)) { throw "sdkmanager not found: $sdkmanager" }
if (-not (Test-Path $avdmanager)) { throw "avdmanager not found: $avdmanager" }
if (-not (Test-Path $JdkHome))    { throw "JDK not found: $JdkHome" }

# --- 1. packages ------------------------------------------------------------
$needInstall = (-not (Test-Path $emulatorExe)) -or (-not (Test-Path (Join-Path $imageDir 'system.img')))
if ($needInstall) {
    Write-Step "install SDK packages: emulator, $SystemImage"
    # sdkmanager writes progress to stdout; keep Stop mode from treating its
    # stderr banner as a terminating error.
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    & cmd /c "`"$sdkmanager`" --sdk_root=`"$SdkRoot`" emulator `"$SystemImage`""
    $code = $LASTEXITCODE
    $ErrorActionPreference = $previous
    if ($code -ne 0) { throw "sdkmanager failed with exit $code" }
}
else {
    Write-Host '    emulator + system image already present'
}

if (-not (Test-Path $emulatorExe)) { throw "emulator.exe missing after install" }
if (-not (Test-Path (Join-Path $imageDir 'system.img'))) { throw "system image incomplete: $imageDir" }

# --- 2. AVD -----------------------------------------------------------------
$avdPath = Join-Path $AvdHome ($AvdName + '.avd')
$iniPath = Join-Path $AvdHome ($AvdName + '.ini')
if (-not (Test-Path (Join-Path $avdPath 'config.ini'))) {
    Write-Step "create AVD $AvdName -> $avdPath"
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    'no' | & cmd /c "`"$avdmanager`" create avd -n `"$AvdName`" -k `"$SystemImage`" -d `"$Device`" --path `"$avdPath`" --force"
    $code = $LASTEXITCODE
    $ErrorActionPreference = $previous
    if ($code -ne 0) { throw "avdmanager failed with exit $code" }
}
else {
    Write-Host "    AVD already exists: $avdPath"
}

# --- 3. headless / software-GPU hardening -----------------------------------
$configPath = Join-Path $avdPath 'config.ini'
$overrides = [ordered]@{
    'hw.gpu.enabled'          = 'yes'
    'hw.gpu.mode'             = 'swiftshader_indirect'
    'hw.audioInput'           = 'no'
    'hw.audioOutput'          = 'no'
    'hw.camera.back'          = 'none'
    'hw.camera.front'         = 'none'
    'hw.ramSize'              = '2048'
    'disk.dataPartition.size' = '4G'
    'showDeviceFrame'         = 'no'
    'skin.dynamic'            = 'yes'
    'hw.keyboard'             = 'yes'
}
$lines = Get-Content $configPath
foreach ($key in $overrides.Keys) {
    $value = $overrides[$key]
    if ($lines -match "^$([regex]::Escape($key))=") {
        $lines = $lines -replace "^$([regex]::Escape($key))=.*$", "$key=$value"
    }
    else {
        $lines += "$key=$value"
    }
}
Set-Content -Path $configPath -Value $lines -Encoding utf8

# --- 4. report --------------------------------------------------------------
$emuVersion = (& cmd /c "`"$emulatorExe`" -version 2>&1" | Select-Object -First 2) -join ' | '
$sizeMb = [math]::Round(((Get-ChildItem $avdPath -Recurse -File | Measure-Object Length -Sum).Sum + (Get-ChildItem $imageDir -Recurse -File | Measure-Object Length -Sum).Sum) / 1MB, 1)
Write-Step 'ready'
Write-Host "    emulator     $emuVersion"
Write-Host "    system image $SystemImage ($imageDir)"
Write-Host "    AVD          $AvdName -> $avdPath"
Write-Host "    avd ini      $iniPath"
Write-Host "    disk         image+avd ~ $sizeMb MB"
Write-Host "    env          ANDROID_AVD_HOME=$AvdHome ; ANDROID_USER_HOME=$UserHome"
Write-Host ''
Write-Host 'Next: deploy/scripts/android-emulator-smoke.ps1 (accel check -> boot -> screencap -> install -> launch)'
