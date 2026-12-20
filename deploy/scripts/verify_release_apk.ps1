#requires -Version 5.1
<#
.SYNOPSIS
    Verify a built release APK against the P0-1 signing requirements.

.DESCRIPTION
    Checks, and fails loudly on any mismatch:
      1. applicationId == io.github.luotianhao21.pangguai.community (no .debug suffix)
      2. versionCode == 1 and versionName == 0.1.0
      3. signer certificate is the release certificate (SHA-256 from deploy/signing/release-certificate.json),
         and is NOT CN=Android Debug
      4. v2 and v3 signature schemes are present (apksigner verify)
      5. the APK does not carry the `debug-fallback` signing mode literal

    Read-only: it never signs, installs or publishes anything.

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File deploy/scripts/verify_release_apk.ps1 `
        -Apk app/build/outputs/apk/release/app-release.apk
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Apk,
    [string]$RepoRoot
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

if (-not $RepoRoot) {
    $RepoRoot = (Resolve-Path (Join-Path (Split-Path -Parent $MyInvocation.MyCommand.Path) '..\..')).Path
}

$expect = Get-Content (Join-Path $RepoRoot 'deploy\signing\release-certificate.json') -Raw | ConvertFrom-Json
$aapt2 = Join-Path $RepoRoot '.tools\android-sdk\build-tools\37.0.0\aapt2.exe'
$apksigner = Join-Path $RepoRoot '.tools\android-sdk\build-tools\37.0.0\apksigner.bat'

if (-not (Test-Path $Apk)) { throw "APK not found: $Apk" }
if (-not (Test-Path $aapt2)) { throw "aapt2 not found: $aapt2" }
if (-not (Test-Path $apksigner)) { throw "apksigner not found: $apksigner" }

$failures = 0
function Check([string]$Name, [bool]$Pass, [string]$Detail) {
    if ($Pass) { Write-Host "  [ OK ] $Name — $Detail" }
    else { Write-Host "  [FAIL] $Name — $Detail" -ForegroundColor Red; $script:failures++ }
}

$apkInfo = Get-Item $Apk
$sha256 = (Get-FileHash $Apk -Algorithm SHA256).Hash.ToLower()
Write-Host "apk      $Apk"
Write-Host "bytes    $($apkInfo.Length)"
Write-Host "sha256   $sha256"
Write-Host ''

# --- 1/2. manifest facts ----------------------------------------------------
$prev = $ErrorActionPreference; $ErrorActionPreference = 'Continue'
$badging = (& $aapt2 dump badging $Apk 2>&1 | Out-String)
$ErrorActionPreference = $prev

$pkg = ([regex]::Match($badging, "package: name='([^']+)'")).Groups[1].Value
$vcode = ([regex]::Match($badging, "versionCode='([^']+)'")).Groups[1].Value
$vname = ([regex]::Match($badging, "versionName='([^']+)'")).Groups[1].Value

Check 'applicationId' ($pkg -eq $expect.required_apk_facts.applicationId) "$pkg (expected $($expect.required_apk_facts.applicationId))"
Check 'no .debug suffix' (-not $pkg.EndsWith('.debug')) $pkg
Check 'versionCode' ($vcode -eq "$($expect.required_apk_facts.versionCode)") "$vcode"
Check 'versionName' ($vname -eq $expect.required_apk_facts.versionName) "$vname"

# --- 3/4. signature ---------------------------------------------------------
$prev = $ErrorActionPreference; $ErrorActionPreference = 'Continue'
$sigOut = (& $apksigner verify --verbose --print-certs $Apk 2>&1 | Out-String)
$sigExit = $LASTEXITCODE
$ErrorActionPreference = $prev

Check 'apksigner verify exit' ($sigExit -eq 0) "exit $sigExit"
$schemes = @()
if ($sigOut -match 'Verified using v1 scheme[^:]*:\s*(true|false)') { if ($Matches[1] -eq 'true') { $schemes += 'v1' } }
if ($sigOut -match 'Verified using v2 scheme[^:]*:\s*(true|false)') { if ($Matches[1] -eq 'true') { $schemes += 'v2' } }
if ($sigOut -match 'Verified using v3 scheme[^:]*:\s*(true|false)') { if ($Matches[1] -eq 'true') { $schemes += 'v3' } }
Check 'v2 scheme' ($schemes -contains 'v2') ($schemes -join ',')
Check 'v3 scheme' ($schemes -contains 'v3') ($schemes -join ',')

$certDigests = [regex]::Matches($sigOut, 'certificate SHA-256 digest:\s*([0-9a-fA-F]{64})') | ForEach-Object { $_.Groups[1].Value.ToUpper() }
$expectedHex = ($expect.required_apk_facts.signer_sha256 -replace ':', '')
Check 'signer = release cert' ($certDigests -contains $expectedHex) ($certDigests -join ',')
Check 'signer != Android Debug' ($sigOut -notmatch 'CN=Android Debug') 'expected: no Android Debug certificate'
$dn = ([regex]::Match($sigOut, 'certificate DN:\s*(.+)')).Groups[1].Value.Trim()
Check 'certificate DN' ($dn -like '*PangGuai Community*') $dn

# --- 5. signing mode literal ------------------------------------------------
# Read classes*.dex straight from the archive: APKs produced with resource shrinking can
# contain duplicate zip entries, which ExtractToDirectory refuses.
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($Apk)
try {
    $dexHits = @()
    foreach ($entry in $zip.Entries) {
        if ($entry.FullName -notmatch '^classes[0-9]*\.dex$') { continue }
        $ms = New-Object System.IO.MemoryStream
        $stream = $entry.Open()
        try { $stream.CopyTo($ms) } finally { $stream.Dispose() }
        $text = [System.Text.Encoding]::ASCII.GetString($ms.ToArray())
        $ms.Dispose()
        if ($text.Contains('debug-fallback')) { $dexHits += $entry.FullName }
    }
    $detail = if ($dexHits.Count -gt 0) { $dexHits -join ',' } else { 'absent' }
    Check 'no debug-fallback literal' ($dexHits.Count -eq 0) $detail
}
finally {
    $zip.Dispose()
}

Write-Host ''
if ($failures -eq 0) { Write-Host 'RESULT: PASS'; exit 0 }
Write-Host "RESULT: FAIL ($failures check(s))" -ForegroundColor Red
exit 1
