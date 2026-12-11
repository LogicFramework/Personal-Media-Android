package ro.personalmedia.pms.data

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class ApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: Api
    private var token: String? = "secret-token"

    @Before fun start() {
        server = MockWebServer().apply { start() }
        api = Api(server.url("/"), tokenProvider = { token })
    }

    @After fun stop() = server.close()

    private fun json(code: Int, body: String, vararg headers: Pair<String, String>) =
        MockResponse.Builder().code(code).body(body).addHeader("Content-Type", "application/json").apply { headers.forEach { addHeader(it.first, it.second) } }.build()

    @Test fun `server check reads product and api level`() = runBlocking {
        server.enqueue(json(200, """{"product":"pms","api":1}"""))
        val info = api.serverInfo()
        assertEquals("pms", info.product)
        assertEquals("/api/v1/server", server.takeRequest().url.encodedPath)
    }

    @Test fun `bearer token goes on api calls only`() = runBlocking {
        server.enqueue(json(200, """{"data":[],"meta":{"page":1,"per_page":50,"total":0}}"""))
        api.profiles()
        assertEquals("Bearer secret-token", server.takeRequest().headers["Authorization"])
    }

    @Test fun `no token without a token and none on non api paths`() = runBlocking {
        token = null
        server.enqueue(json(200, """{"product":"pms","api":1}"""))
        api.serverInfo()
        assertNull(server.takeRequest().headers["Authorization"])
        token = "secret-token"
        server.enqueue(MockResponse.Builder().code(200).body("png").build())
        api.client.newCall(okhttp3.Request.Builder().url(server.url("/artwork/abc")).build()).execute().close()
        assertNull("pictures carry their credential in the address", server.takeRequest().headers["Authorization"])
    }

    @Test fun `token never reaches another host`() {
        val other = MockWebServer().apply { start() }
        try {
            other.enqueue(MockResponse.Builder().code(200).body("{}").build())
            api.client.newCall(okhttp3.Request.Builder().url(other.url("/api/v1/me")).build()).execute().close()
            assertNull(other.takeRequest().headers["Authorization"])
        } finally { other.close() }
    }

    @Test fun `resolve keeps only this server`() {
        assertEquals(server.url("/artwork/x").toString(), api.resolve("/artwork/x"))
        assertNull(api.resolve("https://evil.example.com/artwork/x"))
        assertNull(api.resolve(null))
        assertNull(api.resolve(""))
    }

    @Test fun `problem json becomes a coded exception`() = runBlocking {
        server.enqueue(json(422, """{"title":"x","status":422,"code":"video_transcode_disabled","detail":"off"}"""))
        try { api.startPlayback(request()); fail() } catch (e: ApiException) {
            assertEquals(422, e.status); assertEquals("video_transcode_disabled", e.code)
        }
    }

    private fun request(start: Long = 0) = PlaybackRequest(
        mediaFileId = 7771, startMs = start,
        capabilities = Capabilities(listOf("mp4", "mkv"), listOf("h264:high:5.1"), listOf("aac"), 1080, 2, false, true, false),
    )

    @Test fun `playback request uses the wire names and milliseconds`() = runBlocking {
        server.enqueue(json(422, "{\"code\":\"file_missing\",\"status\":422}"))
        try { api.startPlayback(request(26_922)) } catch (_: ApiException) {}
        val body = server.takeRequest().body!!.utf8()
        listOf("\"media_file_id\":7771", "\"start_ms\":26922", "\"target\":\"browser\"", "\"audio_track_switching\":true", "\"max_height\":1080", "h264:high:5.1")
            .forEach { assertTrue("missing $it in $body", body.contains(it)) }
    }

    @Test fun `401 is an auth error even without a body`() = runBlocking {
        server.enqueue(MockResponse.Builder().code(401).build())
        try { api.me(); fail() } catch (e: ApiException) { assertTrue(e.isAuth); assertEquals(Codes.UNAUTHENTICATED, e.code) }
    }

    @Test fun `pairing poll waits on 202 and signs in on 200`() = runBlocking {
        server.enqueue(json(202, """{"status":"authorization_pending"}"""))
        assertNull(api.pairPoll("dc"))
        server.enqueue(json(200, """{"token":"t","device":{"id":1,"name":"TV","platform":"google_tv","scope":"view"},"account":{"id":1,"username":"u"}}"""))
        val ok = api.pairPoll("dc")!!
        assertEquals("view", ok.device.scope)
    }

    @Test fun `pairing poll surfaces refusal, expiry and rate limit`() = runBlocking {
        server.enqueue(json(403, """{"code":"access_denied","status":403}"""))
        server.enqueue(json(410, """{"code":"expired","status":410}"""))
        server.enqueue(json(429, """{"code":"too_many_attempts","status":429}""", "Retry-After" to "7"))
        val codes = (1..3).map { try { api.pairPoll("dc"); "ok" } catch (e: ApiException) { e.code + ":" + e.retryAfterSec } }
        assertEquals(listOf("access_denied:null", "expired:null", "too_many_attempts:7"), codes)
    }

    @Test fun `progress goes to the grant address with milliseconds and release`() = runBlocking {
        server.enqueue(MockResponse.Builder().code(204).build())
        api.progress("/stream/pmsg_abc/hls/index.m3u8", 26_922, "paused", release = true)
        val r = server.takeRequest()
        assertEquals("/stream/pmsg_abc/progress", r.url.encodedPath)
        val body = r.body!!.utf8()
        assertTrue(body, body.contains("\"position_ms\":26922"))
        assertTrue(body, body.contains("\"state\":\"paused\""))
        assertTrue(body, body.contains("\"release\":true"))
        assertNull("grant token is the credential", r.headers["Authorization"])
    }

    @Test fun `progress without release omits the flag`() = runBlocking {
        server.enqueue(MockResponse.Builder().code(204).build())
        api.progress("/stream/pmsg_abc/file", 1_000, "playing")
        assertFalse(server.takeRequest().body!!.utf8().contains("release"))
    }

    @Test fun `unreachable server maps to a network error`() = runBlocking {
        val dead = Api(server.url("/"), { null })
        server.close()
        try { dead.serverInfo(); fail() } catch (e: ApiException) { assertEquals(0, e.status); assertTrue(e.code in setOf(Codes.NETWORK, Codes.TIMEOUT)) }
    }
}
