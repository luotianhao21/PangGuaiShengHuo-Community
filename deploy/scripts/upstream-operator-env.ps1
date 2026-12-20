#requires -Version 5.1
<#
.SYNOPSIS
    Load the upstream (official PangGuai) signing secrets into the CURRENT process only.

.DESCRIPTION
    Reads an external, ACL-restricted credentials file and exports

        PANGGUAI_UPSTREAM_APP_SECRET
        PANGGUAI_UPSTREAM_LOCATION_SECRET
        PANGGUAI_EMBEDDED_UPSTREAM=true        (release build switch)

    Nothing is printed, logged or written: the file is only read, the values live in the
    process environment, and the report shows key NAMES, lengths and the ACL verdict only.

    Dot-source it so the variables survive the script call:

        . deploy\scripts\upstream-operator-env.ps1
        . deploy\scripts\build-release-embedded.ps1

.PARAMETER UpstreamDir
    Directory holding the credentials file. Default: %USERPROFILE%\.config\pangguai\upstream

.PARAMETER File
    File name inside -UpstreamDir. Default: credentials.env

.EXAMPLE
    . deploy\scripts\upstream-operator-env.ps1 -UpstreamDir D:\secure\pangguai
#>
[CmdletBinding()]
param(
    [string]$UpstreamDir = (Join-Path $env:USERPROFILE '.config\pangguai\upstream'),
    [string]$File = 'credentials.env'
)

$ErrorActionPreference = 'Stop'

$path = Join-Path $UpstreamDir $File
if (-not (Test-Path -LiteralPath $path)) {
    throw "upstream credentials not found: $path (ask the release operator to provision it; never commit it)"
}

$required = @('PANGGUAI_UPSTREAM_APP_SECRET', 'PANGGUAI_UPSTREAM_LOCATION_SECRET')
$values = @{}
$lineNo = 0
foreach ($line in Get-Content -LiteralPath $path) {
    $lineNo++
    if ($line -match '^\s*(#|$)') { continue }
    if ($line -notmatch '=') { throw "line $lineNo is not KEY=VALUE" }
    $key, $value = $line.Split('=', 2)
    $key = $key.Trim()
    if ($key -notmatch '^[A-Z0-9_]+$') { throw "line $lineNo has an invalid key name" }
    if ($value -match '[\x00-\x1F\x7F]') { throw "line $lineNo contains control characters" }
    if ($value -match '\s$' -or $value -match '^\s') { throw "line $lineNo has surrounding whitespace" }
    $values[$key] = $value
}

foreach ($key in $required) {
    if (-not $values.ContainsKey($key)) { throw "credentials file is missing $key" }
    $v = $values[$key]
    if ([string]::IsNullOrEmpty($v)) { throw "$key is empty" }
    if ($v.Length -lt 8 -or $v.Length -gt 256) { throw "$key has an implausible length (must be 8..256, same bound as the Gradle check)" }
    if ($v -match '[^\x21-\x7E]') { throw "$key must be printable ASCII without spaces" }
}

# --- ACL check: only the current user (and SYSTEM/Administrators) may read it ------
# Only examine the permission entries, never the path line (which contains "...\Users\...").
$user = "$env:USERDOMAIN\$env:USERNAME"
$aclLines = (& icacls.exe $path 2>&1 | Out-String) -split "`r?`n"
$entries = $aclLines | Where-Object {
    $_.Trim() -and
    $_ -notmatch '^[A-Za-z]:\\' -and
    $_ -notmatch 'Successfully processed' -and
    $_ -match ':'
}
$broad = @()
foreach ($principal in @('Everyone', 'Users', 'Authenticated Users')) {
    foreach ($entry in $entries) {
        if ($entry -match "(^|\s)($([regex]::Escape($principal))|BUILTIN\\\\$([regex]::Escape($principal))):") { $broad += $principal }
    }
}
$broad = @($broad | Select-Object -Unique)
if ($broad.Count -gt 0) {
    throw "credentials file is readable by $($broad -join ', '); restrict it with: icacls `"$path`" /inheritance:r /grant:r `"$user:F`""
}

$env:PANGGUAI_UPSTREAM_APP_SECRET = $values['PANGGUAI_UPSTREAM_APP_SECRET']
$env:PANGGUAI_UPSTREAM_LOCATION_SECRET = $values['PANGGUAI_UPSTREAM_LOCATION_SECRET']
$env:PANGGUAI_EMBEDDED_UPSTREAM = 'true'

Write-Host 'upstream operator environment loaded'
Write-Host "  source        $path"
Write-Host "  acl           owner-only (no Everyone/Users entries)"
Write-Host "  APP_SECRET    set (length $($env:PANGGUAI_UPSTREAM_APP_SECRET.Length), value not shown)"
Write-Host "  LOCATION_SECRET set (length $($env:PANGGUAI_UPSTREAM_LOCATION_SECRET.Length), value not shown)"
Write-Host '  embedded      PANGGUAI_EMBEDDED_UPSTREAM=true (release build only)'
