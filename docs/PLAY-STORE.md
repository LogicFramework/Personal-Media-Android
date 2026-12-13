# Google Play: what is ready, what only you can do

Written from the code in this repository. Play's rules change: check each point in Play Console before relying on it.

## What I checked in the code
| Point | State |
|---|---|
| `targetSdk` 36, `minSdk` 26, `versionCode` 1 / `0.1.0` | fine for a first upload |
| Plain HTTP | The platform config allows it, but the app itself **refuses HTTP to any non-private address** (`AppViewModel`, `Tls.isPrivateHost`; error `cleartext_public`). Say this if a reviewer asks. |
| Trackers, ads, analytics, crash SDKs | none in the dependencies |
| Permissions | `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE` (DLNA discovery). No dangerous permissions. No foreground-service permission is declared. |
| Backups | `allowBackup="false"`; secrets are encrypted with the Android Keystore |
| Cast | uses `play-services-cast` (Google Cast framework): mention it in the privacy policy (done) |

## Only you can do these
1. **Developer account** and its identity verification. A new personal account may have to run a closed test (about 12 testers for 14 days) before production: check the current rule in Console.
2. **Signing.** Use the AAB (`app/build/outputs/bundle/release/app-release.aab`) signed with **your production key** and enrol in Play App Signing. I did not verify that `keystore.properties` on this computer is that key; never commit it.
3. **Publish the privacy policy** (`docs/PRIVACY-POLICY.md`, filled in) at a public URL and paste it in Console.
4. **App access.** Sign-in is by invitation and email code on a server you run, so a reviewer cannot enter. Put in "App access": a **demo server reachable from the internet over HTTPS** with synthetic media only, a test account, and the steps (add server address, enter the test email, the code is delivered to a mailbox the reviewer can read, or use an administrator test password). A reviewer who cannot sign in rejects the app.
5. **Run the app on your phone against your real server** first (invitation, email code, reCAPTCHA browser flow). That has not been tried.
6. **Store listing assets:** 512 px icon, feature graphic 1024×500, at least two phone screenshots (use `screenshots/`, but retake them against the current build), optionally tablet/TV ones.
7. **Console questionnaires:** content rating, target audience (not children), ads (none), news/health/finance declarations (none), government apps (no).

## Data safety form: suggested answers
- Data collected: **email address**, **device or other IDs** (device name/platform and the server-issued device id), **app activity** (playback position, watch state).
- All of it is sent only to the user's own server over the user's chosen connection; the developer receives nothing. State that it is encrypted in transit when the server uses HTTPS, which the app requires outside the home network.
- Data is **not shared** with third parties by the app and **not used** for ads. Users can delete data by signing out/removing the server (on device) or asking the server administrator (on the server).
- Credentials are encrypted at rest.

## Listing text (draft)
**Short (80):** A client for your own Personal Media Server: browse, resume and cast your library.
**Short (RO):** Clientul pentru propriul tău Personal Media Server: răsfoiești, reiei și transmiți biblioteca ta.

**Full (EN):** Personal Media connects to a Personal Media Server that you or your administrator runs. Add the server's address, sign in with the code emailed to you (an invitation link is accepted), and watch your own movies and shows on your phone, tablet, Google TV or car display. It resumes where you stopped on any device, keeps each server's account and cache separate, lets you manage and sign out your devices, and can cast to Google Cast and DLNA televisions. The app has no ads, no tracking and no account with the developer. It does not include any media: you need your own server.

**Full (RO):** Personal Media se conectează la un Personal Media Server pe care îl rulezi tu sau administratorul tău. Adaugi adresa serverului, te autentifici cu codul primit pe email (se acceptă și linkul de invitație) și îți vezi filmele și serialele proprii pe telefon, tabletă, Google TV sau ecranul mașinii. Reiei de unde ai rămas pe orice dispozitiv, fiecare server are contul și memoria cache separate, îți poți gestiona și deconecta dispozitivele și poți transmite către televizoare Google Cast și DLNA. Fără reclame, fără urmărire, fără cont la dezvoltator. Aplicația nu conține media: ai nevoie de propriul server.

## Why a reviewer might still object
- Sign-in they cannot use (fix: item 4).
- A listing that implies content is provided (the text above says it is not).
- Missing or unreachable privacy policy (item 3).
- Cleartext HTTP: answered above.
