#requires -Version 5.1
<#
.SYNOPSIS
    Headless AVD smoke test: accel check -> boot -> screencap -> install APK -> launch -> crash scan.

.DESCRIPTION
    Runs exactly one boot attempt with hardware acceleration (if `emulator -accel-check`
    reports it usable) and, only if that attempt fails, exactly one attempt with
    `-accel off` (software). No retry loops, no system changes.

    Every artefact goes to .work/build/emulator/ and a JSON summary is written to
    .work/build/emulator/smoke-report.json.

.PARAMETER BootTimeoutSec
    Wall-clock budget for the accelerated attempt. Default 300.

.PARAMETER SoftwareBootTimeoutSec
    Wall-clock budget for the software-accel fallback. Default 900.

.PARAMETER ApkPath
    APK to install. Defaults to app/build/outputs/apk/debug/app-debug.apk, falling
    back to the toolchain smoke APK when the product APK is absent.

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File deploy/scripts/android-emulator-smoke.ps1
#>
[CmdletBinding()]
param(
    [string]$RepoRoot,
    [string]$AvdName = 'pangguai-qa',
    [int]$Port = 5580,
    [int]$BootTimeoutSec = 300,
    [int]$SoftwareBootTimeoutSec = 900,
    [switch]$SoftwareOnly,
    [string]$ApkPath
)

$ErrorActionPreference = 'Continue'
Set-StrictMode -Version Latest

if (-not $RepoRoot) {
    $scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
    $RepoRoot = (Resolve-Path (Join-Path $scriptDir '..\..')).Path
}

$SdkRoot   = Join-Path $RepoRoot '.tools\android-sdk'
$JdkHome   = Join-Path $RepoRoot '.tools\jdk\jdk-21.0.13.1+2'
$AvdHome   = Join-Path $RepoRoot '.work\build\avd'
$OutDir    = Join-Path $RepoRoot '.work\build\emulator'
$Emulator  = Join-Path $SdkRoot 'emulator\emulator.exe'
$Adb       = Join-Path $SdkRoot 'platform-tools\adb.exe'

New-Item -ItemType Directory -Force -Path $OutDir, (Join-Path $OutDir 'screens') | Out-Null

$env:JAVA_HOME         = $JdkHome
$env:ANDROID_HOME      = $SdkRoot
$env:ANDROID_SDK_ROOT  = $SdkRoot
$env:ANDROID_AVD_HOME  = $AvdHome
$env:ANDROID_USER_HOME = Join-Path $RepoRoot '.work\build\android-user'
$env:PATH              = "$JdkHome\bin;$SdkRoot\platform-tools;$SdkRoot\emulator;$env:PATH"

$Serial = "emulator-$Port"
$script:emulatorProcess = $null

# Windows shells commonly carry both NO_PROXY and no_proxy. Process.Start builds a
# case-insensitive environment dictionary and throws on such duplicates, so drop the
# extra variant for THIS process only (no machine/user environment is modified).
$seenEnv = @{}
foreach ($name in @([System.Environment]::GetEnvironmentVariables().Keys)) {
    $lower = $name.ToLowerInvariant()
    if ($seenEnv.ContainsKey($lower)) {
        [System.Environment]::SetEnvironmentVariable($name, $null, 'Process')
    }
    else {
        $seenEnv[$lower] = $true
    }
}
$report = [ordered]@{
    startedAt      = (Get-Date).ToString('o')
    avd            = $AvdName
    serial         = $Serial
    accelCheck     = $null
    mode           = $null
    bootSeconds    = $null
    bootCompleted  = $false
    screenshot     = $null
    screenshotSize = $null
    apk            = $null
    apkSha256      = $null
    installed        = $null
    launch           = $null
    applicationId    = $null
    launchActivity   = $null
    resumedActivity  = $null
    fatalExceptions= $null
    errors         = @()
}

function Write-Step([string]$Text) { Write-Host "==> $Text" -ForegroundColor Cyan }
function Add-Error([string]$Text) {
    $script:report.errors += $Text
    Write-Host "    ERROR: $Text" -ForegroundColor Red
}

function Invoke-Adb {
    param([string[]]$AdbArgs, [int]$TimeoutSec = 20)
    $out = & $Adb @AdbArgs 2>&1
    return ($out | Out-String).Trim()
}

function Wait-BootCompleted {
    param([int]$TimeoutSec)
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    while ($sw.Elapsed.TotalSeconds -lt $TimeoutSec) {
        if ($script:emulatorProcess -and $script:emulatorProcess.HasExited) {
            return @{ ok = $false; reason = "emulator exited (code $($script:emulatorProcess.ExitCode))" }
        }
        $state = (Invoke-Adb -AdbArgs @('-s', $Serial, 'get-state') -TimeoutSec 8)
        if ($state -match 'device') {
            $booted = (Invoke-Adb -AdbArgs @('-s', $Serial, 'shell', 'getprop', 'sys.boot_completed') -TimeoutSec 8)
            if ($booted.Trim() -eq '1') {
                return @{ ok = $true; seconds = [math]::Round($sw.Elapsed.TotalSeconds, 1) }
            }
        }
        Start-Sleep -Seconds 5
    }
    return @{ ok = $false; reason = "timeout after $TimeoutSec s" }
}

function Start-Attempt {
    param([string]$Mode, [string[]]$ExtraArgs, [int]$TimeoutSec)
    Write-Step "boot attempt: $Mode (timeout ${TimeoutSec}s)"
    $stdout = Join-Path $OutDir "emulator-$Mode.out.log"
    $stderr = Join-Path $OutDir "emulator-$Mode.err.log"
    $argList = @('-avd', $AvdName, '-port', "$Port", '-no-window', '-no-audio',
                 '-no-boot-anim', '-no-snapshot', '-no-snapshot-save',
                 '-gpu', 'swiftshader_indirect', '-no-metrics') + $ExtraArgs
    $script:emulatorProcess = Start-Process -FilePath $Emulator -ArgumentList $argList `
        -RedirectStandardOutput $stdout -RedirectStandardError $stderr -PassThru -WindowStyle Hidden
    $report.mode = $Mode
    $result = Wait-BootCompleted -TimeoutSec $TimeoutSec
    if (-not $result.ok) {
        Add-Error "[$Mode] $($result.reason)"
        try { Invoke-Adb -AdbArgs @('-s', $Serial, 'emu', 'kill') | Out-Null } catch { }
        Start-Sleep -Seconds 3
        if (-not $script:emulatorProcess.HasExited) { Stop-Process -Id $script:emulatorProcess.Id -Force -ErrorAction SilentlyContinue }
        $tail = (Get-Content $stderr -Tail 12 -ErrorAction SilentlyContinue) | Out-String
        if ($tail.Trim()) { Add-Error "[$Mode] stderr: $($tail.Trim())" }
    }
    return $result
}

# --- 0. accel probe ---------------------------------------------------------
Write-Step 'emulator -accel-check'
$accel = (& cmd /c "`"$Emulator`" -accel-check 2>&1" | Out-String).Trim()
$report.accelCheck = $accel
Write-Host ($accel -split "`n" | Select-Object -First 6 | Out-String)

$accelUsable = ($accel -match 'is installed and usable') -or ($accel -match 'HAXM is installed') -or ($accel -match 'AEHD') -or ($accel -match 'WHPX')

# --- 1. hardware attempt (A) ------------------------------------------------
if (-not $SoftwareOnly -and $accelUsable) {
    $r = Start-Attempt -Mode 'hwaccel' -ExtraArgs @('-accel', 'auto') -TimeoutSec $BootTimeoutSec
    if ($r.ok) {
        $report.bootSeconds = $r.seconds
        $report.bootCompleted = $true
    }
}

# --- 2. software fallback (B) ----------------------------------------------
if (-not $report.bootCompleted) {
    if ($SoftwareOnly -or $accelUsable) { Write-Step 'hardware attempt not usable — trying software acceleration once' }
    $r = Start-Attempt -Mode 'software' -ExtraArgs @('-accel', 'off') -TimeoutSec $SoftwareBootTimeoutSec
    if ($r.ok) {
        $report.bootSeconds = $r.seconds
        $report.bootCompleted = $true
    }
}

# --- 3. give up (C) ---------------------------------------------------------
if (-not $report.bootCompleted) {
    Write-Step 'RESULT: BLOCKED — no emulator boot'
    $report.errors += 'no boot in any acceleration mode'
    & adb devices 2>$null | Out-Null
    $report | ConvertTo-Json -Depth 6 | Set-Content (Join-Path $OutDir 'smoke-report.json') -Encoding utf8
    Write-Host ($report | ConvertTo-Json -Depth 6)
    exit 3
}

Write-Step "booted in $($report.bootSeconds) s (mode: $($report.mode))"

# --- 4. screenshot ----------------------------------------------------------
Write-Step 'screencap'
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$png = Join-Path $OutDir "screens\boot-$stamp.png"
# cmd redirection keeps the PNG byte stream intact (PowerShell would decode it as text).
& cmd /c "`"$Adb`" -s $Serial exec-out screencap -p > `"$png`" 2>NUL"
if (Test-Path $png) {
    $info = Get-Item $png
    if ($info.Length -gt 1024) {
        $report.screenshot = $png
        $report.screenshotSize = $info.Length
        Write-Host "    $png ($($info.Length) bytes)"
    }
    else { Add-Error "screencap produced $($info.Length) bytes" }
}
else { Add-Error 'screencap failed' }

# --- 5. APK -----------------------------------------------------------------
if (-not $ApkPath) {
    $product = Join-Path $RepoRoot 'app\build\outputs\apk\debug\app-debug.apk'
    $fallback = Join-Path $RepoRoot '.work\build\smoke\app\build\outputs\apk\debug\app-debug.apk'
    if (Test-Path $product) { $ApkPath = $product } elseif (Test-Path $fallback) { $ApkPath = $fallback }
}
if ($ApkPath -and (Test-Path $ApkPath)) {
    $report.apk = $ApkPath
    $report.apkSha256 = (Get-FileHash $ApkPath -Algorithm SHA256).Hash.ToLower()
    Write-Step "install $ApkPath"
    $install = (Invoke-Adb -AdbArgs @('-s', $Serial, 'install', '-r', '-t', $ApkPath) -TimeoutSec 180)
    $report.install = $install
    Write-Host ($install -split "`n" | Select-Object -Last 2 | Out-String)

    if ($install -match 'Success') {
        # The debug variant carries an applicationIdSuffix, so the launcher component is
        # <applicationId>/<namespace>.MainActivity — resolve it from the APK itself.
        $aapt = Join-Path $SdkRoot 'build-tools\37.0.0\aapt2.exe'
        $badging = (& cmd /c "`"$aapt`" dump badging `"$ApkPath`" 2>&1") | Out-String
        $pkgName = ([regex]::Match($badging, "package: name='([^']+)'")).Groups[1].Value
        $actName = ([regex]::Match($badging, "launchable-activity: name='([^']+)'")).Groups[1].Value
        $report.applicationId = $pkgName
        $report.launchActivity = $actName
        Write-Step "launch $pkgName/$actName"
        $launch = (Invoke-Adb -AdbArgs @('-s', $Serial, 'shell', 'am', 'start', '-W', '-n', "$pkgName/$actName") -TimeoutSec 60)
        $report.launch = $launch
        Start-Sleep -Seconds 6
        $resumed = (Invoke-Adb -AdbArgs @('-s', $Serial, 'shell', 'dumpsys', 'activity', 'activities'))
        $m = [regex]::Match($resumed, '(?:mResumedActivity|topResumedActivity)[^\n]*')
        $report.resumedActivity = if ($m.Success) { $m.Value.Trim() } else { $null }
        $focus = (Invoke-Adb -AdbArgs @('-s', $Serial, 'shell', 'dumpsys', 'window'))
        $fm = [regex]::Match($focus, 'mCurrentFocus[^\n]*')
        $report.currentFocus = if ($fm.Success) { $fm.Value.Trim() } else { $null }
        $crash = (Invoke-Adb -AdbArgs @('-s', $Serial, 'logcat', '-d', '-b', 'crash', '-t', '120'))
        $report.fatalExceptions = if ($crash -match 'FATAL EXCEPTION') { ($crash -split "`n" | Select-Object -First 40) -join "`n" } else { $null }
        $second = Join-Path $OutDir "screens\app-$stamp.png"
        & cmd /c "`"$Adb`" -s $Serial exec-out screencap -p > `"$second`" 2>NUL"
        if (Test-Path $second) { Write-Host "    $second ($((Get-Item $second).Length) bytes)" }
    }
}
else { Add-Error 'no APK found to install' }

# --- 6. shutdown ------------------------------------------------------------
Write-Step 'shutdown'
Invoke-Adb -AdbArgs @('-s', $Serial, 'emu', 'kill') | Out-Null
Start-Sleep -Seconds 4
if ($script:emulatorProcess -and -not $script:emulatorProcess.HasExited) {
    Stop-Process -Id $script:emulatorProcess.Id -Force -ErrorAction SilentlyContinue
}

$report | ConvertTo-Json -Depth 6 | Set-Content (Join-Path $OutDir 'smoke-report.json') -Encoding utf8
Write-Host ''
Write-Host ($report | ConvertTo-Json -Depth 6)
if ($report.install -match 'Success' -and -not $report.fatalExceptions) { exit 0 } else { exit 1 }
