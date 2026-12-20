# Repository-local Android toolchain activation for the current shell only.
# Dot-source it:   . .\deploy\scripts\android-env.ps1
# It never writes machine-wide environment variables.

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path

$env:JAVA_HOME        = Join-Path $repoRoot '.tools\jdk\jdk-21.0.13.1+2'
$env:ANDROID_HOME     = Join-Path $repoRoot '.tools\android-sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$env:GRADLE_USER_HOME = Join-Path $repoRoot '.work\build\gradle-home'
$env:PATH             = "$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;$env:ANDROID_HOME\cmdline-tools\latest\bin;" + (($repoRoot + '\.tools\gradle\gradle-9.9.4\bin') + ';') + $env:PATH

Write-Host "JAVA_HOME=$env:JAVA_HOME"
Write-Host "ANDROID_HOME=$env:ANDROID_HOME"
Write-Host "GRADLE_USER_HOME=$env:GRADLE_USER_HOME"
