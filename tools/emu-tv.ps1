# Starts the Android TV emulator (created by tools\avd-tv.ps1).
& "$env:LOCALAPPDATA\Android\Sdk\emulator\emulator.exe" -avd Pms_TV_1080 -no-snapshot-save -no-boot-anim -gpu swiftshader_indirect
