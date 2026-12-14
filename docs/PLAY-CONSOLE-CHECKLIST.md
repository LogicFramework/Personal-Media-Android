# Google Play Console: checklist in the order to do it

Names of menus and the exact rules change: where a point says "check", confirm it on the screen in front of you. Details and draft texts are in [PLAY-STORE.md](PLAY-STORE.md); the policy text is in [PRIVACY-POLICY.md](PRIVACY-POLICY.md). Tick as you go.

## A. Before you open Play Console
- [ ] Run the release APK on your phone against your **real server**: add server, invitation, email code, Home, play a title, sign out. If the server asks for reCAPTCHA, finish the browser flow. Write down anything that fails and fix it first.
- [ ] **Back up the signing key** (`pms-keys\personal-media.jks`) in a second place and the passwords in a password manager. Certificate SHA-256 starts `20c455fc…bbbed0d`.
- [ ] **Demo server for the reviewer**: reachable from the internet over **HTTPS**, synthetic media only (no real or copyrighted films), one test account that stays valid, and a way for the reviewer to get the sign-in code (an administrator test password, or a mailbox whose login you give them). Test the whole path from a phone on mobile data.
- [ ] **Privacy policy**: fill in the date and a contact email, publish it at a public address (your site, a GitHub Pages page…), open the URL in a private window to confirm it loads.
- [ ] Decide the final **application id** (`ro.personalmedia.pms`). It can never change after the first upload.
- [ ] Decide the **version**: `versionCode` must rise on every upload (now 1, `0.1.0`).
- [ ] Rebuild: `./gradlew :app:testDebugUnitTest :app:lintRelease :app:bundleRelease`; the file is `app/build/outputs/bundle/release/app-release.aab`.
- [ ] Prepare graphics: icon **512×512 PNG**, feature graphic **1024×500**, **2–8 phone screenshots** taken from the current build with synthetic media (no personal data, no real titles). Optional: 7" and 10" tablet, TV banner and screenshots (the app declares Google TV and car support, so TV screenshots are worth having).

## B. Account
- [ ] Create the developer account and complete **identity verification** (personal or organisation; an organisation needs a D-U-N-S number).
- [ ] Check whether a **closed test** (about 12 testers, 14 days) is required before production for your account type. If yes, start it as early as possible: it is the longest wait.

## C. Create the app
- [ ] *Create app*: name, default language, **App** (not game), **Free**, accept the declarations.
- [ ] Turn on **Play App Signing** at the first upload and upload with the key you backed up.

## D. App content (the "Policy" section; each item must show as done)
- [ ] **Privacy policy**: paste the URL.
- [ ] **App access**: choose "All or some functionality is restricted", add the demo server address, test email, how to get the code, and the steps. Write plainly that the app needs the user's own server and that no media is included.
- [ ] **Ads**: no ads.
- [ ] **Content rating**: answer the questionnaire honestly for a media player that shows only what the user's own server provides (user-generated or streamed content: say it can contain anything the server owner adds, and that the app has no content of its own).
- [ ] **Target audience**: not for children (13+ or 18+; do not pick under-13).
- [ ] **Data safety**: use the answers in PLAY-STORE.md (email address, device identifiers, app activity such as playback position; sent only to the user's server; encrypted in transit; users can delete by signing out or asking the server administrator; nothing shared with third parties by the app).
- [ ] **Government, financial, health, news apps, COVID**: none.
- [ ] **Advertising ID**: the app does not use it.
- [ ] **Foreground service / special permissions**: none declared. If Console asks about background playback, answer from the manifest (no foreground-service permission is declared).

## E. Store listing
- [ ] App name (30 characters max), short description (80), full description (use the drafts in PLAY-STORE.md, EN default and RO translation).
- [ ] Upload icon, feature graphic, screenshots.
- [ ] Category: **Video Players & Editors**. Contact email (public), optionally website.
- [ ] Re-read the text: it must say the app has **no media of its own** and needs a user-run server. Nothing that suggests free films or shows.

## F. Release
- [ ] **Testing → Internal testing** first: upload the AAB, add yourself and a few testers by email, install from the Play link, repeat the real-server test. Internal testing needs no review.
- [ ] If required, **Closed testing** with the number of testers and days the Console states; keep them active.
- [ ] **Production**: choose countries, create the release, write release notes, send for review.
- [ ] Review usually takes from a few hours to a few days (longer for a new account). Watch the email on the account for questions from the reviewer, and **answer within the deadline**.

## G. After the first upload
- [ ] Open **Pre-launch report** and fix crashes it finds on test devices.
- [ ] Check **Android vitals** for crashes and ANRs after real use.
- [ ] Keep the demo server and test account alive for as long as the app is listed: a reviewer may come back to it.
- [ ] For each update: raise `versionCode`, rebuild the AAB, sign with the same key, test internally, then promote.

## What I could not check for you
That the demo server exists, that the real-server test passes, that the privacy policy URL is public, that your account type needs a closed test, and the current wording of Console's screens.
