package ro.personalmedia.pms.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SignInFlowTest {
    private val plain = ServerInfo(
        product = "pms", api = 1, contractRevision = 2, apiRevisions = listOf(1, 2), instanceId = "inst-a", serverName = "Living room",
        capabilities = listOf("email_code_login", "invitations", "refresh_credentials", "native_authorization", "tv_pairing", "effective_permissions", "sessions"),
        login = LoginInfo(listOf("email_code"), listOf("password", "email_code")), captcha = null, mailConfigured = true,
    )
    private val withCaptcha = plain.copy(captcha = CaptchaInfo("recaptcha_v2", true, "KEY"))
    private val creds = SessionGrant(accessToken = "acc", expiresIn = 3600, refreshToken = "ref", account = Account(1, "u", "member", "a@b.test"), identity = Identity("Ana"), device = Device(5, "Phone", "android", "full"))

    /** A scripted server. Records every call so a test can say what was (not) sent. */
    private class Fake(var info: ServerInfo) : AuthGateway {
        val calls = mutableListOf<String>()
        var startError: ApiException? = null
        var resendError: ApiException? = null
        var verifyErrors = ArrayDeque<ApiException>()
        var passwordError: ApiException? = null
        var seenInvitation: String? = null
        var seenCode: String? = null
        var seenPurposeToken: String? = null
        var nativeState: String? = null
        var nativeChallenge: String? = null
        var seenVerifier: String? = null
        var polls = ArrayDeque<Any>()   // NativePoll or ApiException
        var pollsSeen = 0
        var interval = 5
        var nativeExpiresIn = 600
        var codeSeq = 0
        var grant: SessionGrant = SessionGrant()
        var invitationResult: Any = InvitationPreview(kind = "email", serverName = "S", emailHint = "a***@b.test", grantsSummary = listOf("All libraries"))

        override suspend fun serverInfo(): ServerInfo { calls += "info"; return info }
        override suspend fun invitation(token: String): InvitationPreview {
            calls += "invitation"
            (invitationResult as? ApiException)?.let { throw it }
            return invitationResult as InvitationPreview
        }
        override suspend fun codeStart(email: String, invitationToken: String?, client: ClientInfo): CodeChallenge {
            calls += "start:$email"; seenInvitation = invitationToken
            startError?.let { startError = null; throw it }
            return CodeChallenge("tx-${++codeSeq}", attemptsLeft = 5)
        }
        override suspend fun codeResend(transactionId: String): CodeChallenge {
            calls += "resend:$transactionId"
            resendError?.let { resendError = null; throw it }
            return CodeChallenge(transactionId, attemptsLeft = 5)
        }
        override suspend fun codeVerify(transactionId: String, code: String): SessionGrant {
            calls += "verify:$transactionId"; seenCode = code
            verifyErrors.removeFirstOrNull()?.let { throw it }
            return grant
        }
        override suspend fun password(username: String, password: String, client: ClientInfo): SessionGrant {
            calls += "password"
            passwordError?.let { passwordError = null; throw it }
            return grant.copy(account = Account(2, username, "admin"))
        }
        override suspend fun nativeStart(name: String, platform: String, state: String, challenge: String): NativeStart {
            calls += "native-start"; nativeState = state; nativeChallenge = challenge
            return NativeStart("dev-code", "https://srv.example/app-signin?code=U", expiresIn = nativeExpiresIn, interval = interval, state = state)
        }
        override suspend fun nativePoll(deviceCode: String, verifier: String): NativePoll {
            calls += "poll"; pollsSeen++; seenVerifier = verifier
            when (val n = polls.removeFirstOrNull() ?: NativePoll.Pending) {
                is ApiException -> throw n
                is NativePoll.Granted -> return if (n.state == "echo") n.copy(state = nativeState!!) else n
                else -> return n as NativePoll
            }
        }
        override suspend fun refresh(refreshToken: String) = error("not used")
        override suspend fun logout() {}
        override suspend fun sessions() = emptyList<SessionRow>()
        override suspend fun revokeSession(id: String) {}
        override suspend fun revokeOthers() = 0
    }

    private fun TestScope.flow(g: Fake, inv: String? = null, granted: MutableList<SessionGrant> = mutableListOf(), expected: String? = null) =
        SignInFlow(this, g, "Phone", "android", inv, expected, clock = { currentTime }, onGranted = { granted += it })

    private fun TestScope.events(f: SignInFlow, into: MutableList<SignInEvent>) =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { f.events.collect { into += it } }

    private fun fake(info: ServerInfo = plain) = Fake(info).also { it.grant = creds }

    // ---- email code ----

    @Test fun `email, then the code, then signed in, with a leading zero intact`() = runTest {
        val g = fake(); val granted = mutableListOf<SessionGrant>()
        val f = flow(g, granted = granted)
        runCurrent()
        assertEquals(Step.Email, f.state.value.step)
        f.submitEmail("ana@b.test"); runCurrent()
        assertEquals(Step.Code, f.state.value.step); assertEquals("ana@b.test", f.state.value.email)
        f.submitCode("012345"); runCurrent()
        assertEquals(1, granted.size); assertEquals("012345", g.seenCode)
        assertFalse("native flow is not used when no challenge is required", "native-start" in g.calls)
    }

    @Test fun `a code typed with spaces or a dash is reduced to its digits`() = runTest {
        val g = fake(); val f = flow(g); runCurrent()
        f.submitEmail("ana@b.test"); runCurrent()
        f.submitCode("004 217"); runCurrent()
        assertEquals("004217", g.seenCode)
    }

    @Test fun `a malformed email never reaches the server`() = runTest {
        val g = fake(); val f = flow(g); runCurrent()
        f.submitEmail("not-an-email"); runCurrent()
        assertEquals(LocalError.BadEmail, f.state.value.localError)
        assertTrue(g.calls.none { it.startsWith("start") })
    }

    @Test fun `a second tap while a request runs sends nothing more`() = runTest {
        val g = fake(); val f = flow(g); runCurrent()
        f.submitEmail("ana@b.test"); f.submitEmail("ana@b.test"); f.submitEmail("ana@b.test"); runCurrent()
        assertEquals(1, g.calls.count { it.startsWith("start") })
        f.submitCode("123456"); f.submitCode("123456"); runCurrent()
        assertEquals(1, g.calls.count { it.startsWith("verify") })
    }

    @Test fun `an invitation sends its token with the code request and shows only what the preview says`() = runTest {
        val g = fake(); val f = flow(g, inv = "TOKEN"); runCurrent()
        assertEquals("a***@b.test", f.state.value.invitation!!.emailHint); assertFalse(f.state.value.invitationProblem)
        f.submitEmail("ana@b.test"); runCurrent()
        assertEquals("TOKEN", g.seenInvitation)
    }

    @Test fun `an unknown invitation is shown as a problem and nothing else changes`() = runTest {
        val g = fake().also { it.invitationResult = ApiException(404, "invitation_not_found", "") }
        val f = flow(g, inv = "GONE"); runCurrent()
        assertTrue(f.state.value.invitationProblem); assertNull(f.state.value.invitation)
        assertEquals(Step.Email, f.state.value.step)
    }

    @Test fun `without an invitation no token is sent`() = runTest {
        val g = fake(); val f = flow(g); runCurrent()
        f.submitEmail("ana@b.test"); runCurrent()
        assertNull(g.seenInvitation)
    }

    @Test fun `a wrong code shows the guesses left and the flow stays on the code step`() = runTest {
        val g = fake().also { it.verifyErrors += ApiException(422, "invalid_code", "", attemptsLeft = 4) }
        val f = flow(g); runCurrent()
        f.submitEmail("ana@b.test"); runCurrent()
        f.submitCode("000000"); runCurrent()
        val s = f.state.value
        assertEquals(Step.Code, s.step); assertEquals(4, s.attemptsLeft); assertFalse(s.codeDead); assertEquals("invalid_code", s.error!!.code)
    }

    @Test fun `no guesses left leaves only starting again`() = runTest {
        val g = fake().also { it.verifyErrors += ApiException(422, "invalid_code", "", attemptsLeft = 0) }
        val f = flow(g); runCurrent()
        f.submitEmail("ana@b.test"); runCurrent(); f.submitCode("000000"); runCurrent()
        assertTrue(f.state.value.codeDead)
        f.submitCode("111111"); runCurrent()
        assertEquals("a dead code is not sent again", 1, g.calls.count { it.startsWith("verify") })
    }

    @Test fun `an expired or finished transaction goes back to the email step`() = runTest {
        val g = fake().also { it.verifyErrors += ApiException(410, "transaction_expired", "") }
        val f = flow(g); runCurrent()
        f.submitEmail("ana@b.test"); runCurrent(); f.submitCode("123456"); runCurrent()
        assertEquals(Step.Email, f.state.value.step); assertEquals("transaction_expired", f.state.value.error!!.code)
    }

    @Test fun `a suspended account or ended access is shown and nothing is stored`() = runTest {
        for (code in listOf("account_suspended", "access_expired")) {
            val g = fake().also { it.verifyErrors += ApiException(403, code, "") }
            val granted = mutableListOf<SessionGrant>(); val f = flow(g, granted = granted); runCurrent()
            f.submitEmail("ana@b.test"); runCurrent(); f.submitCode("123456"); runCurrent()
            assertEquals(code, f.state.value.error!!.code); assertTrue(granted.isEmpty())
        }
    }

    @Test fun `resend is refused before the server's timing and sends one request after it`() = runTest {
        val g = fake(); val f = flow(g); runCurrent()
        f.submitEmail("ana@b.test"); runCurrent()
        advanceTimeBy(30_000); f.resend(); runCurrent()
        assertEquals("too soon: nothing sent", 0, g.calls.count { it.startsWith("resend") })
        advanceTimeBy(31_000); f.resend(); f.resend(); runCurrent()
        assertEquals("one new code after 60 s", 1, g.calls.count { it.startsWith("resend") })
        assertEquals("the same transaction is resent, not restarted", 1, g.calls.count { it.startsWith("start") })
    }

    @Test fun `a resend the server refuses as too soon waits for its Retry-After`() = runTest {
        val g = fake(); val f = flow(g); runCurrent()
        f.submitEmail("ana@b.test"); runCurrent()
        g.resendError = ApiException(429, "too_many_attempts", "", retryAfterSec = 42)
        advanceTimeBy(61_000); f.resend(); runCurrent()
        assertEquals(currentTime + 42_000, f.state.value.resendAtMs); assertEquals(Step.Code, f.state.value.step)
    }

    @Test fun `the countdown follows what the server says`() = runTest {
        val g = fake(); val f = flow(g); runCurrent()
        f.submitEmail("ana@b.test"); runCurrent()
        val s = f.state.value
        assertEquals(60_000L, s.resendAtMs - currentTime); assertEquals(900_000L, s.codeExpiresAtMs - currentTime)
    }

    // ---- server too old, or another server ----

    @Test fun `a server without contract revision 2 stops the sign-in and never offers a password`() = runTest {
        val g = fake(ServerInfo(product = "pms", api = 1))
        val f = flow(g); runCurrent()
        assertEquals("unsupported_contract", f.state.value.error!!.code); assertNull(f.state.value.info)
        f.submitEmail("ana@b.test"); runCurrent()
        assertTrue("nothing was sent to a server that is too old", g.calls.none { it.startsWith("start") || it == "password" })
    }

    @Test fun `an address that now answers with another instance id signs nobody in`() = runTest {
        val g = fake(); val granted = mutableListOf<SessionGrant>()
        val f = flow(g, granted = granted, expected = "inst-OTHER"); runCurrent()
        assertEquals("instance_changed", f.state.value.error!!.code)
        f.submitEmail("ana@b.test"); runCurrent()
        assertTrue(granted.isEmpty()); assertTrue(g.calls.none { it.startsWith("start") })
    }

    // ---- administrator password ----

    @Test fun `an administrator password goes to the password endpoint, a member is told it is not allowed`() = runTest {
        val g = fake(); val granted = mutableListOf<SessionGrant>(); val f = flow(g, granted = granted); runCurrent()
        f.adminPasswordChoice(true); f.submitAdminPassword("admin", "pw"); runCurrent()
        assertEquals(1, granted.size); assertEquals("admin", granted[0].account.role)
        val g2 = fake().also { it.passwordError = ApiException(403, "password_not_allowed", "") }
        val f2 = flow(g2); runCurrent()
        f2.adminPasswordChoice(true); f2.submitAdminPassword("m@b.test", "x"); runCurrent()
        assertEquals("password_not_allowed", f2.state.value.error!!.code); assertEquals(Step.Admin, f2.state.value.step)
    }

    // ---- native sign-in in the external browser ----

    @Test fun `a server that requires a challenge uses the browser, never an in-app code request`() = runTest {
        val g = fake(withCaptcha); val granted = mutableListOf<SessionGrant>()
        val f = flow(g, granted = granted); val ev = mutableListOf<SignInEvent>(); events(f, ev); runCurrent()
        assertTrue(f.state.value.browserOnly)
        f.submitEmail("ana@b.test"); runCurrent()
        assertEquals(Step.Browser, f.state.value.step)
        assertEquals(listOf<SignInEvent>(SignInEvent.OpenBrowser("https://srv.example/app-signin?code=U")), ev)
        assertTrue("no code was requested natively", g.calls.none { it.startsWith("start:") })
        g.polls += NativePoll.Pending; g.polls += NativePoll.Granted("echo", creds)
        advanceTimeBy(5_100); runCurrent(); assertEquals(0, granted.size)
        advanceTimeBy(5_100); runCurrent()
        assertEquals(1, granted.size)
        assertEquals("the verifier belongs to the challenge sent at the start", g.nativeChallenge, Pkce.challengeOf(g.seenVerifier!!))
    }

    @Test fun `the poll honors the server's interval and never goes faster`() = runTest {
        val g = fake(withCaptcha).also { it.interval = 7 }; val f = flow(g); runCurrent()
        f.startBrowser(); runCurrent()
        advanceTimeBy(6_900); runCurrent(); assertEquals(0, g.pollsSeen)
        advanceTimeBy(200); runCurrent(); assertEquals(1, g.pollsSeen)
        advanceTimeBy(7_000); runCurrent(); assertEquals(2, g.pollsSeen)
        f.cancel()
    }

    @Test fun `credentials with another state are not accepted`() = runTest {
        val g = fake(withCaptcha); val granted = mutableListOf<SessionGrant>(); val f = flow(g, granted = granted); runCurrent()
        g.polls += NativePoll.Granted("someone-elses-state", creds)
        f.startBrowser(); advanceTimeBy(5_100); runCurrent()
        assertTrue(granted.isEmpty()); assertEquals("state_mismatch", f.state.value.error!!.code); assertEquals(Step.Email, f.state.value.step)
    }

    @Test fun `a verifier the server refuses, a refusal and an expiry each end the attempt`() = runTest {
        for ((status, code) in listOf(400 to "pkce_mismatch", 403 to "access_denied", 410 to "expired")) {
            val g = fake(withCaptcha).also { it.polls += ApiException(status, code, "") }
            val granted = mutableListOf<SessionGrant>(); val f = flow(g, granted = granted); runCurrent()
            f.startBrowser(); advanceTimeBy(5_100); runCurrent()
            assertEquals(code, f.state.value.error!!.code); assertEquals(Step.Email, f.state.value.step); assertTrue(granted.isEmpty())
            advanceTimeBy(60_000); runCurrent()
            assertEquals("the poll stopped after a final answer", 1, g.pollsSeen)
        }
    }

    @Test fun `a slow down answer waits at least as long as asked, and a network error keeps waiting`() = runTest {
        val g = fake(withCaptcha).also { it.polls += ApiException(429, "too_many_attempts", "", retryAfterSec = 20); it.polls += ApiException(0, Codes.NETWORK, "") }
        val granted = mutableListOf<SessionGrant>(); val f = flow(g, granted = granted); runCurrent()
        f.startBrowser(); advanceTimeBy(5_100); runCurrent()
        assertEquals(1, g.pollsSeen); advanceTimeBy(15_000); runCurrent(); assertEquals("still waiting for the 20 s", 1, g.pollsSeen)
        advanceTimeBy(5_100); runCurrent(); assertEquals(2, g.pollsSeen)
        assertEquals(Step.Browser, f.state.value.step)
        g.polls += NativePoll.Granted("echo", creds)
        advanceTimeBy(30_000); runCurrent()   // the failed poll doubled the wait (20 s to 30 s at most)
        assertEquals(1, granted.size)
    }

    @Test fun `the attempt ends when the server's time is over`() = runTest {
        val g = fake(withCaptcha).also { it.nativeExpiresIn = 20 }; val f = flow(g); runCurrent()
        f.startBrowser(); advanceTimeBy(25_000); runCurrent()
        assertEquals("expired", f.state.value.error!!.code)
    }

    @Test fun `a server that did not expect a challenge may ask for one at the code request, and the browser takes over`() = runTest {
        val g = fake().also { it.startError = ApiException(400, "captcha_required", "") }
        val f = flow(g); val ev = mutableListOf<SignInEvent>(); events(f, ev); runCurrent()
        f.submitEmail("ana@b.test"); runCurrent()
        assertEquals(Step.Browser, f.state.value.step); assertEquals(1, ev.size); assertTrue(f.state.value.browserOnly)
    }

    @Test fun `the browser is also offered as a choice where no challenge is required`() = runTest {
        val g = fake(); val f = flow(g); runCurrent()
        assertTrue(f.state.value.info!!.nativeSignIn); assertFalse(f.state.value.browserOnly)
        f.startBrowser(); runCurrent()
        assertEquals(Step.Browser, f.state.value.step)
        f.cancel()
    }

    @Test fun `cancelling the browser step stops the poll`() = runTest {
        val g = fake(withCaptcha); val f = flow(g); runCurrent()
        f.startBrowser(); advanceTimeBy(5_100); runCurrent()
        val seen = g.pollsSeen
        f.changeEmail(); advanceTimeBy(60_000); runCurrent()
        assertEquals(seen, g.pollsSeen); assertEquals(Step.Email, f.state.value.step)
    }
}
