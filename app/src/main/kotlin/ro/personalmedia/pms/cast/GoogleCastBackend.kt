package ro.personalmedia.pms.cast

import android.content.Context
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.MediaTrack
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaOptions
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

/** Referenced from the manifest. The stock receiver is enough: it plays an address, so no receiver app has to be registered. */
class PmsCastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions =
        CastOptions.Builder()
            .setReceiverApplicationId(com.google.android.gms.cast.CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
            .setStopReceiverApplicationWhenEndingSession(true)
            .setResumeSavedSession(false)
            // The app has its own player screen: no extra notification or lock-screen controller from the framework.
            .setCastMediaOptions(CastMediaOptions.Builder().setNotificationOptions(null).setMediaSessionEnabled(false).build())
            .build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

/**
 * Google Cast through the platform's MediaRouter: the devices become entries of the app's own list, and choosing one
 * starts a Cast session. Needs Google Play services; [available] is false without it and nothing else is touched then.
 */
class GoogleCastBackend(context: Context) {
    private val app = context.applicationContext

    val available: Boolean = runCatching {
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(app) == ConnectionResult.SUCCESS
    }.getOrDefault(false)

    private val router: MediaRouter? by lazy { if (available) runCatching { MediaRouter.getInstance(app) }.getOrNull() else null }
    private val selector: MediaRouteSelector by lazy {
        MediaRouteSelector.Builder()
            .addControlCategory(com.google.android.gms.cast.CastMediaControlIntent.categoryForCast(com.google.android.gms.cast.CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
            .build()
    }

    private val _targets = MutableStateFlow<List<CastTarget>>(emptyList())
    val targets: StateFlow<List<CastTarget>> = _targets

    private val callback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
    }
    private var discovering = false

    /** Main thread only (MediaRouter's rule). */
    fun startDiscovery() {
        val r = router ?: return
        if (discovering) return
        discovering = true
        r.addCallback(selector, callback, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
        refresh()
    }

    fun stopDiscovery() {
        val r = router ?: return
        if (!discovering) return
        discovering = false
        r.removeCallback(callback)
    }

    private fun refresh() {
        val r = router ?: return
        _targets.value = r.routes
            .filter { !it.isDefault && !it.isBluetooth && it.isEnabled && it.matchesSelector(selector) }
            .map { CastTarget(it.id, it.name, CastKind.Google) }
    }

    private suspend fun castContext(): CastContext = suspendCancellableCoroutine { cont ->
        try {
            CastContext.getSharedInstance(app, Executors.newSingleThreadExecutor())
                .addOnSuccessListener { if (cont.isActive) cont.resume(it) }
                .addOnFailureListener { if (cont.isActive) cont.resumeWithException(CastException("Cast is not available", it)) }
        } catch (e: Exception) {
            cont.resumeWithException(CastException("Cast is not available", e))
        }
    }

    /** Selects the receiver and waits until its session is up. Main thread. */
    suspend fun connect(target: CastTarget): RemoteSession {
        val r = router ?: throw CastException("Google Cast is not available on this device")
        val ctx = castContext()
        val route = r.routes.firstOrNull { it.id == target.id } ?: throw CastException("The device is no longer there")
        val manager = ctx.sessionManager
        val session = withTimeout(20_000) {
            suspendCancellableCoroutine<CastSession> { cont ->
                val listener = object : SessionManagerListener<CastSession> {
                    override fun onSessionStarted(s: CastSession, sessionId: String) = done(s)
                    override fun onSessionResumed(s: CastSession, wasSuspended: Boolean) = done(s)
                    override fun onSessionStartFailed(s: CastSession, error: Int) = fail("Cast session failed ($error)")
                    override fun onSessionResumeFailed(s: CastSession, error: Int) = fail("Cast session failed ($error)")
                    override fun onSessionStarting(s: CastSession) = Unit
                    override fun onSessionResuming(s: CastSession, sessionId: String) = Unit
                    override fun onSessionEnding(s: CastSession) = Unit
                    override fun onSessionEnded(s: CastSession, error: Int) = Unit
                    override fun onSessionSuspended(s: CastSession, reason: Int) = Unit

                    private fun done(s: CastSession) { manager.removeSessionManagerListener(this, CastSession::class.java); resumeOnce(cont) { it.resume(s) } }
                    private fun fail(m: String) { manager.removeSessionManagerListener(this, CastSession::class.java); resumeOnce(cont) { it.resumeWithException(CastException(m)) } }
                }
                manager.addSessionManagerListener(listener, CastSession::class.java)
                cont.invokeOnCancellation { manager.removeSessionManagerListener(listener, CastSession::class.java) }
                val current = manager.currentCastSession
                if (current != null && current.isConnected && r.selectedRoute.id == route.id) listener.onSessionResumed(current, false)
                else r.selectRoute(route)
            }
        }
        val client = session.remoteMediaClient ?: throw CastException("The device did not accept the connection")
        return GoogleSession(ctx, client)
    }

    private inline fun <T> resumeOnce(cont: CancellableContinuation<T>, block: (CancellableContinuation<T>) -> Unit) {
        if (cont.isActive) block(cont)
    }

    private class GoogleSession(private val ctx: CastContext, private val client: RemoteMediaClient) : RemoteSession {
        private val _status = MutableStateFlow(RemoteStatus())
        override val status: StateFlow<RemoteStatus> = _status
        private var loaded = false
        private var ended = false

        private val callback = object : RemoteMediaClient.Callback() {
            override fun onStatusUpdated() = publish()
            override fun onMetadataUpdated() = publish()
        }
        private val progress = RemoteMediaClient.ProgressListener { position, duration ->
            _status.update { it.copy(positionMs = position.coerceAtLeast(0), durationMs = duration.coerceAtLeast(0)) }
        }
        private val sessionListener = object : SessionManagerListener<CastSession> {
            override fun onSessionEnded(s: CastSession, error: Int) { if (!ended) _status.update { it.copy(state = RemoteState.Disconnected) } }
            override fun onSessionSuspended(s: CastSession, reason: Int) = Unit
            override fun onSessionStarted(s: CastSession, sessionId: String) = Unit
            override fun onSessionStarting(s: CastSession) = Unit
            override fun onSessionStartFailed(s: CastSession, error: Int) = Unit
            override fun onSessionEnding(s: CastSession) = Unit
            override fun onSessionResumed(s: CastSession, wasSuspended: Boolean) = Unit
            override fun onSessionResuming(s: CastSession, sessionId: String) = Unit
            override fun onSessionResumeFailed(s: CastSession, error: Int) = Unit
        }

        init {
            client.registerCallback(callback)
            client.addProgressListener(progress, 500)
            ctx.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
        }

        private fun publish() {
            val ms = client.mediaStatus ?: return
            val state = when (ms.playerState) {
                MediaStatus.PLAYER_STATE_PLAYING -> RemoteState.Playing
                MediaStatus.PLAYER_STATE_PAUSED -> RemoteState.Paused
                MediaStatus.PLAYER_STATE_BUFFERING, MediaStatus.PLAYER_STATE_LOADING -> RemoteState.Loading
                MediaStatus.PLAYER_STATE_IDLE -> when (ms.idleReason) {
                    MediaStatus.IDLE_REASON_FINISHED -> RemoteState.Ended
                    MediaStatus.IDLE_REASON_ERROR -> RemoteState.Failed
                    // Cancelled/interrupted: another sender took over, or we are loading the next media.
                    else -> if (loaded) null else RemoteState.Loading
                }
                else -> null
            } ?: return
            _status.update { it.copy(state = state, durationMs = client.streamDuration.coerceAtLeast(0)) }
        }

        override suspend fun load(media: RemoteMedia) {
            val meta = MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE).apply { putString(MediaMetadata.KEY_TITLE, media.title) }
            val tracks = if (media.subtitleUrl != null) listOf(
                MediaTrack.Builder(SUBTITLE_TRACK_ID, MediaTrack.TYPE_TEXT)
                    .setSubtype(MediaTrack.SUBTYPE_SUBTITLES).setContentId(media.subtitleUrl).setContentType("text/vtt")
                    .setLanguage(media.subtitleLang).setName(media.subtitleLang ?: "Subtitles").build(),
            ) else emptyList()
            val info = MediaInfo.Builder(media.url)
                .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
                .setContentType(media.mime)
                .setMetadata(meta)
                .setMediaTracks(tracks)
                .build()
            val request = MediaLoadRequestData.Builder()
                .setMediaInfo(info).setAutoplay(true).setCurrentTime(media.startMs)
                .apply { if (tracks.isNotEmpty()) setActiveTrackIds(longArrayOf(SUBTITLE_TRACK_ID)) }
                .build()
            _status.value = RemoteStatus(RemoteState.Loading, media.startMs, 0)
            loaded = false
            suspendCancellableCoroutine<Unit> { cont ->
                client.load(request).setResultCallback { r ->
                    if (!cont.isActive) return@setResultCallback
                    if (r.status.isSuccess) { loaded = true; cont.resume(Unit) } else cont.resumeWithException(CastException("The device could not load the video (${r.status.statusCode})"))
                }
            }
        }

        override fun play() { client.play() }
        override fun pause() { client.pause() }
        override fun seek(positionMs: Long) {
            client.seek(MediaSeekOptions.Builder().setPosition(positionMs).build())
            _status.update { it.copy(positionMs = positionMs) }
        }

        override fun stop() {
            ended = true
            runCatching { client.unregisterCallback(callback) }
            runCatching { client.removeProgressListener(progress) }
            runCatching { ctx.sessionManager.removeSessionManagerListener(sessionListener, CastSession::class.java) }
            runCatching { ctx.sessionManager.endCurrentSession(true) }
        }

        private companion object { const val SUBTITLE_TRACK_ID = 1L }
    }
}
