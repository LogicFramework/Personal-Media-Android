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

# Addendum: contract v2 work (2026-12-13)

Server revision consumed: `d8c39da`. **It has no mobile contract v2**, so every result below is against the project's own mock server
(`tools/mock-server`, two instances, captcha page and mail capture standing in for reCAPTCHA and email). Mocks are not real integration.
No secrets or live codes are recorded here.

| Item | Status | Evidence |
|---|---|---|
| JVM tests | **verified** | 73 tests, 0 failures (Contract 16, Registry 13, SignInFlow 17, Api 13, Dlna 8, Address 5, Format 1) |
| `lintDebug`, `lintRelease` | **verified** | pass; only an `OldTargetApi` warning |
| Debug build | **verified** | `app/build/outputs/apk/debug/app-debug.apk` |
| Minified release APK + AAB | **built** | `app/build/outputs/apk/release/app-release.apk` (3.1 MB, sha256 prefix `9991d0d7`), `.../bundle/release/app-release.aab` (7.6 MB, prefix `8a14a48d`). Signed with whatever key `keystore.properties` points to on this machine; I did not check that it is the production key or matches earlier releases. Not declared distributable |
| Protocol smoke (`contract_smoke.py`) | **verified vs mock** | two instances: same email independent, token of A rejected by B, code single use / 5 guesses / resend, PKCE mismatch, no email enumeration, refresh reuse revokes only that device |
| Upgrade from previous install | **verified** (emulator `Medium_Phone_API_37.0`, API 37) | debug APK installed over the previous one: old address kept as a suggestion, old token discarded, "sign in again" note; a later in-place reinstall kept the session |
| Add server, captcha in external browser, email code (leading zero), Home | **verified vs mock** | screenshots `screenshots/v2/01..06`, `10..13` |
| Two servers A and B, same email, different catalogue | **verified vs mock** | `13_home_B`, `15` (A restored without re-sign-in) |
| Revoke B only | **verified vs mock** | B shows recovery, A untouched (`17`, `18`) |
| Server offline | **verified vs mock** | recovery with Try again / other server (`20`) |
| Access-token expiry and renewal | **verified vs mock** | details open after `/_mock/expire`; refresh seen in the mock log |
| Playback Direct Play (synthetic clip) | **verified** | `22_playing` |
| Permission removed during playback | **verified vs mock, fixed during this session** | before: playback went on and the 403 was ignored. Now the progress report's `access_revoked` stops playback with an explanatory message (`25`); after restart Home shows only granted titles (`26`) |
| Remux, HLS seek, subtitles, audio tracks, resume, rapid switching, process death mid-playback, TV pairing, tablet, Romanian screenshots, large fonts | **not exercised in this pass** | covered only by the earlier v1 report or by unit tests |
| Compose / instrumentation tests | **not written** | |
| Xiaomi 14T, TCL Google TV | **not tested** | not authorised; nothing installed on the physical phone |

Known gaps: a progress report pending when switching away from an unreachable server is not persisted (it is lost); the "cannot be played" title on access loss is generic; the web device-management URL is a guess; invitations are paste-only.

Device checklist (Xiaomi 14T / TCL): install the signed APK; add the real server by HTTPS domain; sign in by email code; open the server list; add a second server; switch both ways during playback (confirm dialog); revoke one device from the server and check recovery; play a Direct Play and a remux film; on the TV pair with approval from the phone and check D-pad focus and the server chip.
