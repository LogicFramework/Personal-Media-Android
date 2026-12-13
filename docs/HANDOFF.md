# Handoff: accounts, separate servers, playback (contract v2)

Done: registry per server instance, token manager, sign-in state machine, PKCE/captcha/email-code flow, server list/switch/rename/sign-out/remove,
devices and account screens, generation-guarded switching, per-instance cache keys, access-loss stop in the player, EN/RO strings, mock server v2, tests.
Open: real server contract (see CLIENT-CONTRACT-V2.md), real captcha, hardware, TV pairing run, tablet and Romanian screenshot pass, instrumentation tests.

Build (Windows): set `JAVA_TOOL_OPTIONS=-Djdk.net.unixdomain.tmpdir=C:/pms-tmp` (create that folder), JAVA_HOME to Android Studio's JBR, run Gradle outside the sandbox:
`./gradlew.bat :app:testDebugUnitTest :app:assembleDebug`, release: `:app:lintRelease :app:assembleRelease :app:bundleRelease`.
Mock: `python tools/mock-server/mock_pms.py --instance mock-A --port 8099` and `--instance mock-B --grants limited --offset 5 --port 8098`; `contract_smoke.py` checks both. Emulator only: `tools/adbe.sh`.
The debug app id is `ro.personalmedia.pms.debug`; the plain id is the old release install.
