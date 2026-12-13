# Test report

Date: 2026-12-11. Machine: Windows 11, Android Studio JDK, Android SDK 37.1.
Four kinds of evidence are kept apart. **Nothing was tested on physical hardware** and **only one call was made to the real server**.

## 1. Build

| Check | Result |
|---|---|
| `:app:assembleDebug` | passes. `app\build\outputs\apk\debug\app-debug.apk`, 19.3 MB |
| `:app:assembleRelease` | passes, unsigned, R8-minified, `app-release-unsigned.apk` 2.6 MB. No keys in the repository |
| `:app:lintDebug` | passes (0 errors, warnings remain). One Media3 check, `UnsafeOptInUsageError`, is disabled because it does not understand Kotlin's file-level `@OptIn`; the Kotlin compiler enforces the opt-in itself |
| Clean checkout rebuild | `tools\verify-clean.ps1` copied the 104 files Git would track (no keys, no `local.properties`, no media) into a new folder; `assembleDebug` and the 19 tests pass there. Gradle's build cache was on, so some outputs were restored rather than recompiled |

## 2. Automated tests (JVM, no device)

`:app:testDebugUnitTest`: **19 tests, 0 failures**, with a `MockWebServer` standing in for the server.

- Address normalisation (scheme, trailing slash, query/fragment removal, refused inputs) and the private-address rule that decides
  whether plain HTTP is allowed (11 loopback/LAN/VPN/link-local/local-name forms allowed, 5 public forms refused).
- Bearer token: sent on `/api/` calls to the server's own host; **not** on pictures/streams; **never** to another host; `resolve()` drops foreign hosts.
- Error mapping: `application/problem+json` code, 401 with no body, unreachable server.
- Pairing poll: 202 pending, 200 sign-in with scope `view`, 403 `access_denied`, 410 `expired`, 429 with `Retry-After`.
- Playback request wire format (snake_case names, `start_ms` in milliseconds, capability strings such as `h264:high:5.1`).
- Progress report: goes to the grant address, milliseconds, `release:true` only when asked, no header added.
- Time formatting.

Not covered by unit tests: TLS trust (custom authority, host-name check, certificate prompt), the playback controller, the view model.

## 3. Emulator tests

Phone: Pixel-class AVD, API 37, 1080x2400. TV: Android TV 1080p, API 36 (Google TV image). Both against the **development mock server**
(`tools\mock-server`, 3000 movies, 600 shows, MP4 direct and HLS fMP4 test media, subtitles, two audio tracks, progress per profile).
The mock follows the documented contract; it is not the real server, and it cannot start an HLS run at an offset.

| Scenario | Device | Result | Screenshot |
|---|---|---|---|
| Server screen, keyboard, address check | phone | pass | `p01_server`, `p03_ime` |
| Revoked token: "signed out by the server", back to sign-in | phone | pass (the mock was restarted, which dropped its tokens, while the app was signed in) | `p07_revoked_token` |
| Sign-in, profile choice (PIN profile shown with lock) | phone | pass | `p05_profiles` |
| Home with hero and rows | phone | pass | `p06_home` |
| Details, resume offer ("Resume from 0:26") | phone | pass | `p08_details` |
| Direct Play, controls, immersive mode | phone | pass | `p09_player_direct`, `p10_player_paused` |
| Progress every 10 s, pause report, `release:true` on exit (checked in the server's log) | phone | pass | n/a (log) |
| "Continue watching" and progress bar after playing | phone | pass | `p11_home_continue` |
| 3000-title catalogue, paged scroll (25 flings, no crash; item completeness was not checked) | phone | pass for behaviour. Frame timing on the software-rendered emulator was poor (p50 44 ms, 47% janky); this is not representative of a real device and was **not re-measured on hardware** | `p12_movies`, `p13_movies_scrolled` |
| Search | phone | pass | `p14_search` |
| HLS remux playback | phone | pass | `p15_player_hls` |
| Sideloaded subtitles, in sync with video | phone | pass | `p16_subtitles` |
| Audio track switch (new session) | phone | pass for the flow; the mock then starts the run at 0, so continuity of position was not verified | `p17_audio_switched` |
| Server refuses video conversion (422) explained, with a way out | phone | pass | `p18_error_transcode` |
| Empty library | phone | pass | `p19_empty_library` |
| Connection lost | phone | pass | `p20_connection_lost` |
| Release (minified) build: connect, sign in, home, resume, playback, no crash | phone | pass (signed with a throwaway key kept outside the repository) | `p21_release_build_playing` |
| Landscape, left navigation rail | phone | pass | `p22_landscape_home` |
| Wide and short screen 1280x600 at 160 dpi (head-unit-like) | phone | pass, layout only | `p23_headunit_1280x600` |
| Romanian texts | phone | pass | `p24_romanian_headunit` |
| TV: server entry with TV keyboard | TV | pass | `t01_server` |
| TV pairing: code, address, QR, countdown, approval, profiles | TV | pass; the mock approves after 3 polls. QR contents were not decoded by a scanner | `t02_pairing`, `t03_profiles` |
| TV home: focus lands on the main action, poster rows | TV | pass (a bug found and fixed here: focus used to start on the tab bar) | `t04_home` |
| **Phone to TV resume**: same profile, TV offers the film at the phone's position and starts at 26.9 s | both | pass. First run used real phone sessions (both films listed on the TV); the final run seeded the 26.9 s position through the mock's API and started on the TV at 26.94 s | `t06_tv_resume_player` |
| D-pad seek and Back from the player | TV | pass | `t08_after_back` |
| Focus returns to the same poster after closing details | TV | pass | `t10_focus_restored` |
| Movies grid with D-pad, visible focus ring | TV | pass | `t11_movies_grid` |

Bugs found by these tests and fixed: network read on the main thread crashing the app on larger responses; keyboard hiding the
Connect button; dark status-bar icons on the dark background; TV focus not starting on content; hero "Resume" opening the page
instead of playing; clipped padlock on PIN profiles; hint text contrast below 4.5:1.

## 4. Physical hardware

**None.** The Xiaomi 14T, the TCL Google TV and the head unit were not available to this session. Open items for them:
install ([INSTALL.md](INSTALL.md)), sign in against the real server, one film of each kind (Direct Play, remux, one needing audio
conversion), the banner in the TV launcher, remote behaviour on the TCL remote, scrolling smoothness, the VPN/hotspot route in the car.

## Not verified at all

- Anything beyond `GET /api/v1/server` on the real server (no credentials; no accounts were created and no data was touched).
- HTTPS with the CA flow, the certificate prompt and host-name rejection (no TLS endpoint available).
- Android Automotive and Android Auto behaviour (no automotive emulator image installed); the pause-on-`onPause` rule is implemented but untested.
- 4K/HDR playback, passthrough audio, very long HLS seeks, background/standby resume on a real device.
- The TV launcher banner and TV home-screen presence (the TV emulator wanted a Google account).

---

# Addendum: alignment with the server's real contract, revision 2 (2026-12-14)

Server consumed: `LogicFramework/Personal-Media-Server`, `main`, commit `647e5151` (`docs/mobile-contract-v2.md`, `docs/contracts/mobile-v2/`).
Nothing here was run against a running real server: the results are against the server's own examples (copied verbatim into the tests) and
the project's mock server, which now speaks the same contract. No secrets, tokens or live codes are recorded.

| Item | Status | Evidence |
|---|---|---|
| JVM tests | **verified** | 122 tests, 0 failures (contract fixtures, gateway, token renewal, sign-in flow, episode order, progress policy, registry, API, address) |
| Server's examples vs the app's models | **verified** | every example decoded strictly; every schema property known to the model or listed as browser-only |
| `lintRelease`, release APK, AAB | **verified** | build successful; APK 3.1 MB, AAB 7.6 MB, signed with whatever key `keystore.properties` points to on this machine (not checked as the production key) |
| Protocol smoke (`contract_smoke.py`) | **verified vs mock** | 49 checks; each answer has the status and JSON keys of the server's example |
| Add server, email code, Home (emulator, debug build) | **verified vs mock** | flat server info read, six-digit code with the real paths, Home loaded |
| Episodes newest first; progress at most every 10 s (worst gap about 10.5 s) and on pause, end, background, close | **verified by unit tests and code reading** | `EpisodeOrderTest`, `ProgressPolicyTest`; not watched on a device |
| Native browser sign-in, invitation, refresh rotation and reuse, old server, changed instance id | **verified in unit tests vs fakes/mock** | `SignInFlowTest`, `ContractTest` |
| Real server at a real address, real invitation, real email code, real reCAPTCHA, native sign-in end to end in a real browser | **not tried** | needs the user's server and accounts |
| Remux, HLS seek, subtitles, TV pairing, tablet, instrumentation tests, Xiaomi 14T run of this branch | **not tried** | |

Open contract questions are in [MOBILE-CONTRACT.md](MOBILE-CONTRACT.md).
