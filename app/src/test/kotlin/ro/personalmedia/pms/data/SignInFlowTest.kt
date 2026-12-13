package ro.personalmedia.pms.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SignInFlowTest {
    /** A scripted server. Records every call so a test can say what was (not) sent. */
    private class Fake : AuthGateway {
        val calls = mutableListOf<String>()
        var captchaAfterPolls = 1
        var polls = 0
        var issueCount = 0
        var expiresIn = 900
        var resendAfter = 60
        var verifyError: ApiException? = null
        var codeError: ApiException? = null
        var seenVerifier: String? = null
        var seenChallenge: String? = null
        var seenInvitation: String? = null
        var seenCode: String? = null
        var captchaRequiredOnce = false
        var transientPolls = 0

        override suspend fun invitation(token: String) = InvitationInfo(kind = "named", state = "valid", serverName = "S").also { calls += "invitation" }
        override suspend fun startTransaction(challenge: String, state: String, deviceName: String, platform: String): TransactionStart {
            calls += "tx"; seenChallenge = challenge
            return TransactionStart("tx-${calls.size}", "https://srv.example/captcha/x", interval = 3, expiresIn = 600)
        }
        override suspend fun transactionStatus(id: String, state: String): TransactionStatus {
            calls += "poll"
            if (transientPolls > 0) { transientPolls--; throw ApiException(0, Codes.NETWORK, "") }
            return TransactionStatus(if (++polls >= captchaAfterPolls) "captcha_passed" else "pending")
        }
        override suspend fun requestCode(transactionId: String, email: String, invitationToken: String?): CodeIssued {
            calls += "code:$email"; seenInvitation = invitationToken
            if (captchaRequiredOnce) { captchaRequiredOnce = false; throw ApiException(403, ContractV2.Errors.CAPTCHA_REQUIRED, "") }
            codeError?.let { throw it }
            issueCount++
            return CodeIssued("a***@b.test", expiresIn, resendAfter)   // identical for every email, administrator or not
        }
        override suspend fun verify(transactionId: String, email: String, code: String, verifier: String, invitationToken: String?): SessionGrant {
            calls += "verify"; seenVerifier = verifier; seenCode = code; seenInvitation = invitationToken
            verifyError?.let { throw it }
            return SessionGrant(accessToken = "acc", expiresIn = 900, refreshToken = "ref", account = Account(1, "u", "member", email), identity = Identity("Ana"), device = Device(5, "Phone", "android", "full"))
        }
        override suspend fun adminPassword(transactionId: String, username: String, password: String, verifier: String): SessionGrant {
            calls += "admin"; seenVerifier = verifier
            return SessionGrant(accessToken = "acc", expiresIn = 900, refreshToken = "ref", account = Account(2, username, "admin"), device = Device(6))
        }
        override suspend fun refresh(refreshToken: String) = error("not used")
        override suspend fun logout(refreshToken: String?) {}
        override suspend fun devices() = emptyList<DeviceRow>()
        override suspend fun revokeDevice(id: Long) {}
        override suspend fun revokeOthers() {}
    }

    private fun TestScope.flow(g: Fake, inv: String? = null, granted: MutableList<SessionGrant> = mutableListOf()) =
        SignInFlow(this, g, "Phone", "android", inv, clock = { currentTime }, onGranted = { granted += it })

    @Test fun `email then captcha then code then signed in, in one transaction`() = runTest {
        val g = Fake(); val granted = mutableListOf<SessionGrant>()
        val f = flow(g, granted = granted)
        val events = mutableListOf<SignInEvent>()
        val job = launchCollect(f, events)
        f.submitEmail("ana@b.test"); runCurrent()
        assertEquals(Step.Captcha, f.state.value.step)
        assertEquals("the browser is asked to open the server page", listOf<SignInEvent>(SignInEvent.OpenBrowser("https://srv.example/captcha/x")), events)
        advanceTimeBy(3_100); runCurrent()
        assertEquals(Step.Code, f.state.value.step); assertEquals("a***@b.test", f.state.value.masked)
        f.submitCode("012345"); runCurrent()
        assertEquals(1, granted.size)
        assertEquals("a leading zero survives", "012345", g.seenCode)
        assertEquals("the verifier belongs to the challenge sent at the start", g.seenChallenge, Pkce.challengeOf(g.seenVerifier!!))
        assertEquals(1, g.calls.count { it == "tx" })
        job.cancel()
    }

    private fun TestScope.launchCollect(f: SignInFlow, into: MutableList<SignInEvent>) =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { f.events.collect { into += it } }

    @Test fun `a second tap while a request runs sends nothing more`() = runTest {
        val g = Fake(); val f = flow(g)
        f.submitEmail("ana@b.test"); f.submitEmail("ana@b.test"); f.submitEmail("ana@b.test"); runCurrent()
        assertEquals(1, g.calls.count { it == "tx" })
        advanceTimeBy(3_100); runCurrent()
        assertEquals(1, g.issueCount)
        f.submitCode("123456"); f.submitCode("123456"); runCurrent()
        assertEquals(1, g.calls.count { it == "verify" })
    }

    @Test fun `resend is refused before the server's timing and sends one request after it`() = runTest {
        val g = Fake(); val f = flow(g)
        f.submitEmail("ana@b.test"); advanceTimeBy(3_100); runCurrent()
        val issued = g.issueCount
        advanceTimeBy(30_000); f.resend(); runCurrent()
        assertEquals("too soon: nothing sent", issued, g.issueCount)
        advanceTimeBy(31_000); f.resend(); f.resend(); runCurrent()
        assertEquals("one new code after 60 s", issued + 1, g.issueCount)
        assertEquals(1, g.calls.count { it == "tx" }); assertEquals("captcha not repeated without need", 1, g.polls)
    }

    @Test fun `the countdown follows what the server says`() = runTest {
        val g = Fake().apply { resendAfter = 90; expiresIn = 300 }; val f = flow(g)
        f.submitEmail("ana@b.test"); advanceTimeBy(3_100); runCurrent()
        val s = f.state.value
        assertEquals(s.resendAtMs - 90_000, s.codeExpiresAtMs - 300_000)
        advanceTimeBy(60_000); f.resend(); runCurrent(); assertEquals(1, g.issueCount)
    }

    @Test fun `five wrong guesses lock the code and only a new one can be asked for`() = runTest {
        val g = Fake(); val f = flow(g)
        f.submitEmail("ana@b.test"); advanceTimeBy(3_100); runCurrent()
        g.verifyError = ApiException(422, ContractV2.Errors.CODE_INVALID, "")
        f.submitCode("111111"); runCurrent()
        assertFalse(f.state.value.codeDead); assertEquals(ContractV2.Errors.CODE_INVALID, f.state.value.error!!.code)
        g.verifyError = ApiException(423, ContractV2.Errors.CODE_LOCKED, "")
        f.submitCode("222222"); runCurrent()
        assertTrue(f.state.value.codeDead)
        val before = g.calls.count { it == "verify" }
        f.submitCode("333333"); runCurrent()
        assertEquals("a dead code is not even sent", before, g.calls.count { it == "verify" })
        advanceTimeBy(61_000); f.resend(); runCurrent()
        assertFalse(f.state.value.codeDead); assertEquals(Step.Code, f.state.value.step)
    }

    @Test fun `an expired code asks for a new one`() = runTest {
        val g = Fake(); val f = flow(g)
        f.submitEmail("ana@b.test"); advanceTimeBy(3_100); runCurrent()
        g.verifyError = ApiException(410, ContractV2.Errors.CODE_EXPIRED, "")
        f.submitCode("123456"); runCurrent()
        assertTrue(f.state.value.codeDead)
    }

    @Test fun `a code that is not six digits is never sent`() = runTest {
        val g = Fake(); val f = flow(g)
        f.submitEmail("ana@b.test"); advanceTimeBy(3_100); runCurrent()
        f.submitCode("12345"); f.submitCode("12 34"); runCurrent()
        assertEquals(0, g.calls.count { it == "verify" }); assertEquals(LocalError.BadCode, f.state.value.localError)
        f.submitCode("123 456"); runCurrent()   // a pasted code with a space
        assertEquals("123456", g.seenCode)
    }

    @Test fun `a bad email is refused locally without any request`() = runTest {
        val g = Fake(); val f = flow(g)
        listOf("", "plain", "a@b", "@b.test", "a b@c.test", "a@@b.test").forEach { f.submitEmail(it) }
        runCurrent()
        assertTrue(g.calls.isEmpty()); assertEquals(LocalError.BadEmail, f.state.value.localError)
    }

    @Test fun `captcha polling keeps the server's pace and survives a dropped connection`() = runTest {
        val g = Fake().apply { captchaAfterPolls = 3; transientPolls = 1 }; val f = flow(g)
        f.submitEmail("ana@b.test"); runCurrent()
        advanceTimeBy(3_100); runCurrent()
        assertEquals("first poll failed, backed off", 1, g.calls.count { it == "poll" })
        advanceTimeBy(6_100); runCurrent()
        assertEquals(Step.Captcha, f.state.value.step)
        advanceUntilIdle()
        assertEquals(Step.Code, f.state.value.step)
    }

    @Test fun `changing the email stops polling and returns to the email step`() = runTest {
        val g = Fake().apply { captchaAfterPolls = 99 }; val f = flow(g)
        f.submitEmail("ana@b.test"); advanceTimeBy(3_100); runCurrent()
        f.changeEmail(); val polls = g.calls.count { it == "poll" }
        advanceTimeBy(60_000); runCurrent()
        assertEquals(polls, g.calls.count { it == "poll" }); assertEquals(Step.Email, f.state.value.step)
    }

    @Test fun `an expired transaction is started again, not reused`() = runTest {
        val g = Fake(); val f = flow(g)
        f.submitEmail("ana@b.test"); advanceTimeBy(3_100); runCurrent()
        g.verifyError = ApiException(410, ContractV2.Errors.TRANSACTION_EXPIRED, "")
        f.submitCode("123456"); runCurrent()
        assertEquals(Step.Email, f.state.value.step)
        g.verifyError = null
        f.submitEmail("ana@b.test"); advanceTimeBy(3_100); runCurrent()
        assertEquals(2, g.calls.count { it == "tx" })
    }

    @Test fun `when the server asks for a fresh challenge the browser step is repeated automatically`() = runTest {
        val g = Fake().apply { captchaRequiredOnce = true }; val f = flow(g)
        f.submitEmail("ana@b.test"); advanceTimeBy(3_100); runCurrent(); advanceTimeBy(3_100); runCurrent()
        assertEquals(Step.Code, f.state.value.step); assertEquals(1, g.issueCount)
    }

    @Test fun `the invitation token rides along once and accepts and signs in in the same verification`() = runTest {
        val g = Fake(); val granted = mutableListOf<SessionGrant>()
        val f = flow(g, inv = "INVITETOKEN0123456789", granted = granted)
        f.submitEmail("new@b.test"); advanceTimeBy(3_100); runCurrent()
        f.submitCode("000123"); runCurrent()
        assertEquals("INVITETOKEN0123456789", g.seenInvitation)
        assertEquals("one verification is enough", 1, g.calls.count { it == "verify" }); assertEquals(1, granted.size)
        assertEquals("000123", g.seenCode)
    }

    @Test fun `what the app sends for an administrator email is identical to any other email`() = runTest {
        val a = Fake(); val b = Fake()
        val fa = flow(a); val fb = flow(b)
        fa.submitEmail("admin@b.test"); fb.submitEmail("member@b.test")
        advanceTimeBy(3_100); runCurrent()
        assertEquals(a.calls.map { it.substringBefore(':') }, b.calls.map { it.substringBefore(':') })
        assertEquals(fa.state.value.copy(email = ""), fb.state.value.copy(email = ""))
    }

    @Test fun `administrator password sign in also passes the challenge first and never reaches the member verify`() = runTest {
        val g = Fake(); val granted = mutableListOf<SessionGrant>()
        val f = flow(g, granted = granted)
        f.adminPasswordChoice(true); f.submitAdminPassword("root", "pw"); runCurrent()
        advanceTimeBy(3_100); runCurrent()
        assertEquals(listOf("tx", "poll", "admin"), g.calls); assertEquals(1, granted.size)
        assertEquals(g.seenChallenge, Pkce.challengeOf(g.seenVerifier!!))
    }

    @Test fun `cancel drops the transaction and its secrets`() = runTest {
        val g = Fake().apply { captchaAfterPolls = 99 }; val f = flow(g)
        f.submitEmail("ana@b.test"); advanceTimeBy(3_100); runCurrent()
        f.cancel(); advanceTimeBy(60_000); runCurrent()
        assertEquals(SignInState(), f.state.value)
        assertNull(f.state.value.captchaUrl)
        f.submitEmail("ana@b.test"); runCurrent()
        assertEquals("a new transaction, a new verifier", 2, g.calls.count { it == "tx" })
    }

    @Test fun `two flows never share a verifier`() = runTest {
        val a = Fake(); val b = Fake()
        flow(a).submitEmail("x@y.test"); flow(b).submitEmail("x@y.test"); runCurrent()
        assertNotEquals(a.seenChallenge, b.seenChallenge)
    }
}
