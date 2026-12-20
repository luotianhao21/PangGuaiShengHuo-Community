#requires -Version 5.1
<#
.SYNOPSIS
    Create the PangGuai release signing keystore in a protected directory OUTSIDE the repository.

.DESCRIPTION
    Produces, next to the user profile (never inside the repo):
        %USERPROFILE%\.config\pangguai\signing\pangguai-release.p12   PKCS#12 keystore (RSA 4096)
        %USERPROFILE%\.config\pangguai\signing\credentials.env       0600-equivalent, owner-only ACL
        %USERPROFILE%\.config\pangguai\signing\certificate.txt        public certificate (DER->PEM)

    Security properties:
      * the password is generated with the platform CSPRNG and is NEVER printed, logged or
        passed on a command line — keytool reads it through -storepass:env/-keypass:env;
      * the signing directory has inheritance removed and only the current user granted;
      * the script refuses to overwrite an existing keystore unless -Force is given;
      * only public facts (alias, fingerprint, validity) are written to the console/output.

.PARAMETER SigningDir
    Protected directory. Default: $env:USERPROFILE\.config\pangguai\signing

.PARAMETER Alias
    Key alias. Default: pangguai-release

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File deploy/scripts/create-release-keystore.ps1
#>
[CmdletBinding()]
param(
    [string]$SigningDir = (Join-Path $env:USERPROFILE '.config\pangguai\signing'),
    [string]$Alias = 'pangguai-release',
    [int]$KeySize = 4096,
    [int]$ValidityDays = 10000,
    [string]$DName = 'CN=PangGuai Community, OU=Release Engineering, O=PangGuaiShengHuo-Community, L=Beijing, ST=Beijing, C=CN',
    [switch]$Force
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$repoRoot = (Resolve-Path (Join-Path (Split-Path -Parent $MyInvocation.MyCommand.Path) '..\..')).Path
$keytool = Join-Path $repoRoot '.tools\jdk\jdk-21.0.13.1+2\bin\keytool.exe'
if (-not (Test-Path $keytool)) { throw "keytool not found at $keytool (run setup-android-toolchain.ps1 first)" }

$keystore = Join-Path $SigningDir 'pangguai-release.p12'
$credFile = Join-Path $SigningDir 'credentials.env'
$certFile = Join-Path $SigningDir 'certificate.pem'

if ((Test-Path $keystore) -and -not $Force) {
    throw "keystore already exists: $keystore (pass -Force to regenerate; existing releases would lose their update path)"
}

# --- protected directory ----------------------------------------------------
New-Item -ItemType Directory -Force -Path $SigningDir | Out-Null
$user = "$env:USERDOMAIN\$env:USERNAME"
& icacls.exe $SigningDir /inheritance:r /grant:r "${user}:(OI)(CI)F" | Out-Null
if ($LASTEXITCODE -ne 0) { throw "icacls failed on $SigningDir (exit $LASTEXITCODE)" }

# --- CSPRNG password (never leaves memory except into env + credential file) -
function New-StrongPassword([int]$Length = 48) {
    $alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%^&*-_=+'
    $bytes = New-Object byte[] ($Length * 4)
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    $sb = New-Object System.Text.StringBuilder
    for ($i = 0; $i -lt $Length; $i++) {
        $v = [BitConverter]::ToUInt32($bytes, ($i * 4) % ($bytes.Length - 3))
        [void]$sb.Append($alphabet[[int]($v % $alphabet.Length)])
    }
    return $sb.ToString()
}

$password = New-StrongPassword 48
$env:PANGGUAI_KEYSTORE_PASSWORD = $password
$env:PANGGUAI_KEY_PASSWORD = $password

# keytool writes progress to stderr; with $ErrorActionPreference='Stop' PowerShell turns
# that into NativeCommandError and aborts. Run native tools with Continue and inspect
# $LASTEXITCODE ourselves.
function Invoke-Native {
    param([string]$Exe, [string[]]$Arguments)
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $out = & $Exe @Arguments 2>&1 | Out-String
        return [pscustomobject]@{ Output = $out; ExitCode = $LASTEXITCODE }
    }
    finally { $ErrorActionPreference = $prev }
}

try {
    Write-Host "==> keytool -genkeypair ($Alias, RSA $KeySize, $ValidityDays days)"
    $genArgs = @(
        '-genkeypair', '-v',
        '-keystore', $keystore,
        '-storetype', 'PKCS12',
        '-alias', $Alias,
        '-keyalg', 'RSA',
        '-keysize', "$KeySize",
        '-sigalg', 'SHA256withRSA',
        '-validity', "$ValidityDays",
        '-dname', $DName,
        '-storepass:env', 'PANGGUAI_KEYSTORE_PASSWORD',
        '-keypass:env', 'PANGGUAI_KEY_PASSWORD',
        '-noprompt'
    )
    $gen = Invoke-Native $keytool $genArgs
    if ($gen.ExitCode -ne 0) { throw "keytool -genkeypair failed (exit $($gen.ExitCode)):`n$($gen.Output)" }

    Write-Host "==> keytool -list -v (read back identity)"
    $list = Invoke-Native $keytool @('-list', '-v', '-keystore', $keystore, '-alias', $Alias,
        '-storepass:env', 'PANGGUAI_KEYSTORE_PASSWORD')
    if ($list.ExitCode -ne 0) { throw "keytool -list failed (exit $($list.ExitCode)):`n$($list.Output)" }
    $listLog = $list.Output

    $sha256 = ([regex]::Match($listLog, 'SHA256:\s*([0-9A-F:]{95})')).Groups[1].Value
    if (-not $sha256) { throw 'could not parse the SHA-256 fingerprint from keytool output' }
    $owner = ([regex]::Match($listLog, 'Owner:\s*(.+)')).Groups[1].Value.Trim()
    $validFrom = ([regex]::Match($listLog, 'Valid from:\s*(.+?) until')).Groups[1].Value.Trim()
    $validUntil = ([regex]::Match($listLog, 'until:\s*(.+)')).Groups[1].Value.Trim()
    $sigAlg = ([regex]::Match($listLog, 'Signature algorithm name:\s*(.+)')).Groups[1].Value.Trim()

    Write-Host "==> export certificate (public)"
    $exp = Invoke-Native $keytool @('-exportcert', '-rfc', '-alias', $Alias, '-keystore', $keystore,
        '-storepass:env', 'PANGGUAI_KEYSTORE_PASSWORD', '-file', $certFile)
    if ($exp.ExitCode -ne 0) { throw "keytool -exportcert failed (exit $($exp.ExitCode)):`n$($exp.Output)" }

    # --- credential file (owner-only) --------------------------------------
    $lines = @(
        '# PangGuai release signing credentials — DO NOT COMMIT, DO NOT PASTE INTO CHAT',
        '# Consumed by deploy/scripts/release-signing-env.ps1 (sets process env vars only).',
        "PANGGUAI_KEYSTORE_FILE=$keystore",
        "PANGGUAI_KEY_ALIAS=$Alias",
        "PANGGUAI_KEYSTORE_PASSWORD=$password",
        "PANGGUAI_KEY_PASSWORD=$password",
        "PANGGUAI_CERT_SHA256=$sha256",
        "PANGGUAI_CERT_SUBJECT=$owner",
        "PANGGUAI_CERT_VALID_UNTIL=$validUntil",
        "PANGGUAI_KEYSTORE_CREATED=$([DateTime]::UtcNow.ToString('o'))"
    )
    Set-Content -Path $credFile -Value $lines -Encoding ascii
    & icacls.exe $credFile /inheritance:r /grant:r "${user}:F" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "icacls failed on $credFile (exit $LASTEXITCODE)" }

    Write-Host ''
    Write-Host 'keystore created'
    Write-Host "  keystore   $keystore"
    Write-Host "  alias      $Alias"
    Write-Host "  subject    $owner"
    Write-Host "  sigalg     $sigAlg"
    Write-Host "  valid      $validFrom -> $validUntil"
    Write-Host "  SHA-256    $sha256"
    Write-Host "  creds      $credFile (owner-only ACL; password never printed)"
}
finally {
    Remove-Item Env:PANGGUAI_KEYSTORE_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:PANGGUAI_KEY_PASSWORD -ErrorAction SilentlyContinue
    $password = $null
}
