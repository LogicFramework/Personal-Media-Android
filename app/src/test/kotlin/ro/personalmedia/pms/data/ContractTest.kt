package ro.personalmedia.pms.data

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Client-side contract, revision 2, against fixtures that are PROVISIONAL until the server publishes docs/contracts/mobile-v2. */
class ContractTest {
    private lateinit var server: MockWebServer

    @Before fun start() { server = MockWebServer().apply { start() } }
    @After fun stop() = server.close()

    private fun json(code: Int, body: String, vararg h: Pair<String, String>) =
        MockResponse.Builder().code(code).body(body).addHeader("Content-Type", "application/json").apply { h.forEach { addHeader(it.first, it.second) } }.build()

    @Test fun `server info carries the capability marker and instance id`() = runBlocking {
        server.enqueue(json(200, """{"product":"pms","api":1,"name":"Home","mobile_contract":{"revision":2,"instance_id":"inst-aaa","api_revision":2,"login_methods":["email_code","admin_password"],"captcha":{"provider":"recaptcha","mode":"browser"}}}"""))
        val info = Api(server.url("/"), { null }).serverInfo()
        assertEquals(2, info.mobile!!.revision)
        assertEquals("inst-aaa", info.mobile!!.instanceId)
        assertTrue("admin_password" in info.mobile!!.loginMethods)
    }

    @Test fun `a legacy server has no marker so it can never be treated as revision 2`() = runBlocking {
        server.enqueue(json(200, """{"product":"pms","api":1}"""))
        assertNull(Api(server.url("/"), { null }).serverInfo().mobile)
    }

    @Test fun `me has an identity and no profile`() = runBlocking {
        server.enqueue(json(200, """{"account":{"id":3,"username":"x","role":"member","email":"a@b.test"},"identity":{"display_name":"Ana","avatar":"fox","preferred_audio_lang":"ro","autoplay_next":false},"permissions":{"max_streams":2,"allow_transcode":false,"all_libraries":false}}"""))
        val me = Api(server.url("/"), { "t" }).me()
        assertEquals("Ana", me.identity!!.displayName)
        assertEquals("ro", me.identity!!.preferredAudioLang)
        assertFalse(me.permissions!!.allowTranscode)
        assertEquals("/api/v1/me", server.takeRequest().url.encodedPath)
    }

    @Test fun `no request of this client ever names a profile`() = runBlocking {
        server.enqueue(json(200, """{"account":{"id":1}}"""))
        Api(server.url("/"), { "t" }).me()
        assertFalse(server.takeRequest().url.encodedPath.contains("profile"))
    }

    @Test fun `bearer is renewed once after a 401 and the call repeated`() = runBlocking {
        var token = "old"
        val renews = AtomicInteger()
        val renewer = object : BlockingRenewer {
            override fun ensureFresh() {}
            override fun renewAfter401(sent: String?): Boolean { renews.incrementAndGet(); token = "new"; return true }
        }
        val api = Api(server.url("/"), { token }, renewer = renewer)
        server.enqueue(MockResponse.Builder().code(401).build())
        server.enqueue(json(200, """{"account":{"id":1}}"""))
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
        server.enqueue(MockResponse.Builder().code(401).build())
        server.enqueue(MockResponse.Builder().code(401).build())
        try { api.me(); org.junit.Assert.fail() } catch (e: ApiException) { assertTrue(e.isAuth) }
        assertEquals(1, renews.get())
    }

    @Test fun `the credential does not follow a redirect to another origin`() = runBlocking {
        val other = MockWebServer().apply { start() }
        try {
            other.enqueue(json(200, """{"account":{"id":1}}"""))
            server.enqueue(MockResponse.Builder().code(302).addHeader("Location", other.url("/api/v1/me").toString()).build())
            try { Api(server.url("/"), { "secret" }).me() } catch (_: ApiException) {}
            assertNull(other.takeRequest().headers["Authorization"])
        } finally { other.close() }
    }

    @Test fun `the gateway sends the PKCE challenge and later the verifier, never both in one request`() = runBlocking {
        val gw = HttpAuthGateway(Api(server.url("/"), { null }))
        val p = Pkce.create()
        server.enqueue(json(201, """{"transaction_id":"tx1","captcha_url":"${server.url("/captcha/tx1")}","interval":2,"expires_in":600}"""))
        gw.startTransaction(p.challenge, p.state, "Phone", "android")
        val start = server.takeRequest().body!!.utf8()
        assertTrue(start.contains(p.challenge)); assertFalse(start.contains(p.verifier))
        server.enqueue(json(200, """{"access_token":"a","expires_in":900,"refresh_token":"r","account":{"id":1,"email":"x@y.test"},"device":{"id":9,"scope":"full"}}"""))
        val g = gw.verify("tx1", "x@y.test", "012345", p.verifier, null)
        val verify = server.takeRequest().body!!.utf8()
        assertTrue("leading zero kept as text: $verify", verify.contains("\"code\":\"012345\""))
        assertTrue(verify.contains(p.verifier)); assertFalse(verify.contains(p.challenge))
        assertEquals("a", g.bearer)
        assertEquals("r", g.refreshToken)
    }

    @Test fun `a session grant from the legacy pairing answer still reads`() {
        val g = PmsJson.decodeFromString(SessionGrant.serializer(), """{"token":"t","device":{"id":1,"scope":"view"},"account":{"id":1,"username":"u"}}""")
        assertEquals("t", g.bearer); assertNull(g.refreshToken)
    }

    // ---- PKCE ----

    @Test fun `pkce challenge matches the RFC 7636 vector`() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", Pkce.challengeOf("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    }

    @Test fun `pkce values are random and url safe`() {
        val a = Pkce.create(); val b = Pkce.create()
        assertNotEquals(a.verifier, b.verifier); assertNotEquals(a.state, b.state)
        assertTrue(a.verifier.length in 43..128)
        assertTrue(Regex("^[A-Za-z0-9_-]+$").matches(a.verifier + a.challenge + a.state))
    }

    // ---- Token renewal ----

    private class Store0(var s: Secrets?) { fun load() = s; fun save(v: Secrets) { s = v } }

    @Test fun `many callers with a stale token cause one renewal and a rotating token is presented once`() = runBlocking {
        val st = Store0(Secrets("old", accessExpiresAtMs = 0, refresh = "r1"))
        val calls = AtomicInteger()
        val seen = mutableListOf<String>()
        val tm = TokenManager({ st.load() }, st::save, renew = { rt ->
            calls.incrementAndGet(); seen += rt; kotlinx.coroutines.delay(30)
            SessionGrant("new", expiresIn = 900, refreshToken = "r2")
        }, clock = { 1_000_000 })
        val results = (1..8).map { async { tm.renewIfNeeded("old") } }.awaitAll()
        assertTrue(results.all { it is Renewal.Renewed })
        assertEquals(1, calls.get()); assertEquals(listOf("r1"), seen)
        assertEquals("new", tm.access()); assertEquals("r2", st.s!!.refresh)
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

    @Test fun `a refusal of the refresh token is a confirmed revocation and stays one`() = runBlocking {
        val st = Store0(Secrets("old", accessExpiresAtMs = 0, refresh = "r1"))
        val calls = AtomicInteger()
        val tm = TokenManager({ st.load() }, st::save, renew = { calls.incrementAndGet(); throw ApiException(401, "refresh_revoked", "") }, clock = { 1_000_000 })
        assertTrue(tm.renewIfNeeded("old") is Renewal.Revoked)
        assertEquals(SessionHealth.Revoked, tm.health); assertEquals("refresh_revoked", tm.revokedCode)
        assertTrue(tm.renewIfNeeded("old", force = true) is Renewal.Revoked)
        assertEquals("a revoked session is not retried", 1, calls.get())
    }

    @Test fun `a fresh token is not renewed`() = runBlocking {
        val st = Store0(Secrets("a", accessExpiresAtMs = 10_000_000, refresh = "r"))
        val calls = AtomicInteger()
        val tm = TokenManager({ st.load() }, st::save, renew = { calls.incrementAndGet(); SessionGrant("b") }, clock = { 1_000_000 })
        assertFalse(tm.isStale()); tm.renewIfNeeded(null)
        assertEquals(0, calls.get())
    }
}
