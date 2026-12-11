# Builds the signed release APK and AAB from the last commit (HEAD) in a separate folder, so uncommitted work in
# the working tree cannot leak in or break it. Needs keystore.properties in the repo root (git-ignored).
# Usage: powershell -ExecutionPolicy Bypass -File .\tools\release-from-head.ps1   (log: logs\release-head.log)
$root = Split-Path $PSScriptRoot -Parent
$dest = Join-Path $env:TEMP "pms-release-head"
if (Test-Path $dest) { Remove-Item $dest -Recurse -Force }
New-Item -ItemType Directory $dest | Out-Null
$log = Join-Path $root "logs\release-head.log"
New-Item -ItemType Directory -Force (Split-Path $log -Parent) | Out-Null
Push-Location $root
$zip = "$dest.zip"
git archive --format=zip -o $zip HEAD
$commit = git rev-parse --short HEAD
Pop-Location
Expand-Archive $zip -DestinationPath $dest -Force
Remove-Item $zip
if (-not (Test-Path "$dest\gradlew.bat")) { throw "export of HEAD failed" }
Copy-Item "$root\keystore.properties" "$dest\keystore.properties"
"sdk.dir=" + ("$env:LOCALAPPDATA\Android\Sdk" -replace '\\','/' -replace ':','\:') | Out-File "$dest\local.properties" -Encoding ascii
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
"commit $commit" | Out-File $log -Encoding utf8
Push-Location $dest
& .\gradlew.bat :app:assembleRelease :app:bundleRelease --console=plain 2>&1 | Out-File $log -Append -Encoding utf8
$code = $LASTEXITCODE
Pop-Location
if ($code -eq 0) {
  New-Item -ItemType Directory -Force "$root\dist" | Out-Null
  Copy-Item "$dest\app\build\outputs\apk\release\app-release.apk" "$root\dist\personal-media-release.apk" -Force
  Copy-Item "$dest\app\build\outputs\bundle\release\app-release.aab" "$root\dist\personal-media-release.aab" -Force
}
"=== EXIT $code" | Out-File $log -Append -Encoding utf8
