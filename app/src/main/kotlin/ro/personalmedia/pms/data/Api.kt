package ro.personalmedia.pms.data

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.serializer
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Stable error codes, besides the `code` values the server sends. */
object Codes {
    const val NETWORK = "network_unreachable"
    const val TIMEOUT = "timeout"
    const val UNKNOWN_HOST = "unknown_host"
    const val CERT = "certificate_untrusted"
    const val NOT_PMS = "not_pms_server"
    const val CLEARTEXT_PUBLIC = "cleartext_public"
    const val BAD_ADDRESS = "bad_address"
    const val UNAUTHENTICATED = "unauthenticated"
    const val BAD_RESPONSE = "bad_response"
}

class ApiException(
    val status: Int,
    val code: String,
    message: String,
    val retryAfterSec: Int? = null,
    cause: Throwable? = null,
    /** From `invalid_code`: guesses left on this code. */
    val attemptsLeft: Int? = null,
) : Exception(message, cause) {
    val isAuth get() = status == 401 || code == Codes.UNAUTHENTICATED
}

val PmsJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
    encodeDefaults = true
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) { cont.resume(response) }
    })
    cont.invokeOnCancellation { cancel() }
}

/** Renews the credential from inside OkHttp's (blocking) call chain; implemented over [TokenManager]. */
interface BlockingRenewer {
    /** Called before an authenticated call: renews first when the access token is about to expire. */
    fun ensureFresh()
    /** Called after a 401 for the token [sent]; true when a newer token exists and the call may be repeated once. */
    fun renewAfter401(sent: String?): Boolean
}

/**
 * Talks to one server. The device token goes only to `/api/` paths on the server's own host and port;
 * pictures and streams carry their credential in the address, so nothing else ever sees the token.
 */
class Api(
    val base: HttpUrl,
    private val tokenProvider: () -> String?,
    anchors: List<X509Certificate> = emptyList(),
    private val language: () -> String = { "en" },
    private val renewer: BlockingRenewer? = null,
) {
    val client: OkHttpClient

    init {
        val (ssl, tm) = Tls.build(anchors)
        client = OkHttpClient.Builder()
            .sslSocketFactory(ssl, tm)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .addInterceptor(Interceptor { chain ->
                val r = chain.request()
                val ownApi = r.url.host == base.host && r.url.port == base.port && r.url.scheme == base.scheme &&
                    r.url.encodedPath.startsWith(base.encodedPath.trimEnd('/') + "/api/")
                val b = r.newBuilder().header("Accept-Language", language())
                if (ownApi) {
                    // Asks for revision 2 behavior (the server answers 426 unsupported_contract if it cannot serve it).
                    b.header(ContractV2.HEADER, ContractV2.REVISION.toString())
                    renewer?.ensureFresh()
                    tokenProvider()?.let { b.header("Authorization", "Bearer $it") }
                }
                chain.proceed(b.build())
            })
            .authenticator(okhttp3.Authenticator { _, resp ->
                val sent = resp.request.header("Authorization")?.removePrefix("Bearer ")
                // Once per call, and only for a request that carried this server's credential.
                if (renewer == null || sent == null || resp.priorResponse != null || !renewer.renewAfter401(sent)) null
                else tokenProvider()?.let { resp.request.newBuilder().header("Authorization", "Bearer $it").build() }
            })
            .build()
    }

    val host: String get() = base.host

    /**
     * An address the server handed out for the person's browser (`authorization_url`, the pairing page). A server behind `localhost`
     * or an emulator alias names itself that way; the address this device reached it by is used instead. Other schemes are refused.
     */
    fun reachable(url: String): HttpUrl? {
        val u = url.toHttpUrlOrNull() ?: return null
        if (u.scheme != "https" && u.scheme != "http") return null
        val local = u.host in setOf("localhost", "127.0.0.1", "::1", "10.0.2.2", "0.0.0.0")
        return if (local && u.host != base.host) u.newBuilder().scheme(base.scheme).host(base.host).port(base.port).build() else u
    }

    /** Turns a server-relative address (`/artwork/…`, `/stream/…`) into an absolute one on this server only. */
    fun resolve(path: String?): String? {
        if (path.isNullOrBlank()) return null
        val u = base.resolve(path) ?: return null
        return if (u.host == base.host && u.port == base.port) u.toString() else null
    }

    private fun url(path: String, query: Map<String, Any?>): HttpUrl {
        val b = base.newBuilder()
        path.trim('/').split('/').filter { it.isNotEmpty() }.forEach { b.addPathSegment(it) }
        query.forEach { (k, v) -> if (v != null) b.addQueryParameter(k, v.toString()) }
        return b.build()
    }

    private fun mapIo(e: IOException): ApiException = when (e) {
        is UnknownHostException -> ApiException(0, Codes.UNKNOWN_HOST, e.message ?: "", cause = e)
        is SocketTimeoutException -> ApiException(0, Codes.TIMEOUT, e.message ?: "", cause = e)
        is SSLException -> ApiException(0, Codes.CERT, e.message ?: "", cause = e)
        is ConnectException -> ApiException(0, Codes.NETWORK, e.message ?: "", cause = e)
        else -> ApiException(0, Codes.NETWORK, e.message ?: "", cause = e)
    }

    private fun problem(r: Response, text: String): ApiException {
        val p = runCatching { PmsJson.decodeFromString(Problem.serializer(), text) }.getOrNull()
        val retry = r.header("Retry-After")?.toIntOrNull()
        val code = p?.code?.takeIf { it.isNotEmpty() } ?: if (r.code == 401) Codes.UNAUTHENTICATED else "http_${r.code}"
        // A server error page (HTML) is not shown or stored whole: it can echo the request. Only its <title> is kept, to name the cause.
        val pageTitle = if (p == null) Regex("<title>([^<]{1,160})</title>", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.trim() else null
        if (pageTitle != null) runCatching { android.util.Log.w("PmsApi", "HTTP ${r.code} from ${r.request.url.encodedPath}: $pageTitle") }
        return ApiException(r.code, code, p?.detail?.takeIf { it.isNotEmpty() } ?: p?.title ?: pageTitle ?: "HTTP ${r.code}", retry, attemptsLeft = p?.attemptsLeft)
    }

    /** Raw call: returns status and body so callers such as pairing can read 202. */
    suspend fun raw(method: String, path: String, body: JsonElement? = null, query: Map<String, Any?> = emptyMap(), absolute: HttpUrl? = null): Pair<Int, String> {
        val rb = body?.let { PmsJson.encodeToString(JsonElement.serializer(), it).toRequestBody("application/json".toMediaType()) }
            ?: if (method == "POST" || method == "PUT" || method == "PATCH") "{}".toRequestBody("application/json".toMediaType()) else null
        val req = Request.Builder().url(absolute ?: url(path, query)).method(method, rb).header("Accept", "application/json").build()
        // Reading the body is blocking I/O: never do it on the caller's (often main) dispatcher.
        return withContext(Dispatchers.IO) {
            try {
                client.newCall(req).await().use { r ->
                    val text = r.body.string()
                    if (r.code in 200..299) return@withContext r.code to text
                    throw problem(r, text)
                }
            } catch (e: IOException) {
                throw mapIo(e)
            }
        }
    }

    suspend inline fun <reified T> get(path: String, query: Map<String, Any?> = emptyMap()): T = decode(raw("GET", path, query = query).second)

    suspend inline fun <reified T> send(method: String, path: String, body: JsonElement? = null): T = decode(raw(method, path, body).second)

    inline fun <reified T> decode(text: String): T = try {
        PmsJson.decodeFromString(serializer<T>(), text)
    } catch (e: Exception) {
        throw ApiException(200, Codes.BAD_RESPONSE, "Unexpected answer from the server", cause = e)
    }

    // ---- Server and devices (anonymous) ----

    suspend fun serverInfo(): ServerInfo = get(ContractV2.Paths.SERVER)

    suspend fun pairStart(deviceName: String, platform: String = "google_tv"): PairStart =
        send("POST", "/api/v1/devices/pair", buildJsonObject { put("name", deviceName); put("platform", platform) })

    /** Null while the person has not decided; throws `access_denied`, `expired`, `too_many_attempts`. */
    suspend fun pairPoll(deviceCode: String): SessionGrant? {
        val (code, text) = raw("POST", "/api/v1/devices/pair/token", buildJsonObject { put("device_code", deviceCode) })
        return if (code == 200) decode<SessionGrant>(text) else null
    }

    // ---- Account (one identity per account per server; no profile calls exist) ----

    suspend fun me(): Me = get(ContractV2.Paths.ME)

    suspend fun permissions(): Permissions = get(ContractV2.Paths.PERMISSIONS)

    // ---- Catalog ----

    suspend fun home(): Home = get("/api/v1/home")
    suspend fun libraries(): List<Library> = get<Page<Library>>("/api/v1/libraries").data
    suspend fun titles(kind: String, page: Int, perPage: Int = 60, q: String? = null, state: String? = null, sort: String? = null, reverse: Boolean = false, library: Long? = null): Page<Card> =
        get("/api/v1/titles", mapOf("kind" to kind, "page" to page, "per_page" to perPage, "q" to q, "state" to state, "sort" to sort, "reverse" to (if (reverse) 1 else null), "library" to library))

    suspend fun search(q: String): SearchResults = get("/api/v1/search", mapOf("q" to q))
    suspend fun title(id: Long): TitleDetails = get("/api/v1/titles/$id")
    suspend fun children(id: Long, page: Int = 1): Page<Child> = get("/api/v1/titles/$id/children", mapOf("page" to page, "per_page" to 200))
    suspend fun state(id: Long): FileState = get("/api/v1/titles/$id/state")
    suspend fun next(id: Long, fileId: Long?): NextResponse = get("/api/v1/titles/$id/next", mapOf("media_file_id" to fileId))
    suspend fun setWatched(id: Long, watched: Boolean) { raw(if (watched) "PUT" else "DELETE", "/api/v1/titles/$id/watched") }
    suspend fun removeFromContinue(id: Long) { raw("DELETE", "/api/v1/titles/$id/continue") }

    // ---- Playback ----

    suspend fun startPlayback(req: PlaybackRequest): PlaybackSession =
        send("POST", "/api/v1/playback", PmsJson.encodeToJsonElement(PlaybackRequest.serializer(), req))

    suspend fun playbackStatus(id: String): PlaybackStatus = get("/api/v1/playback/$id")
    suspend fun playbackSeek(id: String, positionMs: Long): PlaybackStatus =
        send("POST", "/api/v1/playback/$id/seek", buildJsonObject { put("position_ms", positionMs) })

    suspend fun stopPlayback(id: String) { raw("DELETE", "/api/v1/playback/$id") }

    /** The grant token in [streamUrl] is the credential; no header is added for these paths. */
    suspend fun progress(streamUrl: String, positionMs: Long, state: String, release: Boolean = false): Int {
        val grant = base.resolve(streamUrl.substringBefore("/hls/").substringBefore("/file").substringBefore("/subtitles/")) ?: return 0
        val target = grant.newBuilder().addPathSegment("progress").build()
        val body = buildJsonObject {
            put("position_ms", positionMs); put("state", state)
            if (release) put("release", true)
        }
        return raw("POST", "", body, absolute = target).first
    }

    companion object {
        /**
         * Accepts what people type: "nas.local:8091", "192.168.1.10", "https://pms.example.com/".
         * Without a scheme HTTPS is meant; the caller may fall back to HTTP on a private address.
         */
        fun normalize(input: String, defaultScheme: String = "https"): HttpUrl? {
            var s = input.trim()
            if (s.isEmpty()) return null
            if (!s.contains("://")) s = "$defaultScheme://$s"
            val u = s.toHttpUrlOrNull() ?: return null
            if (u.scheme != "http" && u.scheme != "https") return null
            return u.newBuilder().query(null).fragment(null).encodedPath(u.encodedPath.trimEnd('/') + "/").build()
        }
    }
}

@Suppress("unused")
internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.content
