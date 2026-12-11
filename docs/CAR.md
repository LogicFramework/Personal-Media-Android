# Car playback research (movies while PARKED)

Checked: 2026-12-11. Only official sources. "unverified" = not confirmed on an official page I could read.
Package: ro.personalmedia.pms (Kotlin, Compose, Media3).

## 1. Aftermarket Android head unit (full Android, sideloaded APK)

Official position: this is plain Android. Google publishes no car-specific rules for it. No program, admission or Play Store is needed. Everything below that is vendor-specific is unverified.

Expect (all unverified; depends on vendor, nothing official exists):
- Android version: unknown. Cheap units commonly ship old Android (about 8 to 13), often with a customised UI. Check Settings > About.
- Screens: landscape, often wide/short (e.g. 1024x600, 1280x720, 1920x720, 2000x1200) and possibly low-density. Some units have a portrait "tablet" style. Touch is the normal input.
- Standby/resume: many units do deep sleep or kill background apps on ACC off. Expect the process to be killed. Save playback position often (e.g. on `onPause`/`onStop`) and resume from it.
- Google Play: often absent or unreliable. Sideloading via USB/APK is the normal route, so the app must not hard-depend on Google Play services.
- Network: needs a reachable path to the self-hosted server. Options: head unit Wi-Fi to phone hotspot, built-in SIM/mobile data, or VPN on the unit (many units lack VPN support: unverified). Design for flaky/slow links (Media3 buffering, retry, offline-tolerant UI). Android's own guidance for cars on offline handling: https://developer.android.com/training/cars/parked/automotive-os (checked 2026-12-11).
- Driving restriction: nothing is enforced by Android on these units. Safety/legal responsibility is the owner's; use only while parked. (Local law: out of scope.)

Manifest/UX considerations (general Android docs; apply to all large screens and also help AAOS):
- Do not lock orientation unless needed: no `android:screenOrientation="portrait"`. Prefer unspecified or `fullSensor`. Support landscape and portrait.
- Keep `android:resizeableActivity` at its default or `true`. Do not set `maxAspectRatio`/`minAspectRatio` that would pillarbox on wide screens.
- `<uses-feature android:name="android.hardware.touchscreen" android:required="false" />`, `android.hardware.faketouch` false, and `android.software.leanback` required="false" (not required, and do not require camera, telephony, `android.hardware.wifi`, `android.hardware.screen.landscape`/`portrait`, `android.hardware.location.network`).
- `configChanges` on the playback activity: `orientation|screenSize|smallestScreenSize|screenLayout|keyboard|keyboardHidden|uiMode|density` so that resizes, display changes and day/night uiMode changes do not recreate the activity and restart the player. (Compose/Media3 should hold the player in a ViewModel or service anyway.)
- Keep the screen on only during playback (`FLAG_KEEP_SCREEN_ON`/`keepScreenOn`), use edge-to-edge with window insets (no hard-coded padding), assume no back button: always provide an in-app back affordance.
- Large-screen adaptive guidance: https://developer.android.com/develop/ui/compose/layouts/adaptive/support-different-display-sizes (referenced from the parked-apps page; checked 2026-12-11).

## 2. Android Automotive OS (AAOS, built in) and Android Auto (projected)

### Official status (parked video)
- Parked app categories: Video = Android Automotive OS only; Games = Android Auto + AAOS; Browsers = AAOS only. Source: https://developer.android.com/training/cars/parked (checked 2026-12-11).
- Android Auto video: "The video category is coming to Android Auto in beta"; participation is by nomination as an early access partner (form). Source: https://developer.android.com/training/cars/parked/video (checked 2026-12-11). So video on Android Auto is NOT generally available. Parked apps on Android Auto need Android 15+ on the phone; only games are supported there today: https://developer.android.com/training/cars/parked/auto (checked 2026-12-11).
- Distribution: through Google Play only (to cars with Google built-in). Opt in to the "Android Automotive OS" form factor in Play Console (Advanced settings > Form factors), release a bundle/APK to a testing track, agree to the review policy, provide AAOS screenshots (2 portrait 800x1280, 2 landscape 1024x786). Parked apps may use the mobile track (uses-feature automotive `required="false"`) or a dedicated AAOS track (`required` true/false/unset). Source: https://developer.android.com/training/cars/distribute (checked 2026-12-11).
- Review by track: internal testing = none; closed testing = non-blocking; open testing and production = blocking review against the car app quality guidelines. Same page.
- "Car ready mobile apps" program: invite-only (interest form). Selected video/games/browser apps get distributed to AAOS cars automatically, running in compatibility mode, not usable while driving. Source: https://developer.android.com/training/cars/car-ready-mobile-apps (checked 2026-12-11). Not selected apps can still use the normal "Build parked apps" route above.
- Play filtering: Play withholds parked apps from devices lacking required OEM fixes, so an app may be not installable on some cars. Source: parked page above.
- Quality guidelines (reviewed against; video category): https://developer.android.com/docs/quality-guidelines/car-app-quality?category=video . Notable IDs seen in the docs: AN-1 (navigable without a system back affordance), DD-2/DD-3 (no use / no audio while UX restrictions active), DO-2 (no significant pillarboxing on Android Auto landscape), EP-4 (AAOS screenshots). Full list not individually verified.
- Requirements/eligibility beyond this (e.g. any business/legal vetting for the Play account, content policy for self-hosted media): unverified. Play policy applies generally; an app that streams only from a user's own server is not addressed on these pages: unverified.
- Sideload: official docs say the Play Store is the distribution path; an APK can be installed on emulator images via normal `adb install`/Android Studio Run (the parked guide tells you to install on an image without Play Store and test). Sideloading on real production cars: not documented, unverified (generally locked down by OEM).
- Device requirements: all Google built-in cars run Android 9+; hardware spec is in the CDD "Automotive Requirements" (https://source.android.com/docs/compatibility/cdd). Fixed-orientation screens, either landscape or portrait. Widevine DRM L3 is supported on AAOS. Source: https://developer.android.com/training/cars/platforms/automotive-os (checked 2026-12-11). PiP and app widgets may be unavailable.

### What must happen when the car starts moving
- By default activities cannot run while UX restrictions are active; the OS covers the app with a blocking activity. Your resumed activity goes to Paused (and to Stopped in compatibility mode).
- App must pause video AND audio in `onPause()` and must not resume until `onResume()` (DD-2/DD-3). If lifecycle isn't enough, use `android.car` `CarUxRestrictionsManager` and read `CarUxRestrictions.isRequiresDistractionOptimization()`. Do not infer from gear/speed. Source: https://developer.android.com/training/cars/parked/automotive-os (checked 2026-12-11).
- Optional beta: "audio while driving" for video apps on supported cars; publishing is limited to early access partners (form). Needs background playback via Media3 `MediaSessionService` + `MediaStyle` notification. Source: parked/video page.

### Manifest / code items (what a normal app can do without admission)
- `<application android:appCategory="video">` (parked/video page).
- `<uses-feature android:name="android.hardware.type.automotive" android:required="false"/>` (required="false" is mandatory for the mobile track; allows one artifact for phones and cars).
- Remove or set `android:required="false"` for features that block cars: `android.hardware.wifi`, `android.hardware.screen.portrait`, `android.hardware.screen.landscape`, `android.hardware.camera` (check Merged Manifest, dependencies may add them).
- Do NOT add `<meta-data android:name="distractionOptimized" android:value="true"/>` to any activity of a parked video app (Play rejects it). It is only used for the Car App Library `CarAppActivity`, which is not our case. A `automotive_app_desc.xml` and `com.google.android.gms.car.application` meta-data are for media/templated apps (Android Auto media/templated apps); not needed for parked video (distribute page lists them under media/templated rows only).
- `android.intent.category.CAR_LAUNCHER` in the launcher activity's intent filter: documented for Android Auto parked apps (games only today). For video, only add when the video category is open on Auto: unverified for AAOS (AAOS launches via normal LAUNCHER: unverified).
- Optional: `<uses-feature android:name="com.android.car.background_audio_while_driving" android:required="false"/>` only for the beta audio-while-driving feature (do not publish a reliance on it without admission).
- Code: pause playback in `onPause()`; do not auto-resume until `onResume()`; `PackageManager.FEATURE_AUTOMOTIVE` to adapt; `useLibrary("android.car")` + `CarUxRestrictionsManager` (guard with the AAOS runtime check); adaptive layout for landscape/portrait/ultrawide; in-app back button; edge-to-edge with insets; `windowLayoutInDisplayCutoutMode` = NEVER or ALWAYS (not DEFAULT/SHORT_EDGES); `car` resource qualifier for larger touch targets; handle offline.

### Testable locally vs needs Google
Locally (no admission): Android Studio Automotive emulator (generic images, API 28-35; hardware profiles from 1024x768 to Ultrawide 3904x1320 and Portrait 800x1280). Simulate driving in Extended controls > Car sensor data: speed non-zero and gear not P; parked = gear P. Use an image WITHOUT Play Store to validate pausing (test steps in parked/automotive-os). `adb shell cmd media_session dispatch play` must not resume playback. Source: https://developer.android.com/training/cars/testing/emulator (checked 2026-12-11). Android Auto: Desktop Head Unit (https://developer.android.com/training/cars/testing/dhu).
Depends on Google: Play Console opt-in and review for production/open testing, install on real Google built-in cars via Play, Android Auto video beta (nomination), audio-while-driving publishing (early access), Car ready mobile apps program (invite-only).

## 3. Apple CarPlay

- Android APK is not compatible with CarPlay. CarPlay needs a native iOS app (Swift/Obj-C) built with Xcode. This Android repo does not deliver an iOS client, so CarPlay is out of scope for it.
- Official route: video apps are a CarPlay category ("playable in supported cars when parked"). Request the entitlement via https://developer.apple.com/contact/carplay/ (checked 2026-12-11: page https://developer.apple.com/carplay/ describes AirPlay video, no eligibility criteria or timeline given).
- Entitlement: `com.apple.developer.carplay-video` ("CarPlay Video App"): https://developer.apple.com/documentation/bundleresources/entitlements/com.apple.developer.carplay-video . Body text not readable by my fetch; details below come from the WWDC26 session and a search snippet, so the iOS 27 requirement is partly secondhand.
- WWDC26 "Rev up your CarPlay app": video app support requires iOS 27; apps must support AirPlay video streaming; browse UI via the CarPlay framework (`CPSessionConfiguration`, `CPPlaybackConfiguration`); only works in cars whose head unit supports the "video in car" feature (automaker must enable it); the car can disable video at any time, then playback becomes audio-only; app with only the video entitlement appears only on supporting cars (add the audio entitlement too to always appear). Testing: CarPlay Simulator (Additional Tools for Xcode), configured as a video-capable vehicle. Source: https://developer.apple.com/videos/play/wwdc2026/212/ (checked 2026-12-11).
- Earlier iOS 26 reports of AirPlay video to the car came only from press (not official pages I could read): unverified. Combining audio and video entitlements: sources conflict (a forum thread cites a later guide revision against it): unverified, check the current guide https://developer.apple.com/download/files/CarPlay-Developer-Guide.pdf (too large to fetch; not read).
- Head unit: needs CarPlay-capable unit with automaker video support. Which cars/aftermarket units support it: unverified (no official list found).

## Information needed from the owner's head unit
- Brand and exact model (and firmware/MCU version if shown).
- Android version (Settings > About) and API level; Android security patch level; whether `adb` can be enabled (Developer options).
- Screen resolution, density and orientation (landscape/portrait), touch or rotary; notches/round corners.
- Is Google Play (and Google Play services) installed? Which store, if any?
- How apps are installed: APK from USB, file manager, vendor store, adb?
- Is it Android Automotive OS built into the car (Google built-in) or an aftermarket Android unit?
- Is it Android Auto and/or CarPlay capable: wired or wireless? Which phone/iOS version?
- Network: Wi-Fi to hotspot, built-in SIM, VPN support, behaviour at standby/ACC off (does the app get killed?).
