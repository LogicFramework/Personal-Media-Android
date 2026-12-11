# Build and install

All commands are PowerShell, run from the repository root (`D:\Projects\Personal-Media-Android`).

## Build

```powershell
.\gradlew.bat :app:assembleDebug
```

APK: `app\build\outputs\apk\debug\app-debug.apk` (debug-signed, installs immediately, id `ro.personalmedia.pms.debug`).
A copy is kept in `dist\personal-media-debug.apk` by `tools\dist.ps1`.

Release: `.\gradlew.bat :app:assembleRelease` gives `app\build\outputs\apk\release\app-release-unsigned.apk`, or a signed
`app-release.apk` when `keystore.properties` is present (see [RELEASE.md](RELEASE.md)).

## adb

`adb` is in `%LOCALAPPDATA%\Android\Sdk\platform-tools`.

```powershell
$env:Path += ";$env:LOCALAPPDATA\Android\Sdk\platform-tools"
adb devices
```

## Xiaomi 14T (phone)

1. Settings > About phone: tap **OS version** seven times. Settings > Additional settings > Developer options:
   enable **USB debugging** and **Install via USB** (HyperOS asks you to sign in to a Xiaomi account for this one).
2. Connect by USB, accept the "Allow USB debugging" prompt on the phone.

```powershell
adb devices
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n ro.personalmedia.pms.debug/ro.personalmedia.pms.MainActivity
```

Without a cable: copy the APK to the phone and open it from the file manager (allow installs from that app when asked).

## TCL Google TV

1. Settings > System > About: click **Android TV OS build** seven times. Settings > System > Developer options:
   enable **USB debugging** (on recent builds also **Wireless debugging** / network debugging). Note the TV's IP address
   under Settings > Network.
2. From the PC on the same network:

```powershell
adb connect 192.168.1.50:5555
adb devices
adb -s 192.168.1.50:5555 install -r app\build\outputs\apk\debug\app-debug.apk
adb -s 192.168.1.50:5555 shell am start -n ro.personalmedia.pms.debug/ro.personalmedia.pms.MainActivity
```

Replace `192.168.1.50` with the TV's address. If the TV shows a pairing code instead (wireless debugging), use
`adb pair <ip>:<pairing-port>` first, then `adb connect <ip>:<port>` with the port shown on the main wireless debugging screen.
The app appears in the TV's app row with the banner; the remote's D-pad, OK and Back are all it needs.

## Emulators used here

```powershell
powershell -ExecutionPolicy Bypass -File .\tools\emu-tv.ps1        # Android TV 1080p, API 36 (create once with tools\avd-tv.ps1)
& "$env:LOCALAPPDATA\Android\Sdk\emulator\emulator.exe" -avd Medium_Phone_API_37.0   # phone
```

## Uninstall

```powershell
adb uninstall ro.personalmedia.pms.debug
```

Signing out inside the app (Settings) also asks the server to end this device's token.
