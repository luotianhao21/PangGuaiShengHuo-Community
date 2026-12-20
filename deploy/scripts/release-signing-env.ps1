#requires -Version 5.1
<#
.SYNOPSIS
    Load the release signing credentials into the CURRENT process environment.

.DESCRIPTION
    Reads %USERPROFILE%\.config\pangguai\signing\credentials.env and exports
        PANGGUAI_KEYSTORE_FILE / PANGGUAI_KEY_ALIAS / PANGGUAI_KEYSTORE_PASSWORD / PANGGUAI_KEY_PASSWORD
    so Gradle (app/build.gradle.kts) can sign the release variant.

    The password is never written to the console, a log or a command line. Dot-source it so the
    variables stay in your shell:

        . deploy\scripts\release-signing-env.ps1
        gradle -p . :app:assembleRelease

    Nothing is persisted: closing the shell drops the values again.
#>
[CmdletBinding()]
param(
    [string]$SigningDir = (Join-Path $env:USERPROFILE '.config\pangguai\signing')
)

$ErrorActionPreference = 'Stop'

$credFile = Join-Path $SigningDir 'credentials.env'
if (-not (Test-Path $credFile)) {
    throw "credentials not found: $credFile (run deploy/scripts/create-release-keystore.ps1 first)"
}

$values = @{}
foreach ($line in Get-Content $credFile) {
    if ($line -match '^\s*#' -or $line -notmatch '=') { continue }
    $name, $value = $line.Split('=', 2)
    $values[$name.Trim()] = $value
}

foreach ($required in @('PANGGUAI_KEYSTORE_FILE', 'PANGGUAI_KEY_ALIAS', 'PANGGUAI_KEYSTORE_PASSWORD', 'PANGGUAI_KEY_PASSWORD')) {
    if (-not $values.ContainsKey($required) -or [string]::IsNullOrEmpty($values[$required])) {
        throw "credentials file is missing $required"
    }
}

if (-not (Test-Path $values['PANGGUAI_KEYSTORE_FILE'])) {
    throw "keystore file referenced by the credentials does not exist: $($values['PANGGUAI_KEYSTORE_FILE'])"
}

$env:PANGGUAI_KEYSTORE_FILE = $values['PANGGUAI_KEYSTORE_FILE']
$env:PANGGUAI_KEY_ALIAS = $values['PANGGUAI_KEY_ALIAS']
$env:PANGGUAI_KEYSTORE_PASSWORD = $values['PANGGUAI_KEYSTORE_PASSWORD']
$env:PANGGUAI_KEY_PASSWORD = $values['PANGGUAI_KEY_PASSWORD']

Write-Host 'release signing environment loaded'
Write-Host "  keystore $($env:PANGGUAI_KEYSTORE_FILE)"
Write-Host "  alias    $($env:PANGGUAI_KEY_ALIAS)"
Write-Host "  cert     $($values['PANGGUAI_CERT_SHA256'])"
Write-Host "  password (not shown, length $($env:PANGGUAI_KEYSTORE_PASSWORD.Length))"
