# Runs sdkmanager with the Android Studio JDK; output in logs\sdk.log. Usage: tools\sdk.ps1 "platforms;android-37.1"
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
New-Item -ItemType Directory -Force "$PSScriptRoot\..\logs" | Out-Null
& "$sdk\cmdline-tools\latest\bin\sdkmanager.bat" @args 2>&1 | Out-File "$PSScriptRoot\..\logs\sdk.log" -Encoding utf8
"=== EXIT $LASTEXITCODE" | Out-File "$PSScriptRoot\..\logs\sdk.log" -Append -Encoding utf8
