# Personal Media (Android)

Native Android client for **[Personal Media Server](https://github.com/LogicFramework/Personal-Media-Server)** ([project page](https://logicframework.github.io/Personal-Media-Server/)): one APK for phones, tablets, Google TV and Android head units.
Kotlin, Jetpack Compose, Compose for TV, AndroidX Media3. No WebView. Dark "Night Ember" look.

| | |
|---|---|
| Package | `ro.personalmedia.pms` (debug build: `ro.personalmedia.pms.debug`) |
| Versions | minSdk 26, targetSdk 36, compileSdk 37.1, AGP 9.5.3, Kotlin 2.4.21, Gradle 9.9.4 (wrapper) |
| Languages | English, Romanian |
| Server API | `/api/v1`, the contract in the server repo: `docs/API.md`, `STREAMING.md` and `docs/mobile-contract-v2.md` (see [docs/MOBILE-CONTRACT.md](docs/MOBILE-CONTRACT.md)) |

## Build

Needs JDK 17+ (Android Studio's bundled JDK is fine) and the Android SDK with platform 37.1. Nothing else.

```powershell
.\gradlew.bat :app:assembleDebug        # app\build\outputs\apk\debug\app-debug.apk
.\gradlew.bat :app:testDebugUnitTest    # unit tests
.\gradlew.bat :app:lintDebug            # lint (fails the build on errors)
.\gradlew.bat :app:assembleRelease      # unsigned unless keystore.properties exists, see docs\RELEASE.md
```

`tools\gradle.ps1 <tasks>` runs the same through Android Studio's JDK and logs to `logs\gradle.log`.

## Connect to your server

1. Open the app, type the server address (`nas.local:8091`, `192.168.1.10:8091`, or `https://media.example.com`).
   On the Android emulator the PC is `10.0.2.2`. The app calls `GET /api/v1/server` to confirm it is a Personal Media Server.
2. **Phone:** sign in with your server user name and password. **TV:** the screen shows a code and a QR code;
   open the address shown on a signed-in phone or computer, enter the code and approve.
3. Sign in with the code emailed to you (or, where the server requires a check, in your browser), then use Home, Movies, Shows or Search. There are no profiles: one account has one identity on a server.

HTTPS with the server's own certificate authority, VPN and car use: [docs/NETWORK.md](docs/NETWORK.md).

## Documents

| | |
|---|---|
| [docs/INSTALL.md](docs/INSTALL.md) | build and install commands for the Xiaomi 14T and the TCL Google TV |
| [docs/NETWORK.md](docs/NETWORK.md) | home and car connection, HTTPS and certificates, emulator addresses |
| [docs/SERVER-INTEGRATION.md](docs/SERVER-INTEGRATION.md) | which screen uses which endpoint, playback flow, API gaps |
| [docs/CAR.md](docs/CAR.md) | aftermarket head units, Android Automotive / Android Auto, CarPlay, what to tell me about your unit |
| [docs/TEST-REPORT.md](docs/TEST-REPORT.md) | what was verified and how: build, automated, emulator, physical hardware |
| [docs/DESIGN.md](docs/DESIGN.md) | identity, palette, typography, icon, banner, sources |
| [docs/RELEASE.md](docs/RELEASE.md) | signing a release build without keys in Git |

## Repository map

```
app/src/main/kotlin/ro/personalmedia/pms/
  data/      API client, models, TLS trust, encrypted token store
  player/    device capability report, playback controller (Media3)
  ui/        shared screens (phone and TV), theme, shell
  AppViewModel.kt   navigation, sign-in, pairing, servers, catalogue state
app/src/test/       JVM unit tests (MockWebServer fixtures)
design/             icon source (SVG), asset generator
tools/              build helpers, emulator scripts, mock server (development only)
screenshots/        real emulator screenshots used in the report
```

## Development mock server

`tools\mock-server\mock_pms.py` imitates the server (member `demo@example.test` by email code, administrator `admin`/`admin`, 3000 movies and 600 shows,
Direct Play and HLS test media, progress per account, the server's mobile contract revision 2). It exists so the app can be exercised without credentials and without touching
real data. It is **not** the real server; see the limits in [docs/TEST-REPORT.md](docs/TEST-REPORT.md). Run `tools\mock.ps1`.
