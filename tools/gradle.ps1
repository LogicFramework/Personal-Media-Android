# Runs Gradle with the Android Studio JDK and writes the output to logs\gradle.log.
# Usage: powershell -ExecutionPolicy Bypass -File .\tools\gradle.ps1 :app:assembleDebug
$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr' }
if (-not $env:ANDROID_HOME) { $env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk" }
New-Item -ItemType Directory -Force logs | Out-Null
$log = Join-Path $root 'logs\gradle.log'
$gradle = if ($env:GRADLE_BIN) { $env:GRADLE_BIN } else { Join-Path $root 'gradlew.bat' }
"=== gradle $args  ($(Get-Date -Format s))" | Out-File $log -Encoding utf8
& $gradle @args --console=plain 2>&1 | Out-File $log -Append -Encoding utf8
"=== EXIT $LASTEXITCODE" | Out-File $log -Append -Encoding utf8
