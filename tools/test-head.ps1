# Runs the unit tests on the copy of HEAD that release-from-head.ps1 exported. Log: logs\test-head.log
$dest = Join-Path $env:TEMP "pms-release-head"
$log = Join-Path (Split-Path $PSScriptRoot -Parent) "logs\test-head.log"
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
Push-Location $dest
& .\gradlew.bat :app:testDebugUnitTest --console=plain 2>&1 | Out-File $log -Encoding utf8
"=== EXIT $LASTEXITCODE" | Out-File $log -Append -Encoding utf8
Pop-Location
