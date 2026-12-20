#requires -Version 5.1
<#
    QA emulator boot helper (headless, port 5580, AVD pangguai-qa).

    Mirrors deploy/scripts/android-emulator-smoke.ps1 environment handling:
    repo-local AVD home + SDK, one boot attempt with -accel auto, no snapshot,
    swiftshader_indirect, and a boot_completed poll. Logs land in .work/qa/emulator/.

    Usage:  powershell -NoProfile -ExecutionPolicy Bypass -File qa/scripts/start-emulator.ps1 [-BootTimeoutSec 420]
#>
[CmdletBinding()]
param(
    [string]$RepoRoot,
    [string]$AvdName = 'pangguai-qa',
    [int]$Port = 5580,
    [int]$BootTimeoutSec = 420
)

$ErrorActionPreference = 'Continue'
if (-not $RepoRoot) { $RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path }

$Sdk = Join-Path $RepoRoot '.tools\android-sdk'
$Jdk = Join-Path $RepoRoot '.tools\jdk\jdk-21.0.13.1+2'
$AvdHome = Join-Path $RepoRoot '.work\build\avd'
$UserHome = Join-Path $RepoRoot '.work\build\android-user'
$OutDir = Join-Path $RepoRoot '.work\qa\emulator'
$Emulator = Join-Path $Sdk 'emulator\emulator.exe'
$Adb = Join-Path $Sdk 'platform-tools\adb.exe'
$Serial = "emulator-$Port"
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

$env:JAVA_HOME = $Jdk
$env:ANDROID_HOME = $Sdk
$env:ANDROID_SDK_ROOT = $Sdk
$env:ANDROID_AVD_HOME = $AvdHome
$env:ANDROID_USER_HOME = $UserHome
$env:PATH = "$Jdk\bin;$Sdk\platform-tools;$Sdk\emulator;$env:PATH"

# Windows shells often define both NO_PROXY and no_proxy; Process.Start rejects the
# duplicate when building a case-insensitive environment block. Drop the extra variant
# for this process only.
$seen = @{}
foreach ($name in @([System.Environment]::GetEnvironmentVariables().Keys)) {
    $lower = $name.ToLowerInvariant()
    if ($seen.ContainsKey($lower)) { [System.Environment]::SetEnvironmentVariable($name, $null, 'Process') }
    else { $seen[$lower] = $true }
}

$accel = (& cmd /c "`"$Emulator`" -accel-check 2>&1" | Out-String).Trim()
Write-Host "ACCEL: $($accel -replace "`r`n", ' | ')"

$state = (& $Adb -s $Serial get-state 2>&1 | Out-String).Trim()
if ($state -eq 'device') {
    Write-Host "ALREADY_RUNNING $Serial"
    exit 0
}

$stdout = Join-Path $OutDir "emulator-$Port.out.log"
$stderr = Join-Path $OutDir "emulator-$Port.err.log"
$emuArgs = @('-avd', $AvdName, '-port', "$Port", '-no-window', '-no-audio', '-no-boot-anim',
    '-no-snapshot', '-no-snapshot-save', '-gpu', 'swiftshader_indirect', '-no-metrics',
    '-accel', 'auto')
$proc = Start-Process -FilePath $Emulator -ArgumentList $emuArgs -PassThru -WindowStyle Hidden `
    -RedirectStandardOutput $stdout -RedirectStandardError $stderr
Write-Host "EMULATOR_PID=$($proc.Id)"

$sw = [System.Diagnostics.Stopwatch]::StartNew()
$booted = $false
while ($sw.Elapsed.TotalSeconds -lt $BootTimeoutSec) {
    if ($proc.HasExited) { Write-Host "EMULATOR_EXITED code=$($proc.ExitCode)"; break }
    $st = (& $Adb -s $Serial get-state 2>&1 | Out-String).Trim()
    if ($st -match 'device') {
        $b = (& $Adb -s $Serial shell getprop sys.boot_completed 2>&1 | Out-String).Trim()
        if ($b -eq '1') { $booted = $true; break }
    }
    Start-Sleep -Seconds 5
}
Write-Host ("BOOT_COMPLETED={0} SECONDS={1:N1}" -f $booted, $sw.Elapsed.TotalSeconds)
if (-not $booted) {
    Write-Host '--- emulator stderr tail ---'
    Get-Content $stderr -Tail 30 -ErrorAction SilentlyContinue
    exit 3
}

& $Adb -s $Serial shell settings put global window_animation_scale 0 | Out-Null
& $Adb -s $Serial shell settings put global transition_animation_scale 0 | Out-Null
& $Adb -s $Serial shell settings put global animator_duration_scale 0 | Out-Null
& $Adb -s $Serial shell input keyevent 82 | Out-Null
Write-Host "DONE serial=$Serial"
exit 0
