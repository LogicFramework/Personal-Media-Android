# Handoff: accounts, separate servers, playback (contract revision 2)

The app follows the **server's** mobile contract (server repository `docs/mobile-contract-v2.md`, `docs/contracts/mobile-v2/`); see
[MOBILE-CONTRACT.md](MOBILE-CONTRACT.md) for where each part lives and for the open questions. Branch `feature/contract-v2-real`.

Done: registry per server instance, token manager with rotating refresh, sign-in state machine (email code in the app, native browser
flow with PKCE when a challenge is required), server list/switch/rename/sign-out/remove, devices (sessions) and account screens,
generation-guarded switching, per-instance cache keys, access-loss stop in the player, episodes newest first, progress at most every 10 s,
EN/RO strings, mock server and contract tests built from the server's own examples.
Open: a run against a real server (invitation, email code, real reCAPTCHA), hardware, TV pairing run, tablet and Romanian screenshot pass,
instrumentation tests.

Build (Windows): set `JAVA_TOOL_OPTIONS=-Djdk.net.unixdomain.tmpdir=C:/pms-tmp` (create that folder), JAVA_HOME to Android Studio's JBR, run Gradle outside the sandbox:
`./gradlew.bat :app:testDebugUnitTest :app:assembleDebug`, release: `:app:lintRelease :app:assembleRelease :app:bundleRelease`.
Mock: `python tools/mock-server/mock_pms.py --instance mock-A --port 8099` and `--instance mock-B --grants limited --offset 5 --port 8098`
(`--captcha` or `/_mock/captcha?on=1` for the browser flow); `contract_smoke.py` replays the server's examples against both. Emulator only: `tools/adbe.sh`.
The debug app id is `ro.personalmedia.pms.debug`; the plain id is the old release install.
