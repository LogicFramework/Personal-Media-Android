# Release build (no keys in Git)

The repository contains **no signing keys and no passwords**. `.gitignore` excludes `keystore.properties`, `*.jks`, `*.keystore`,
`*.p12`, `*.pem`, `.env*` and `local.properties`. Nothing is published to any store.

## What you get without a key

```powershell
.\gradlew.bat :app:assembleRelease
```

`app\build\outputs\apk\release\app-release-unsigned.apk`: minified with R8 and resource-shrunk (about 2.6 MB), id `ro.personalmedia.pms`.
It cannot be installed until it is signed. The minified build was signed with a throwaway key and run on the phone emulator
(sign-in, home, resume, playback) before this document was written; see [TEST-REPORT.md](TEST-REPORT.md).

## Sign it with your own key

1. Create a key once, outside the repository (keep the file and the passwords safe: losing it means you can never update an installed app):

```powershell
& "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe" -genkeypair -v -keystore C:\Keys\personal-media.jks -alias pms -keyalg RSA -keysize 4096 -validity 9125
```

2. Create `keystore.properties` in the repository root (ignored by Git):

```properties
storeFile=C\:/Keys/personal-media.jks
storePassword=...
keyAlias=pms
keyPassword=...
```

3. Build. When the file exists, `assembleRelease` signs with it:

```powershell
.\gradlew.bat :app:assembleRelease
adb install -r app\build\outputs\apk\release\app-release.apk
```

Debug and release builds have different ids (`.debug` suffix), so they install side by side and do not share stored sign-in data.

## Before sharing the APK

- Version: `versionName` / `versionCode` in `app/build.gradle.kts`.
- The release build allows HTTP only to private addresses (see [NETWORK.md](NETWORK.md)); nothing else differs from debug.
- Play Store, Android Automotive publishing and CarPlay are separate processes described in [CAR.md](CAR.md); none was started.
