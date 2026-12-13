package ro.personalmedia.pms.data

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The client of the server's mobile contract, revision 2, driven against the SERVER'S OWN examples
 * (`src/test/resources/contract/mobile-v2/examples`, copied verbatim from the server repository). Each gateway call must use the method,
 * path and request body of the example, and read the example's answer.
 */
class ContractTest {
    private lateinit var server: MockWebServer

    @Before fun start() { server = MockWebServer().apply { start() } }
    @After fun stop() = server.close()

    private val lenient = Json { ignoreUnknownKeys = true }

    private fun example(name: String): JsonObject =
        lenient.parseToJsonElement(checkNotNull(javaClass.getResourceAsStream("/contract/mobile-v2/examples/$name.json")).bufferedReader().readText()).jsonObject

    /** Queues the example's answer: its status, body and headers (such as `Retry-After`). */
    private fun serve(name: String) {
        val r = example(name)["response"]!!.jsonObject
        val headers = example(name)["request"]!!.jsonObject["headers"]?.jsonObject
        server.enqueue(
            MockResponse.Builder().code(r["status"]!!.jsonPrimitive.content.toInt()).body(r["body"].toString()).addHeader("Content-Type", "application/json")
                .apply { headers?.get("Retry-After")?.let { addHeader("Retry-After", it.jsonPrimitive.content) } }.build(),
        )
    }

    /** Fails unless the last request is what the example says the app sends: method, path and JSON body. */
    private fun assertSentLike(name: String, vararg ignoreBodyKeys: String) {
        val req = example(name)["request"]!!.jsonObject
        val got = server.takeRequest()
        assertEquals(req["method"]!!.jsonPrimitive.content, got.method)
        assertEquals(req["path"]!!.jsonPrimitive.content, got.url.encodedPath)
        val want = req["body"]?.jsonObject
        if (want != null) {
            val sent = lenient.parseToJsonElement(got.body!!.utf8()).jsonObject
            assertEquals("body of $name", JsonObject(want.filterKeys { it !in ignoreBodyKeys }), JsonObject(sent.filterKeys { it !in ignoreBodyKeys }))
        }
    }

    private fun anon() = HttpAuthGateway(Api(server.url("/"), { null }))
    private fun authed() = HttpAuthGateway(Api(server.url("/"), { "pms_at_EXAMPLE_ACCESS_TOKEN" }))
    private val client = ClientInfo("app", "Pixel 8", "android")

    // ---- server info, identity, permissions ----

    @Test fun `server info is read from the flat fields and the contract header is sent`() = runBlocking {
        serve("server-info")
        val info = Api(server.url("/"), { null }).serverInfo()
        assertTrue(info.supported); assertEquals("d3b07384-d9a0-4c9b-8a2e-0f0e6c1b2a11", info.instanceId); assertEquals("Living room", info.serverName)
        val req = server.takeRequest()
        assertEquals("/api/v1/server", req.url.encodedPath)
        assertEquals("2", req.headers["X-PMS-Contract"])
    }

    @Test fun `a server of revision 1 answers with no contract revision and is not supported`() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body("""{"product":"pms","api":1}""").build())
        assertFalse(Api(server.url("/"), { null }).serverInfo().supported)
    }

    @Test fun `a server that cannot serve revision 2 answers 426 and the client keeps the code`() = runBlocking {
        serve("unsupported-contract")
        try { Api(server.url("/"), { null }).serverInfo(); org.junit.Assert.fail() }
        catch (e: ApiException) { assertEquals(426, e.status); assertEquals(ContractV2.Errors.UNSUPPORTED_CONTRACT, e.code) }
    }

    @Test fun `me has an identity and no profile, permissions come from their own call`() = runBlocking {
        val api = Api(server.url("/"), { "t" })
        serve("me"); val me = api.me()
        assertEquals("Alex", me.identity!!.displayName); assertEquals("member", me.account!!.role)
        assertSentLike("me")
        serve("permissions"); val p = api.permissions()
        assertEquals(listOf(3L), p.access.libraries); assertEquals(2, p.limits.maxStreams); assertFalse(p.limits.transcoding)
        assertSentLike("permissions")
    }

    @Test fun `no request of this client ever names a profile`() = runBlocking {
        serve("me"); Api(server.url("/"), { "t" }).me()
        assertFalse(server.takeRequest().url.encodedPath.contains("profile"))
    }

    // ---- gateway, call by call, against the examples ----

    @Test fun `invitation preview is a plain GET that sends no credential`() = runBlocking {
        serve("invitation-preview")
        val inv = anon().invitation("EXAMPLE_INVITATION_TOKEN")
        assertEquals("m***@example.test", inv.emailHint); assertEquals(listOf("All libraries"), inv.grantsSummary)
        val req = server.takeRequest()
        assertEquals("GET", req.method); assertEquals("/api/v1/invitations/EXAMPLE_INVITATION_TOKEN", req.url.encodedPath); assertNull(req.headers["Authorization"])
    }

    @Test fun `an unknown invitation is one answer, invitation_not_found`() = runBlocking {
        serve("invitation-not-found")
        try { anon().invitation("REVOKED_OR_EXPIRED"); org.junit.Assert.fail() } catch (e: ApiException) { assertEquals(404, e.status); assertEquals("invitation_not_found", e.code) }
    }

    @Test fun `code start, resend and verify use the contract's paths and bodies`() = runBlocking {
        val gw = anon()
        serve("code-start"); val c = gw.codeStart("member@example.test", "EXAMPLE_INVITATION_TOKEN", client)
        assertEquals("Zm9vYmFyYmF6cXV4MDEyMzQ1Ng", c.transactionId); assertEquals(5, c.attemptsLeft)
        assertSentLike("code-start")
        serve("code-resend"); gw.codeResend(c.transactionId); assertSentLike("code-resend")
        serve("code-verify-app"); val g = gw.codeVerify(c.transactionId, "004217")
        assertSentLike("code-verify-app")
        assertEquals("pms_rt_EXAMPLE_REFRESH_TOKEN", g.refreshToken)
    }

    @Test fun `a login without an invitation says purpose login and names no token`() = runBlocking {
        serve("code-start-captcha-required")
        try { anon().codeStart("member@example.test", null, ClientInfo("app")); org.junit.Assert.fail() }
        catch (e: ApiException) { assertEquals(ContractV2.Errors.CAPTCHA_REQUIRED, e.code) }
        val sent = lenient.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
        assertEquals("login", sent["purpose"]!!.jsonPrimitive.content); assertFalse("invitation_token" in sent); assertFalse("captcha_token" in sent)
    }

    @Test fun `the code travels as text so a leading zero is never lost`() = runBlocking {
        serve("code-verify-app")
        anon().codeVerify("tx", "004217")
        assertTrue(server.takeRequest().body!!.utf8().contains("\"code\":\"004217\""))
    }

    @Test fun `a wrong code names the guesses left and a resend that is too soon names its delay`() = runBlocking {
        serve("code-verify-invalid")
        try { anon().codeVerify("tx", "000000"); org.junit.Assert.fail() } catch (e: ApiException) { assertEquals("invalid_code", e.code); assertEquals(4, e.attemptsLeft) }
        serve("code-resend-too-soon")
        try { anon().codeResend("tx"); org.junit.Assert.fail() } catch (e: ApiException) { assertEquals(429, e.status); assertEquals(42, e.retryAfterSec) }
    }

    @Test fun `administrator password uses auth password with the client block`() = runBlocking {
        serve("password-admin")
        val g = anon().password("admin", "EXAMPLE", client)
        assertSentLike("password-admin"); assertEquals("admin", g.account.role)
        serve("password-member-denied")
        try { anon().password("member@example.test", "x", ClientInfo("app")); org.junit.Assert.fail() } catch (e: ApiException) { assertEquals("password_not_allowed", e.code) }
    }

    @Test fun `native start sends the challenge and state and never the verifier`() = runBlocking {
        serve("native-start")
        val p = Pkce.create()
        val s = anon().nativeStart("Pixel 8", "android", p.state, p.challenge)
        assertEquals("EXAMPLE_DEVICE_CODE", s.deviceCode); assertEquals(5, s.interval)
        val req = server.takeRequest()
        assertEquals("/api/v1/auth/native/start", req.url.encodedPath)
        val body = req.body!!.utf8()
        assertTrue(body.contains(p.challenge)); assertTrue(body.contains("\"code_challenge_method\":\"S256\"")); assertFalse(body.contains(p.verifier))
    }

    @Test fun `native start matches the example when given the example's values`() = runBlocking {
        serve("native-start")
        anon().nativeStart("Pixel 8", "android", "EXAMPLE_STATE_0123456789", "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")
        assertSentLike("native-start")
    }

    @Test fun `native token polls with the device code and verifier, pending then credentials once`() = runBlocking {
        val gw = anon()
        serve("native-pending")
        assertEquals(NativePoll.Pending, gw.nativePoll("EXAMPLE_DEVICE_CODE", "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        assertSentLike("native-pending")
        serve("native-token")
        val r = gw.nativePoll("EXAMPLE_DEVICE_CODE", "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk") as NativePoll.Granted
        assertEquals("EXAMPLE_STATE_0123456789", r.state); assertEquals("pms_at_EXAMPLE_ACCESS_TOKEN", r.credentials.bearer)
        assertSentLike("native-token")
    }

    @Test fun `native token failures keep their codes`() = runBlocking {
        for ((name, status, code) in listOf(Triple("native-pkce-mismatch", 400, "pkce_mismatch"), Triple("native-denied", 403, "access_denied"), Triple("native-expired", 410, "expired"))) {
            serve(name)
            try { anon().nativePoll("d", "v"); org.junit.Assert.fail() } catch (e: ApiException) { assertEquals(status, e.status); assertEquals(code, e.code) }
            server.takeRequest()
        }
    }

    @Test fun `an authorization address that is not http or https is refused`() = runBlocking {
        server.enqueue(MockResponse.Builder().code(201).body("""{"device_code":"d","authorization_url":"intent://evil","expires_in":600,"interval":5,"state":"s"}""").build())
        try { anon().nativeStart("n", "android", "s", "c"); org.junit.Assert.fail() } catch (e: ApiException) { assertEquals(Codes.BAD_RESPONSE, e.code) }
    }

    @Test fun `a server that names itself by an emulator or loopback alias is reached at the address the app used`() = runBlocking {
        server.enqueue(MockResponse.Builder().code(201).body("""{"device_code":"d","authorization_url":"http://10.0.2.2:7891/app-signin?code=ABCD","expires_in":600,"interval":5,"state":"s"}""").build())
        val s = anon().nativeStart("n", "android", "s", "c")
        assertEquals(server.port, s.authorizationUrl.toHttpUrl().port)
    }

    @Test fun `sessions, revoke one and revoke others use the contract's paths`() = runBlocking {
        val gw = authed()
        serve("sessions"); val rows = gw.sessions()
        assertEquals(listOf("d3", "w7"), rows.map { it.id }); assertTrue(rows[0].current)
        assertSentLike("sessions")
        server.enqueue(MockResponse.Builder().code(204).build()); gw.revokeSession("w7")
        val del = server.takeRequest(); assertEquals("DELETE", del.method); assertEquals("/api/v1/sessions/w7", del.url.encodedPath)
        serve("sessions-revoke-others"); assertEquals(1, gw.revokeOthers()); assertSentLike("sessions-revoke-others")
    }

    @Test fun `logout is POST auth logout with the current credential`() = runBlocking {
        server.enqueue(MockResponse.Builder().code(204).build())
        authed().logout()
        val req = server.takeRequest()
        assertEquals("POST", req.method); assertEquals("/api/v1/auth/logout", req.url.encodedPath); assertEquals("Bearer pms_at_EXAMPLE_ACCESS_TOKEN", req.headers["Authorization"])
    }

    // ---- bearer renewal inside the HTTP client ----

    @Test fun `bearer is renewed once after a 401 and the call repeated`() = runBlocking {
        var token = "old"
        val renews = AtomicInteger()
        val renewer = object : BlockingRenewer {
            override fun ensureFresh() {}
            override fun renewAfter401(sent: String?): Boolean { renews.incrementAndGet(); token = "new"; return true }
        }
        val api = Api(server.url("/"), { token }, renewer = renewer)
        serve("after-revocation"); serve("me")
        api.me()
        assertEquals("Bearer old", server.takeRequest().headers["Authorization"])
        assertEquals("Bearer new", server.takeRequest().headers["Authorization"])
        assertEquals(1, renews.get())
    }

    @Test fun `a second 401 is not retried again`() = runBlocking {
        val renews = AtomicInteger()
        val renewer = object : BlockingRenewer {
            override fun ensureFresh() {}
            override fun renewAfter401(sent: String?): Boolean { renews.incrementAndGet(); return true }
        }
        val api = Api(server.url("/"), { "t" }, renewer = renewer)
        serve("after-revocation"); serve("after-revocation")
        try { api.me(); org.junit.Assert.fail() } catch (e: ApiException) { assertTrue(e.isAuth) }
        assertEquals(1, renews.get())
    }

    @Test fun `the credential does not follow a redirect to another origin`() = runBlocking {
        val other = MockWebServer().apply { start() }
        try {
            other.enqueue(MockResponse.Builder().code(200).body("{}").build())
            server.enqueue(MockResponse.Builder().code(302).addHeader("Location", other.url("/api/v1/me").toString()).build())
            try { Api(server.url("/"), { "secret" }).me() } catch (_: ApiException) {}
            assertNull(other.takeRequest().headers["Authorization"])
        } finally { other.close() }
    }

    @Test fun `a television pairing answer of revision 1 still reads, with no renewal`() {
        val g = PmsJson.decodeFromString(SessionGrant.serializer(), """{"token":"t","device":{"id":1,"scope":"view"},"account":{"id":1,"username":"u"}}""")
        assertEquals("t", g.bearer); assertNull(g.refreshToken)
    }

    // ---- PKCE ----

    @Test fun `pkce challenge matches the RFC 7636 vector`() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", Pkce.challengeOf("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    }

    @Test fun `pkce values are random, url safe and in the lengths the server asks for`() {
        val a = Pkce.create(); val b = Pkce.create()
        assertNotEquals(a.verifier, b.verifier); assertNotEquals(a.state, b.state)
        assertTrue(a.verifier.length in 43..128)
        assertTrue("state is at least 16 characters", a.state.length >= 16)
        assertTrue(Regex("^[A-Za-z0-9_-]+$").matches(a.verifier + a.challenge + a.state))
    }

    // ---- rotating refresh credentials ----

    private class Store0(var s: Secrets?) { fun load() = s; fun save(v: Secrets) { s = v } }
    private fun refreshed(n: Int) = RefreshResult("at$n", 3600, "rt$n")

    @Test fun `refresh sends only the refresh token and reads the new pair from the example`() = runBlocking {
        serve("refresh")
        val r = anon().refresh("pms_rt_EXAMPLE_REFRESH_TOKEN")
        assertEquals("pms_rt_EXAMPLE_REFRESH_TOKEN_2", r.refreshToken)
        assertSentLike("refresh")
    }

    @Test fun `many callers with a stale token cause one renewal and a rotating token is presented once`() = runBlocking {
        val st = Store0(Secrets("old", accessExpiresAtMs = 0, refresh = "r1"))
        val calls = AtomicInteger(); val seen = mutableListOf<String>()
        val tm = TokenManager({ st.load() }, st::save, renew = { rt -> calls.incrementAndGet(); seen += rt; kotlinx.coroutines.delay(30); refreshed(2) }, clock = { 1_000_000 })
        val results = (1..8).map { async { tm.renewIfNeeded("old") } }.awaitAll()
        assertTrue(results.all { it is Renewal.Renewed })
        assertEquals(1, calls.get()); assertEquals(listOf("r1"), seen)
        assertEquals("at2", tm.access()); assertEquals("the new refresh token replaces the old at once", "rt2", st.s!!.refresh)
        assertEquals(1_000_000 + 3_600_000L, st.s!!.accessExpiresAtMs)
    }

    @Test fun `the device id and scope survive a renewal`() = runBlocking {
        val st = Store0(Secrets("old", accessExpiresAtMs = 0, refresh = "r1", deviceId = 7, scope = "view"))
        TokenManager({ st.load() }, st::save, renew = { refreshed(2) }, clock = { 1_000_000 }).renewIfNeeded("old")
        assertEquals(7L, st.s!!.deviceId); assertEquals("view", st.s!!.scope)
    }

    @Test fun `a timeout during renewal keeps the credential and is not a revocation`() = runBlocking {
        val st = Store0(Secrets("old", accessExpiresAtMs = 0, refresh = "r1"))
        val tm = TokenManager({ st.load() }, st::save, renew = { throw ApiException(0, Codes.TIMEOUT, "") }, clock = { 1_000_000 })
        assertTrue(tm.renewIfNeeded("old") is Renewal.Transient)
        assertEquals(SessionHealth.Ok, tm.health); assertNotNull(st.s)
    }

    @Test fun `a server error during renewal is transient`() = runBlocking {
        val st = Store0(Secrets("old", accessExpiresAtMs = 0, refresh = "r1"))
        val tm = TokenManager({ st.load() }, st::save, renew = { throw ApiException(503, "http_503", "") }, clock = { 1_000_000 })
        assertTrue(tm.renewIfNeeded("old") is Renewal.Transient)
        assertEquals(SessionHealth.Ok, tm.health)
    }

    @Test fun `an unknown refresh token ends the session and it is not retried`() = runBlocking {
        val st = Store0(Secrets("old", accessExpiresAtMs = 0, refresh = "r1"))
        val calls = AtomicInteger()
        val tm = TokenManager({ st.load() }, st::save, renew = { calls.incrementAndGet(); throw ApiException(401, "invalid_refresh_token", "") }, clock = { 1_000_000 })
        assertTrue(tm.renewIfNeeded("old") is Renewal.Revoked)
        assertEquals(SessionHealth.Revoked, tm.health); assertEquals("invalid_refresh_token", tm.revokedCode)
        assertTrue(tm.renewIfNeeded("old", force = true) is Renewal.Revoked)
        assertEquals("a revoked session is not retried", 1, calls.get())
    }

    @Test fun `reuse of a rotated token is theft, the device is revoked and the app stops`() = runBlocking {
        val st = Store0(Secrets("old", accessExpiresAtMs = 0, refresh = "r1"))
        val tm = TokenManager({ st.load() }, st::save, renew = { throw ApiException(401, ContractV2.Errors.REFRESH_REUSE, "") }, clock = { 1_000_000 })
        val r = tm.renewIfNeeded("old")
        assertEquals(Renewal.Revoked(ContractV2.Errors.REFRESH_REUSE), r); assertEquals(SessionHealth.Revoked, tm.health)
    }

    @Test fun `a suspended account or ended access is a revocation with its own code`() = runBlocking {
        for (code in listOf("account_suspended", "access_expired")) {
            val st = Store0(Secrets("old", accessExpiresAtMs = 0, refresh = "r1"))
            val tm = TokenManager({ st.load() }, st::save, renew = { throw ApiException(403, code, "") }, clock = { 1_000_000 })
            assertEquals(Renewal.Revoked(code), tm.renewIfNeeded("old"))
        }
    }

    @Test fun `a refresh conflict waits as told, then keeps the newest pair and does not revoke`() = runBlocking {
        val st = Store0(Secrets("old", accessExpiresAtMs = 0, refresh = "r1"))
        val waited = mutableListOf<Long>(); val calls = AtomicInteger()
        val tm = TokenManager({ st.load() }, st::save, renew = { rt ->
            if (calls.incrementAndGet() == 1) throw ApiException(409, ContractV2.Errors.REFRESH_CONFLICT, "", retryAfterSec = 1)
            assertEquals("the second try uses what is stored", "r1", rt); refreshed(2)
        }, clock = { 1_000_000 }, pause = { waited += it })
        assertEquals(Renewal.Renewed, tm.renewIfNeeded("old"))
        assertEquals(listOf(1000L), waited); assertEquals(SessionHealth.Ok, tm.health); assertEquals("rt2", st.s!!.refresh)
    }

    @Test fun `a conflict that another renewal already settled needs no second request`() = runBlocking {
        val st = Store0(Secrets("old", accessExpiresAtMs = 0, refresh = "r1"))
        val calls = AtomicInteger()
        val tm = TokenManager({ st.load() }, st::save, renew = { calls.incrementAndGet(); throw ApiException(409, ContractV2.Errors.REFRESH_CONFLICT, "", retryAfterSec = 1) },
            clock = { 1_000_000 }, pause = { st.s = Secrets("newer", 9_999_999, "rt9") })
        assertEquals(Renewal.Renewed, tm.renewIfNeeded("old"))
        assertEquals(1, calls.get()); assertEquals("newer", tm.access())
    }

    @Test fun `two conflicts in a row are transient, never a revocation`() = runBlocking {
        val st = Store0(Secrets("old", accessExpiresAtMs = 0, refresh = "r1"))
        val tm = TokenManager({ st.load() }, st::save, renew = { throw ApiException(409, ContractV2.Errors.REFRESH_CONFLICT, "", retryAfterSec = 1) }, clock = { 1_000_000 }, pause = {})
        assertTrue(tm.renewIfNeeded("old") is Renewal.Transient)
        assertEquals(SessionHealth.Ok, tm.health); assertEquals("r1", st.s!!.refresh)
    }

    @Test fun `a fresh token is not renewed`() = runBlocking {
        val st = Store0(Secrets("a", accessExpiresAtMs = 10_000_000, refresh = "r"))
        val calls = AtomicInteger()
        val tm = TokenManager({ st.load() }, st::save, renew = { calls.incrementAndGet(); refreshed(2) }, clock = { 1_000_000 })
        assertFalse(tm.isStale()); tm.renewIfNeeded(null)
        assertEquals(0, calls.get())
    }
}
