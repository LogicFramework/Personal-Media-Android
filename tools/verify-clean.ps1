# Clean-checkout check: copies only the files Git would track (not ignored) to a fresh folder and builds there.
# Usage: powershell -ExecutionPolicy Bypass -File .\tools\verify-clean.ps1   (log: logs\clean-build.log)
$root = Split-Path $PSScriptRoot -Parent
$dest = Join-Path $env:TEMP "pms-clean-checkout"
if (Test-Path $dest) { Remove-Item $dest -Recurse -Force }
New-Item -ItemType Directory $dest | Out-Null
Push-Location $root
$files = git ls-files --cached --others --exclude-standard
foreach ($f in $files) {
  $t = Join-Path $dest $f
  New-Item -ItemType Directory -Force (Split-Path $t -Parent) | Out-Null
  Copy-Item $f $t
}
Pop-Location
"sdk.dir=" + ("$env:LOCALAPPDATA\Android\Sdk" -replace '\\','/' -replace ':','\:') | Out-File "$dest\local.properties" -Encoding ascii
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$log = Join-Path $root "logs\clean-build.log"
"files copied: $($files.Count)" | Out-File $log -Encoding utf8
Push-Location $dest
& .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --console=plain 2>&1 | Out-File $log -Append -Encoding utf8
"=== EXIT $LASTEXITCODE" | Out-File $log -Append -Encoding utf8
Pop-Location
