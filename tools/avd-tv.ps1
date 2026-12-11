# Creates the Android TV emulator used for testing (1080p, Google TV image, API 36).
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
"no" | & "$sdk\cmdline-tools\latest\bin\avdmanager.bat" create avd -n Pms_TV_1080 -k "system-images;android-36;google-tv;x86_64" -d tv_1080p --force 2>&1 | Out-File "$PSScriptRoot\..\logs\avd.log" -Encoding utf8
"=== EXIT $LASTEXITCODE" | Out-File "$PSScriptRoot\..\logs\avd.log" -Append -Encoding utf8
