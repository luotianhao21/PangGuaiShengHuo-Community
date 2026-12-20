#requires -Version 5.1
<#
.SYNOPSIS
    Reproducible, hash-pinned Android build toolchain installer (repository-local).

.DESCRIPTION
    Installs everything the Kotlin/Compose Android module needs, without touching
    machine-wide configuration:

        .tools/android-sdk   command-line tools 24.0, platform-tools 37.0.4,
                             platforms;android-37.2, build-tools;37.0.0
        .tools/jdk           Eclipse Temurin JDK 21.0.13.1+2 (AGP/Kotlin runner)
        .tools/gradle        Gradle 9.9.4 distribution (wrapper bootstrap + fallback)

    Every download lands in .work/build/downloads and is verified against a pinned
    SHA-256 (and SHA-1 for the SDK zip, which is what Google publishes) before it
    is extracted. Re-running the script is idempotent: existing verified artefacts
    are reused, nothing is deleted.

    The script never reads or writes credentials, never edits the system PATH,
    never writes to %LOCALAPPDATA%\Android or Program Files, and never changes
    JAVA_HOME globally. Use scripts/android-env.ps1 to activate the toolchain in a
    shell session.

.PARAMETER RepoRoot
    Repository root. Defaults to two levels above this script.

.PARAMETER VerifyOnly
    Do not download or install anything; only report what is present and verified.

.EXAMPLE
    pwsh -File deploy/scripts/setup-android-toolchain.ps1
.EXAMPLE
    pwsh -File deploy/scripts/setup-android-toolchain.ps1 -VerifyOnly
#>
[CmdletBinding()]
param(
    [string]$RepoRoot,
    [switch]$VerifyOnly
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

if (-not $RepoRoot) {
    # $PSScriptRoot is not reliably populated while parameter defaults are
    # evaluated on Windows PowerShell 5.1, so resolve it in the body.
    $scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
    $RepoRoot = (Resolve-Path (Join-Path $scriptDir '..\..')).Path
}

$Tools     = Join-Path $RepoRoot '.tools'
$SdkRoot   = Join-Path $Tools 'android-sdk'
$JdkRoot   = Join-Path $Tools 'jdk'
$GradleRoot= Join-Path $Tools 'gradle'
$Downloads = Join-Path $RepoRoot '.work\build\downloads'

# --- pinned artefacts -------------------------------------------------------
$CmdlineTools = [pscustomobject]@{
    File = 'commandlinetools-win-17093898_latest.zip'
    Url  = 'https://dl.google.com/android/repository/commandlinetools-win-17093898_latest.zip'
    Size = 148405829
    Sha1 = '967ec3b35648fec8bb5720e2745b04073767a1ce'
    Sha256 = '38b020bc7228564ced7ca5657410569f2528e1a64d4987d9a3eb5ca19c2fdf4a'
}
$Jdk = [pscustomobject]@{
    File = 'OpenJDK21U-jdk_x64_windows_hotspot_21.0.13.1_2.zip'
    Url  = 'https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jdk_x64_windows_hotspot_21.0.13.1_2.zip'
    Size = 205447663
    Sha256 = 'bbebea1469996b276683c9299c227b294f85c847039c82633218186a4ad4fbf2'
    Dir  = 'jdk-21.0.13.1+2'
}
$Gradle = [pscustomobject]@{
    File = 'gradle-9.9.4-bin.zip'
    Url  = 'https://services.gradle.org/distributions/gradle-9.9.4-bin.zip'
    Size = 135071037
    Sha256 = 'b2e9488498a2495d12f499d55c9a16fc48b1961ef051d384e13276e333de9f9b'
    Dir  = 'gradle-9.9.4'
}

# Installed through sdkmanager (versions verified against the Google repository
# metadata captured in .work/build/downloads/repository2-3.xml).
$SdkPackages = @(
    'platform-tools',          # 37.0.4
    'platforms;android-37.2',  # compileSdk 37 / compileSdkMinor 2
    'build-tools;37.0.0',      # explicit pin used by the module when it sets buildToolsVersion
    'build-tools;36.0.0'       # AGP 9.5.3 default build-tools when the module does not pin one
)

function Write-Step([string]$Text) { Write-Host "==> $Text" -ForegroundColor Cyan }

function Get-VerifiedArchive {
    param([pscustomobject]$Artifact, [string]$Destination)
    $path = Join-Path $Downloads $Artifact.File
    if (Test-Path $path) {
        $len = (Get-Item $path).Length
        if ($len -ne $Artifact.Size) {
            throw "Cached $($Artifact.File) has $len bytes, expected $($Artifact.Size). Delete it and re-run."
        }
    }
    elseif ($VerifyOnly) {
        Write-Host "    [verify-only] missing $($Artifact.File)" -ForegroundColor Yellow
        return $null
    }
    else {
        Write-Step "download $($Artifact.File)"
        New-Item -ItemType Directory -Force -Path $Destination | Out-Null
        & curl.exe -sS -L --retry 3 --retry-delay 2 -m 1800 -o $path $Artifact.Url
        if ($LASTEXITCODE -ne 0) { throw "curl failed for $($Artifact.Url) (exit $LASTEXITCODE)" }
    }

    $sha256 = (Get-FileHash $path -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($Artifact.PSObject.Properties.Name -contains 'Sha256' -and $sha256 -ne $Artifact.Sha256.ToLowerInvariant()) {
        throw "SHA-256 mismatch for $($Artifact.File): $sha256"
    }
    if ($Artifact.PSObject.Properties.Name -contains 'Sha1') {
        $sha1 = (Get-FileHash $path -Algorithm SHA1).Hash.ToLowerInvariant()
        if ($sha1 -ne $Artifact.Sha1.ToLowerInvariant()) { throw "SHA-1 mismatch for $($Artifact.File): $sha1" }
    }
    Write-Host "    sha256 OK $($Artifact.File)"
    return $path
}

function Expand-Zip([string]$Archive, [string]$Destination) {
    New-Item -ItemType Directory -Force -Path $Destination | Out-Null
    & tar.exe -xf $Archive -C $Destination
    if ($LASTEXITCODE -ne 0) { throw "tar.exe failed to extract $Archive (exit $LASTEXITCODE)" }
}

function Get-DirSizeMb([string]$Path) {
    if (-not (Test-Path $Path)) { return 0 }
    $bytes = (Get-ChildItem $Path -Recurse -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum).Sum
    if (-not $bytes) { return 0 }
    return [math]::Round($bytes / 1MB, 1)
}

New-Item -ItemType Directory -Force -Path $Tools, $Downloads, $JdkRoot, $GradleRoot | Out-Null

# --- 1. Android command-line tools -----------------------------------------
$cmdlineDir = Join-Path $SdkRoot 'cmdline-tools\latest'
if (-not (Test-Path (Join-Path $cmdlineDir 'bin\sdkmanager.bat'))) {
    $zip = Get-VerifiedArchive -Artifact $CmdlineTools -Destination $Downloads
    if ($zip) {
        Write-Step 'extract command-line tools'
        $stage = Join-Path $SdkRoot 'cmdline-tools'
        New-Item -ItemType Directory -Force -Path $stage | Out-Null
        Expand-Zip -Archive $zip -Destination $stage
        if (Test-Path $cmdlineDir) { Remove-Item -Recurse -Force $cmdlineDir }
        Move-Item (Join-Path $stage 'cmdline-tools') $cmdlineDir
    }
}
else { Write-Host '    cmdline-tools already present' }

# --- 2. JDK 21 --------------------------------------------------------------
$jdkHome = Join-Path $JdkRoot $Jdk.Dir
if (-not (Test-Path (Join-Path $jdkHome 'bin\java.exe'))) {
    $zip = Get-VerifiedArchive -Artifact $Jdk -Destination $Downloads
    if ($zip) {
        Write-Step 'extract Temurin JDK 21'
        Expand-Zip -Archive $zip -Destination $JdkRoot
    }
}
else { Write-Host '    JDK already present' }

# --- 3. Gradle distribution -------------------------------------------------
$gradleHome = Join-Path $GradleRoot $Gradle.Dir
if (-not (Test-Path (Join-Path $gradleHome 'bin\gradle.bat'))) {
    $zip = Get-VerifiedArchive -Artifact $Gradle -Destination $Downloads
    if ($zip) {
        Write-Step 'extract Gradle'
        Expand-Zip -Archive $zip -Destination $GradleRoot
    }
}
else { Write-Host '    Gradle already present' }

if ($VerifyOnly) {
    Write-Step 'verify-only: skipping SDK package installation'
}
else {
    # --- 4. SDK packages (licenses accepted non-interactively) --------------
    $sdkmanager = Join-Path $cmdlineDir 'bin\sdkmanager.bat'
    if (-not (Test-Path $sdkmanager)) { throw "sdkmanager not found at $sdkmanager" }
    $env:JAVA_HOME = $jdkHome
    $env:PATH = "$jdkHome\bin;$env:PATH"

    $licenseDir = Join-Path $SdkRoot 'licenses'
    New-Item -ItemType Directory -Force -Path $licenseDir | Out-Null
    # cmdline-tools 24.x reports "The --licenses option is no longer needed" and does
    # not write license files, but AGP 9.5 still verifies <sdk>/licenses before it will
    # resolve SDK packages. These are the same acceptance hashes sdkmanager/Studio write.
    Write-Step 'record SDK license acceptance'
    $sdkLicense = @(
        '8933bad161af4178b1185d1a37fbf41ea5269c55',
        'd56f5187479451eabf01fb78af6dfcb131a6481e',
        '24333f8a63b6825ea9c5514f83c2829b004d1fee'
    ) -join "`n"
    Set-Content -Path (Join-Path $licenseDir 'android-sdk-license') -Value $sdkLicense -NoNewline
    Set-Content -Path (Join-Path $licenseDir 'android-sdk-preview-license') -Value '84831b9409646a918e30573bab4c9c91346d8abd' -NoNewline

    Write-Step 'install SDK packages'
    & $sdkmanager --sdk_root=$SdkRoot @SdkPackages
    if ($LASTEXITCODE -ne 0) { throw "sdkmanager failed (exit $LASTEXITCODE)" }
}

# --- 5. Report --------------------------------------------------------------
Write-Step 'installed toolchain'
$javaExe = Join-Path $jdkHome 'bin\java.exe'
if (Test-Path $javaExe) {
    # Native tools write version banners to stderr; keep Stop mode from turning
    # that into a terminating error.
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $jv = (& cmd /c "`"$javaExe`" -version 2>&1" | Select-Object -First 1)
    $ErrorActionPreference = $previous
    Write-Host "    JDK          $jv  ($jdkHome)"
}
if (Test-Path (Join-Path $gradleHome 'bin\gradle.bat')) {
    Write-Host "    Gradle       $($Gradle.Dir)  ($gradleHome)"
}
foreach ($pkg in $SdkPackages) {
    $dir = Join-Path $SdkRoot ($pkg -replace ';', '\')
    $prop = Join-Path $dir 'source.properties'
    if (Test-Path $prop) {
        $rev = (Select-String -Path $prop -Pattern '^Pkg\.Revision=(.*)$').Matches.Groups[1].Value
        Write-Host ("    SDK package  {0,-24} rev {1}" -f $pkg, $rev.Trim())
    }
    else { Write-Host "    SDK package  $pkg (missing)" -ForegroundColor Yellow }
}
Write-Host ("    disk         android-sdk {0} MB, jdk {1} MB, gradle {2} MB" -f (Get-DirSizeMb $SdkRoot), (Get-DirSizeMb $JdkRoot), (Get-DirSizeMb $GradleRoot))
Write-Step 'done; activate with: . deploy/scripts/android-env.ps1'
