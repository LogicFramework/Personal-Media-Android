package ro.personalmedia.pms.cast

import kotlinx.coroutines.flow.StateFlow
import ro.personalmedia.pms.data.Capabilities

/** Where a picture can be sent: a Google Cast receiver or a DLNA/UPnP renderer found on the home network. */
enum class CastKind { Google, Dlna }

data class CastTarget(val id: String, val name: String, val kind: CastKind)

/** What the receiver is asked to play. [url] already carries the server's stream grant, so the receiver needs no header. */
data class RemoteMedia(
    val url: String,
    val mime: String,
    val title: String,
    val startMs: Long,
    val subtitleUrl: String? = null,
    val subtitleLang: String? = null,
)

enum class RemoteState {
    /** Asked to load, nothing shown yet. */
    Loading,
    Playing,
    Paused,

    /** The film reached its end. */
    Ended,

    /** The receiver refused or lost the media. */
    Failed,

    /** The connection to the receiver is gone (TV switched off, session ended from the TV). */
    Disconnected,
}

data class RemoteStatus(val state: RemoteState = RemoteState.Loading, val positionMs: Long = 0, val durationMs: Long = 0)

/** A connection to one receiver. Positions are those of the loaded media (a restarted HLS run counts from its own start). */
interface RemoteSession {
    val status: StateFlow<RemoteStatus>
    suspend fun load(media: RemoteMedia)
    fun play()
    fun pause()
    fun seek(positionMs: Long)

    /** Stops what the receiver plays and lets the connection go. */
    fun stop()
}

class CastException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * What to tell the server a receiver can play, so it sends a file the television accepts (or converts one).
 * Receivers do not report their codecs, so this is a conservative common ground: H.264 up to 1080p, AAC stereo.
 */
fun receiverCapabilities(kind: CastKind): Capabilities = when (kind) {
    CastKind.Google -> Capabilities(
        containers = listOf("mp4"),
        video = listOf("h264:high:4.1"),
        audio = listOf("aac", "mp3"),
        maxHeight = 1080,
        maxAudioChannels = 2,
        hdr = false,
        audioTrackSwitching = false,
        nativeHls = true,
    )
    // A DLNA television is handed one address and plays it as it is; HLS support there is rare.
    CastKind.Dlna -> Capabilities(
        containers = listOf("mp4", "mpegts"),
        video = listOf("h264:high:4.1"),
        audio = listOf("aac", "ac3", "mp3"),
        maxHeight = 1080,
        maxAudioChannels = 2,
        hdr = false,
        audioTrackSwitching = false,
        nativeHls = false,
    )
}
