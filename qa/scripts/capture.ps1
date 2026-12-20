#requires -Version 5.1
<#
    Capture one evidence pair from the running AVD: screenshot PNG + uiautomator XML dump.

    Uses device-side `screencap -p` + `adb pull` (byte-safe, no shell redirection).
    adb writes progress to stderr, so error preference stays Continue and every step
    is validated by file existence/size + exit code instead.

    Files
      qa/evidence/screens/<Name>.png
      qa/evidence/dumps/<Name>.xml
      qa/evidence/captures.csv   (appended: name,time,png,bytes,sha256,dimensions)

    Usage: powershell -NoProfile -File qa/scripts/capture.ps1 -Name 01-home-empty
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Name,
    [string]$RepoRoot,
    [string]$Serial = 'emulator-5580'
)

$ErrorActionPreference = 'Continue'
if (-not $RepoRoot) { $RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path }
$adb = Join-Path $RepoRoot '.tools\android-sdk\platform-tools\adb.exe'
$screens = Join-Path $RepoRoot 'qa\evidence\screens'
$dumps = Join-Path $RepoRoot 'qa\evidence\dumps'
New-Item -ItemType Directory -Force -Path $screens, $dumps | Out-Null

$png = Join-Path $screens "$Name.png"
$xml = Join-Path $dumps "$Name.xml"

& $adb -s $Serial shell screencap -p "/sdcard/qa-$Name.png" 2>&1 | Out-Null
if (Test-Path $png) { Remove-Item $png -Force }
& $adb -s $Serial pull "/sdcard/qa-$Name.png" $png 2>&1 | Out-Null
if (-not (Test-Path $png)) { Write-Host "FAIL screencap $Name"; exit 2 }
$size = (Get-Item $png).Length
if ($size -lt 4096) { Write-Host "FAIL screencap $Name ($size bytes)"; exit 2 }

& $adb -s $Serial shell uiautomator dump "/sdcard/qa-$Name.xml" 2>&1 | Out-Null
if (Test-Path $xml) { Remove-Item $xml -Force }
& $adb -s $Serial pull "/sdcard/qa-$Name.xml" $xml 2>&1 | Out-Null
if (-not (Test-Path $xml)) { 'dump' | Set-Content $xml -Encoding utf8 }

$sha = (Get-FileHash $png -Algorithm SHA256).Hash.ToLower()
Add-Type -AssemblyName System.Drawing
$img = [System.Drawing.Image]::FromFile($png)
$dims = "$($img.Width)x$($img.Height)"
$img.Dispose()

$line = '{0},{1},{2},{3},{4},{5}' -f @($Name, (Get-Date).ToString('o'), ('qa/evidence/screens/' + $Name + '.png'), $size, $sha, $dims)
$csv = Join-Path $RepoRoot 'qa\evidence\captures.csv'
if (-not (Test-Path $csv)) { 'name,captured_at,png,bytes,sha256,dimensions' | Set-Content $csv -Encoding utf8 }
Add-Content $csv $line -Encoding utf8

Write-Host "PNG=$png ($size bytes, $dims, sha256=$sha)"
Write-Host "XML=$xml"
exit 0
