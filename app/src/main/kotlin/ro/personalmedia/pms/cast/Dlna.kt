package ro.personalmedia.pms.cast

import android.content.Context
import android.net.wifi.WifiManager
import java.io.ByteArrayInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import java.util.concurrent.TimeUnit

/** A UPnP media renderer with an AVTransport service, as found by SSDP. */
data class DlnaDevice(val udn: String, val name: String, val controlUrl: String, val serviceType: String)

/** The parts of UPnP that do not need a network, kept apart so they can be tested. */
object DlnaProtocol {
    const val SEARCH_TARGET = "urn:schemas-upnp-org:device:MediaRenderer:1"

    fun searchRequest(): ByteArray =
        ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $SEARCH_TARGET\r\nUSER-AGENT: Android/1 UPnP/1.0 PersonalMedia/1\r\n\r\n").toByteArray()

    /** The LOCATION header of an SSDP answer, or null when the packet is not an answer to our search. */
    fun locationOf(packet: String): String? {
        val lines = packet.split("\r\n", "\n")
        if (lines.isEmpty() || !lines[0].startsWith("HTTP/1.1 200")) return null
        return lines.drop(1).firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }?.substringAfter(':')?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun parse(xml: String): org.w3c.dom.Document? {
        // A device description has no use for a DOCTYPE; refusing it closes the door on entity tricks from the network.
        if (xml.contains("<!DOCTYPE", ignoreCase = true) || xml.contains("<!ENTITY", ignoreCase = true)) return null
        return runCatching {
            DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))
        }.getOrNull()
    }

    private fun Element.text(tag: String): String? = getElementsByTagName(tag).item(0)?.textContent?.trim()?.takeIf { it.isNotEmpty() }

    /** A renderer's description: its name and where AVTransport is controlled. Null when it cannot play media. */
    fun parseDescription(xml: String, location: String): DlnaDevice? {
        val doc = parse(xml) ?: return null
        val root = doc.documentElement ?: return null
        val device = root.getElementsByTagName("device").item(0) as? Element ?: return null
        val services = root.getElementsByTagName("service")
        var control: String? = null
        var type: String? = null
        for (i in 0 until services.length) {
            val s = services.item(i) as? Element ?: continue
            val t = s.text("serviceType") ?: continue
            if (t.startsWith("urn:schemas-upnp-org:service:AVTransport:")) { type = t; control = s.text("controlURL"); break }
        }
        if (control == null || type == null) return null
        val base = (root.text("URLBase") ?: location).toHttpUrlOrNull() ?: location.toHttpUrlOrNull() ?: return null
        val abs = base.resolve(control)?.toString() ?: return null
        val name = device.text("friendlyName") ?: device.text("modelName") ?: return null
        return DlnaDevice(device.text("UDN") ?: abs, name, abs, type)
    }

    fun escape(s: String): String = buildString(s.length + 8) {
        for (c in s) when (c) {
            '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;"); '"' -> append("&quot;"); '\'' -> append("&apos;")
            else -> append(c)
        }
    }

    fun envelope(serviceType: String, action: String, args: List<Pair<String, String>>): String =
        "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">" +
            "<s:Body><u:$action xmlns:u=\"$serviceType\">" + args.joinToString("") { (k, v) -> "<$k>${escape(v)}</$k>" } + "</u:$action></s:Body></s:Envelope>"

    /** The metadata a renderer reads the title and the media type from. It travels XML-escaped inside the SOAP argument. */
    fun didl(title: String, url: String, mime: String): String =
        "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">" +
            "<item id=\"0\" parentID=\"-1\" restricted=\"1\"><dc:title>${escape(title)}</dc:title><upnp:class>object.item.videoItem</upnp:class>" +
            "<res protocolInfo=\"http-get:*:${escape(mime)}:DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\">${escape(url)}</res></item></DIDL-Lite>"

    /** The text of the first element called [tag] in a SOAP answer. */
    fun field(xml: String, tag: String): String? =
        parse(xml)?.getElementsByTagName(tag)?.item(0)?.textContent?.trim()

    /** "H:MM:SS(.fff)" as milliseconds; null for "NOT_IMPLEMENTED" and other junk. */
    fun parseTime(t: String?): Long? {
        if (t.isNullOrBlank()) return null
        val parts = t.trim().removePrefix("+").split(":")
        if (parts.size != 3) return null
        val h = parts[0].toLongOrNull() ?: return null
        val m = parts[1].toLongOrNull() ?: return null
        val s = parts[2].toDoubleOrNull() ?: return null
        return ((h * 3600 + m * 60 + s) * 1000).toLong()
    }

    fun formatTime(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d:%02d".format(total / 3600, total % 3600 / 60, total % 60)
    }
}

/** Looks for DLNA renderers: one SSDP search, then each answer's description is read. */
class DlnaDiscovery(context: Context, private val http: OkHttpClient = defaultClient()) {
    private val app = context.applicationContext

    suspend fun scan(listenMs: Long = 3_000): List<DlnaDevice> = withContext(Dispatchers.IO) {
        val wifi = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = runCatching { wifi?.createMulticastLock("pms-ssdp")?.apply { setReferenceCounted(false); acquire() } }.getOrNull()
        val locations = linkedSetOf<String>()
        try {
            DatagramSocket().use { socket ->
                socket.soTimeout = 500
                val group = InetAddress.getByName("239.255.255.250")
                val ask = DlnaProtocol.searchRequest()
                repeat(2) { runCatching { socket.send(DatagramPacket(ask, ask.size, group, 1900)) } }
                val end = System.currentTimeMillis() + listenMs
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < end) {
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        socket.receive(p)
                        DlnaProtocol.locationOf(String(p.data, 0, p.length))?.let { locations += it }
                    } catch (_: SocketTimeoutException) {
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { lock?.release() }
        }
        locations.mapNotNull { loc -> describe(loc) }.distinctBy { it.udn }
    }

    private fun describe(location: String): DlnaDevice? {
        // Only a private address is a television in the house; the answer of a stranger is not followed.
        val url = location.toHttpUrlOrNull() ?: return null
        if (!isPrivateHost(url)) return null
        return runCatching {
            http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) return@use null
                val body = r.body.source().apply { request(MAX_DESCRIPTION) }.buffer.snapshot().utf8()
                // The control address must be a television in the house too, whatever the description says.
                DlnaProtocol.parseDescription(body, location)?.takeIf { d -> d.controlUrl.toHttpUrlOrNull()?.let(::isPrivateHost) == true }
            }
        }.getOrNull()
    }

    companion object {
        private const val MAX_DESCRIPTION = 256L * 1024

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS).readTimeout(3, TimeUnit.SECONDS).callTimeout(6, TimeUnit.SECONDS).build()

        fun isPrivateHost(url: HttpUrl): Boolean {
            val h = url.host
            val v4 = h.split(".").mapNotNull { it.toIntOrNull() }
            if (v4.size == 4) {
                return v4[0] == 10 || (v4[0] == 172 && v4[1] in 16..31) || (v4[0] == 192 && v4[1] == 168) || (v4[0] == 169 && v4[1] == 254)
            }
            return h.endsWith(".local") || h.startsWith("fe80:") || h.startsWith("fd") || h.startsWith("fc")
        }
    }
}

/** Plays on one DLNA renderer by SOAP calls to its AVTransport service, polling it for the position. */
class DlnaSession(
    private val device: DlnaDevice,
    private val scope: CoroutineScope,
    private val http: OkHttpClient = DlnaDiscovery.defaultClient(),
) : RemoteSession {
    private val _status = MutableStateFlow(RemoteStatus())
    override val status: StateFlow<RemoteStatus> = _status

    private var poll: Job? = null
    @Volatile private var stopping = false
    private var sawPlaying = false
    private var failures = 0

    private suspend fun soap(action: String, vararg args: Pair<String, String>): String = withContext(Dispatchers.IO) {
        val body = DlnaProtocol.envelope(device.serviceType, action, listOf("InstanceID" to "0") + args)
        val req = Request.Builder().url(device.controlUrl)
            .header("SOAPACTION", "\"${device.serviceType}#$action\"")
            .post(body.toRequestBody("text/xml; charset=\"utf-8\"".toMediaType())).build()
        http.newBuilder().readTimeout(10, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS).build().newCall(req).execute().use { r ->
            val text = r.body.string()
            if (!r.isSuccessful) throw CastException("${device.name} answered ${r.code} to $action" + (DlnaProtocol.field(text, "errorDescription")?.let { ": $it" } ?: ""))
            text
        }
    }

    override suspend fun load(media: RemoteMedia) {
        sawPlaying = false
        _status.value = RemoteStatus(RemoteState.Loading, media.startMs, 0)
        poll?.cancel()
        runCatching { soap("Stop") }
        try {
            soap("SetAVTransportURI", "CurrentURI" to media.url, "CurrentURIMetaData" to DlnaProtocol.didl(media.title, media.url, media.mime))
            soap("Play", "Speed" to "1")
        } catch (e: CastException) {
            throw e
        } catch (e: Exception) {
            throw CastException("Could not reach ${device.name}", e)
        }
        startPolling(media.startMs)
    }

    private fun startPolling(startMs: Long) {
        poll = scope.launch {
            var pendingSeek = startMs.takeIf { it >= 5_000 }
            while (isActive && !stopping) {
                delay(1_000)
                try {
                    val info = soap("GetTransportInfo")
                    val pos = soap("GetPositionInfo")
                    failures = 0
                    val position = DlnaProtocol.parseTime(DlnaProtocol.field(pos, "RelTime")) ?: _status.value.positionMs
                    val duration = DlnaProtocol.parseTime(DlnaProtocol.field(pos, "TrackDuration")) ?: _status.value.durationMs
                    val state = when (DlnaProtocol.field(info, "CurrentTransportState")) {
                        "PLAYING" -> { sawPlaying = true; RemoteState.Playing }
                        "PAUSED_PLAYBACK", "PAUSED_RECORDING" -> RemoteState.Paused
                        "TRANSITIONING" -> RemoteState.Loading
                        "STOPPED", "NO_MEDIA_PRESENT" ->
                            if (!sawPlaying) RemoteState.Loading
                            else if (duration > 0 && position >= duration - 4_000) RemoteState.Ended
                            else RemoteState.Paused
                        else -> _status.value.state
                    }
                    if (state == RemoteState.Playing && pendingSeek != null) {
                        // Renderers accept a seek only once they play: the film starts at 0 and jumps to where it was.
                        val target = pendingSeek
                        pendingSeek = null
                        runCatching { soap("Seek", "Unit" to "REL_TIME", "Target" to DlnaProtocol.formatTime(target)) }
                    }
                    _status.update { RemoteStatus(state, position, duration) }
                    if (state == RemoteState.Ended) return@launch
                } catch (e: Exception) {
                    if (stopping) return@launch
                    if (++failures >= 5) {
                        _status.update { it.copy(state = if (sawPlaying) RemoteState.Disconnected else RemoteState.Failed) }
                        return@launch
                    }
                }
            }
        }
    }

    override fun play() { scope.launch { runCatching { soap("Play", "Speed" to "1") } } }
    override fun pause() { scope.launch { runCatching { soap("Pause") } } }
    override fun seek(positionMs: Long) {
        _status.update { it.copy(positionMs = positionMs) }
        scope.launch { runCatching { soap("Seek", "Unit" to "REL_TIME", "Target" to DlnaProtocol.formatTime(positionMs)) } }
    }

    override fun stop() {
        stopping = true
        poll?.cancel()
        // Not tied to the screen's scope, which goes away together with the screen.
        CoroutineScope(Dispatchers.IO).launch { runCatching { soap("Stop") } }
    }
}
