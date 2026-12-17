@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package ro.personalmedia.pms.player

import ro.personalmedia.pms.BuildConfig
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ro.personalmedia.pms.cast.CastException
import ro.personalmedia.pms.cast.CastManager
import ro.personalmedia.pms.cast.CastTarget
import ro.personalmedia.pms.cast.RemoteMedia
import ro.personalmedia.pms.cast.RemoteSession
import ro.personalmedia.pms.cast.RemoteState
import ro.personalmedia.pms.cast.receiverCapabilities
import ro.personalmedia.pms.data.Api
import ro.personalmedia.pms.data.ApiException
import ro.personalmedia.pms.data.AudioTrack
import ro.personalmedia.pms.data.Capabilities
import ro.personalmedia.pms.data.Codes
import ro.personalmedia.pms.data.NextEpisode
import ro.personalmedia.pms.data.PlaybackRequest
import ro.personalmedia.pms.data.PlaybackSession
import ro.personalmedia.pms.data.SubtitleTrack

enum class Phase { Starting, Playing, Error, Ended }

/** What a start is waiting for, so the screen can say it: the server's answer, its conversion, or the video data. */
enum class StartStage { Contacting, Preparing, Loading }

/** What went wrong, in terms the UI can word. [code] is the server code or one of [Codes]. */
data class PlayerError(val code: String, val detail: String = "", val retryable: Boolean = false)

data class PlayerUi(
    val phase: Phase = Phase.Starting,
    val isPlaying: Boolean = false,
    val buffering: Boolean = true,
    val reconnecting: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val bufferedMs: Long = 0,
    val mode: String = "direct",
    val reasons: List<String> = emptyList(),
    val audio: List<AudioTrack> = emptyList(),
    val subtitles: List<SubtitleTrack> = emptyList(),
    val selectedSubtitle: Long? = null,
    val error: PlayerError? = null,
    val next: NextEpisode? = null,
    val autoplay: Boolean = false,
    val videoAspect: Float = 16f / 9f,
    val stage: StartStage = StartStage.Contacting,
    /** [android.os.SystemClock.elapsedRealtime] when the current start began; 0 when not starting. */
    val startedAtMs: Long = 0,
    /** Name of the television the picture is sent to, while casting. */
    val castName: String? = null,
    val castConnecting: Boolean = false,
)

/** The profile's language preferences, applied by the client as the API describes. */
data class TrackPrefs(val audioLang: String?, val subtitleLang: String?, val subtitleMode: String)

/**
 * One viewing: creates the playback session, feeds ExoPlayer, keeps source time (the time of the file, not
 * of a restarted HLS run), reports progress and closes the session. All server calls use [api] only.
 */
class PlaybackController(
    context: Context,
    private val api: Api,
    private val caps: Capabilities,
    private val scope: CoroutineScope,
    private val prefs: TrackPrefs,
    private val titleId: Long?,
    private val isEpisode: Boolean,
    private val title: String = "",
) {
    private val appContext = context.applicationContext
    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui

    val player: ExoPlayer

    private var session: PlaybackSession? = null
    private var fileId: Long = 0
    private var baseOffsetMs = 0L
    private var durationMs = 0L
    private var touched = false
    /** The file played to its end; the closing report then says `ended`, not `paused`. */
    private var ended = false
    private var closed = false
    private var forcedStream = false
    private var recoverAttempts = 0
    private var startJob: Job? = null
    private var tickJob: Job? = null
    private var lastReportAt = 0L
    private var pendingSubtitle: Long? = null
    private var appliedInitialTracks = false
    private var streamUrl: String? = null
    private var watchdog: Job? = null
    private var firstFrameReady = false
    private var remote: RemoteSession? = null
    private var remoteTarget: CastTarget? = null
    private var remoteJob: Job? = null
    private var lastRemoteState: RemoteState? = null

    /** Reports one at a time, never lost silently (see [ProgressReporter]). A debug build logs every answer other than 204, never the address or token. */
    private val reporter = ProgressReporter(
        send = { url, pos, state, release -> api.progress(url, pos, state, release) },
        note = { status, code -> if (BuildConfig.DEBUG) android.util.Log.w("PmsProgress", "progress report answered $status $code") },
    )

    init {
        val media = api.client.newBuilder().callTimeout(0, TimeUnit.MILLISECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        val factory = DefaultMediaSourceFactory(appContext).setDataSourceFactory(OkHttpDataSource.Factory(media))
        player = ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(factory)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(20_000, 60_000, 2_500, 5_000).build())
            .setHandleAudioBecomingNoisy(true)
            .setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            .build()
        player.addListener(listener())
    }

    // ---- Public actions ----

    fun start(fileId: Long, startMs: Long, audioIndex: Int? = null, subtitleId: Long? = null) {
        this.fileId = fileId
        pendingSubtitle = subtitleId
        open(startMs, audioIndex, subtitleId)
    }

    fun togglePlay() {
        val r = remote
        if (r != null) { if (r.status.value.state == RemoteState.Playing) r.pause() else r.play() }
        else if (player.isPlaying) player.pause() else player.play()
    }

    /** Whether the picture is playing now, on this device or on the television. */
    private fun playingNow(): Boolean = remote?.let { it.status.value.state == RemoteState.Playing } ?: player.isPlaying

    /** Position and length of the loaded media on whichever screen plays it. */
    private fun mediaPosition(): Long = remote?.status?.value?.positionMs ?: player.currentPosition
    private fun mediaDuration(): Long = remote?.let { r -> r.status.value.durationMs.takeIf { it > 0 } ?: C.TIME_UNSET } ?: player.duration
    private fun seekMedia(ms: Long) { remote?.seek(ms) ?: player.seekTo(ms) }

    fun seekBy(deltaMs: Long) = seekTo(sourcePosition() + deltaMs)

    fun seekTo(sourceMs: Long) {
        val target = sourceMs.coerceIn(0, (durationMs - 1_000).coerceAtLeast(0))
        touched = true
        val s = session ?: return
        if (s.mode == "direct") {
            seekMedia(target)
        } else {
            val local = target - baseOffsetMs
            val produced = mediaDuration()
            if (local >= 0 && produced != C.TIME_UNSET && local <= produced - 3_000) {
                seekMedia(local)
            } else {
                restartRun(target)
            }
        }
        _ui.update { it.copy(positionMs = target) }
        report("playing")
    }

    fun selectAudio(index: Int) {
        if (session?.audioTracks?.firstOrNull { it.selected }?.index == index) return
        open(sourcePosition(), index, _ui.value.selectedSubtitle?.takeIf { sid -> _ui.value.subtitles.firstOrNull { it.id == sid }?.url == null })
    }

    /** Text subtitles switch on the player; an image subtitle burnt in by the server needs a new session. */
    fun selectSubtitle(id: Long?) {
        val track = _ui.value.subtitles.firstOrNull { it.id == id }
        if (id != null && track == null) return
        if (track != null && track.url == null) {
            if (track.burnIn) open(sourcePosition(), session?.audioTracks?.firstOrNull { it.selected }?.index, id)
            return
        }
        applySubtitle(id)
    }

    fun retry() {
        // A television that could not play it: the retry plays it on this device instead of asking the same television again.
        if (remote != null && _ui.value.error?.code == CAST_FAILED) { stopCasting(); return }
        _ui.update { it.copy(error = null, phase = Phase.Starting, buffering = true) }
        open(sourcePosition(), session?.audioTracks?.firstOrNull { it.selected }?.index, _ui.value.selectedSubtitle)
    }

    fun onBackground() {
        // The television keeps playing when the phone locks or another app comes up.
        if (remote != null) return
        if (player.isPlaying) { player.pause() }
        report("paused", force = true)
    }

    fun sourcePosition(): Long = (baseOffsetMs + mediaPosition()).coerceIn(0, durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE)

    /** Stores the last position, ends the session on the server and frees the player. */
    fun close() {
        if (closed) return
        closed = true
        tickJob?.cancel(); startJob?.cancel(); watchdog?.cancel(); remoteJob?.cancel()
        val s = session
        val pos = sourcePosition()
        val url = streamUrl
        val wasTouched = touched
        remote?.stop()
        remote = null
        player.release()
        if (s != null) {
            val state = if (ended) "ended" else "paused"
            // Not tied to the screen scope, which is cancelled together with the screen.
            CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                val delivered = wasTouched && url != null && reporter.last(url, pos, state, release = true) is ProgressReporter.Outcome.Delivered
                // The report is the only thing that stores the position; the plain stop only frees the stream.
                if (!delivered) runCatching { api.stopPlayback(s.id) }
            }
        }
    }

    // ---- Session handling ----

    private fun open(startMs: Long, audioIndex: Int?, subtitleId: Long?) {
        startJob?.cancel()
        tickJob?.cancel()
        val old = session
        _ui.update { it.copy(phase = Phase.Starting, buffering = true, error = null, next = null) }
        armWatchdog(StartStage.Contacting)
        ended = false
        startJob = scope.launch {
            try {
                if (old != null) {
                    // Hand the old grant back first, keeping what was watched.
                    runCatching {
                        val url = streamUrl
                        val delivered = touched && url != null && reporter.last(url, startMs, "paused", release = true, retry = false, timeoutMs = 5_000) is ProgressReporter.Outcome.Delivered
                        if (!delivered) api.stopPlayback(old.id)
                    }
                }
                val request = PlaybackRequest(fileId, "browser", startMs, audioIndex, subtitleId, activeCaps())
                val s = api.startPlayback(request)
                session = s
                streamUrl = s.url
                durationMs = s.durationMs ?: durationMs
                baseOffsetMs = 0
                if (s.mode != "direct") {
                    _ui.update { it.copy(stage = StartStage.Preparing, mode = s.mode, reasons = s.reasons) }
                    baseOffsetMs = waitForRun(s.id, startMs)
                }
                attach(s, startMs, subtitleId)
            } catch (e: ApiException) {
                fail(e)
            }
        }
    }

    private suspend fun waitForRun(id: String, wanted: Long): Long {
        repeat(40) {
            val st = api.playbackStatus(id)
            if (st.status == "failed" || st.status == "stopped") throw ApiException(422, "stream_failed", st.error ?: "")
            val off = st.actualOffsetMs
            if (off != null && st.status != "created") return off
            delay(500)
        }
        return wanted.coerceAtLeast(0)
    }

    /** What to declare to the server: the television's common ground while casting, otherwise this device. */
    private fun activeCaps() = remoteTarget?.takeIf { remote != null }?.let { receiverCapabilities(it.kind) }
        ?: if (forcedStream) caps.copy(containers = emptyList()) else caps

    private fun attach(s: PlaybackSession, startMs: Long, subtitleId: Long?) {
        if (remote != null) { attachRemote(s, startMs, subtitleId); return }
        val subs = s.subtitles
        val configs = subs.filter { it.url != null }.map { t ->
            val abs = api.resolve(t.url)!!
            val uri = if (baseOffsetMs > 0) Uri.parse(abs).buildUpon().appendQueryParameter("offset_ms", baseOffsetMs.toString()).build() else Uri.parse(abs)
            MediaItem.SubtitleConfiguration.Builder(uri)
                .setId("sub-${t.id}").setMimeType(MimeTypes.TEXT_VTT).setLanguage(t.language).setLabel(subLabel(t)).setSelectionFlags(0).build()
        }
        val abs = api.resolve(s.url) ?: throw ApiException(0, Codes.BAD_RESPONSE, "Bad stream address")
        val item = MediaItem.Builder().setUri(abs).setSubtitleConfigurations(configs).apply {
            if (s.contentType.contains("mpegurl", true)) setMimeType(MimeTypes.APPLICATION_M3U8)
        }.build()
        val chosenSub = subtitleId ?: initialSubtitle(subs)
        pendingSubtitle = chosenSub
        appliedInitialTracks = false
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).clearOverridesOfType(C.TRACK_TYPE_TEXT).build()
        _ui.update {
            it.copy(
                mode = s.mode, reasons = s.reasons, audio = s.audioTracks, subtitles = subs,
                selectedSubtitle = chosenSub, durationMs = durationMs, positionMs = startMs, phase = Phase.Starting, stage = StartStage.Loading,
            )
        }
        player.setMediaItem(item, if (s.mode == "direct") startMs else 0)
        player.prepare()
        player.playWhenReady = true
        startTicker()
    }

    /** Hands the session's address to the television; subtitles go along as one WebVTT track. */
    private fun attachRemote(s: PlaybackSession, startMs: Long, subtitleId: Long?) {
        val r = remote ?: return
        val subs = s.subtitles
        val abs = api.resolve(s.url) ?: throw ApiException(0, Codes.BAD_RESPONSE, "Bad stream address")
        val chosen = subtitleId ?: initialSubtitle(subs)
        val sub = subs.firstOrNull { it.id == chosen && it.url != null }
        val subUrl = sub?.let { t ->
            val u = Uri.parse(api.resolve(t.url) ?: return@let null)
            (if (baseOffsetMs > 0) u.buildUpon().appendQueryParameter("offset_ms", baseOffsetMs.toString()).build() else u).toString()
        }
        _ui.update {
            it.copy(
                mode = s.mode, reasons = s.reasons, audio = s.audioTracks, subtitles = subs, selectedSubtitle = if (subUrl != null) chosen else null,
                durationMs = durationMs, positionMs = startMs, phase = Phase.Starting, stage = StartStage.Loading, castConnecting = false,
            )
        }
        lastRemoteState = null
        startTicker()
        startJob = scope.launch {
            try {
                r.load(RemoteMedia(abs, s.contentType.ifBlank { "video/mp4" }, title, if (s.mode == "direct") startMs else 0, subUrl, sub?.language))
            } catch (e: CastException) {
                if (remote === r) castFailed(e.message ?: "")
            }
        }
    }

    // ---- Casting ----

    /** Moves the viewing to a television: a new session fit for it, started where the film is now. */
    fun castTo(target: CastTarget, manager: CastManager) {
        if (closed) return
        val position = sourcePosition()
        val audio = session?.audioTracks?.firstOrNull { it.selected }?.index
        val subtitle = _ui.value.selectedSubtitle
        _ui.update { it.copy(castName = target.name, castConnecting = true) }
        scope.launch {
            val r = try {
                manager.connect(target)
            } catch (e: Exception) {
                _ui.update { it.copy(castName = null, castConnecting = false, error = PlayerError(CAST_FAILED, e.message ?: "", true), phase = Phase.Error, buffering = false) }
                return@launch
            }
            if (closed) { r.stop(); return@launch }
            remote?.stop()
            remote = r
            remoteTarget = target
            player.stop(); player.clearMediaItems()
            observeRemote(r)
            open(position, audio, subtitle)
        }
    }

    /** Brings the viewing back to this device at the television's position. */
    fun stopCasting() {
        val r = remote ?: return
        val position = sourcePosition()
        val audio = session?.audioTracks?.firstOrNull { it.selected }?.index
        val subtitle = _ui.value.selectedSubtitle
        remoteJob?.cancel()
        remote = null; remoteTarget = null
        r.stop()
        _ui.update { it.copy(castName = null, castConnecting = false, error = null) }
        open(position, audio, subtitle)
    }

    private fun observeRemote(r: RemoteSession) {
        remoteJob?.cancel()
        remoteJob = scope.launch {
            r.status.collect { st ->
                if (remote !== r || st.state == lastRemoteState) return@collect
                val before = lastRemoteState
                lastRemoteState = st.state
                when (st.state) {
                    RemoteState.Loading -> _ui.update { it.copy(buffering = true) }
                    RemoteState.Playing -> {
                        recoverAttempts = 0; disarmWatchdog(); touched = true
                        _ui.update { it.copy(phase = Phase.Playing, buffering = false, isPlaying = true, reconnecting = false, startedAtMs = 0) }
                    }
                    RemoteState.Paused -> {
                        disarmWatchdog()
                        _ui.update { it.copy(phase = Phase.Playing, buffering = false, isPlaying = false, startedAtMs = 0) }
                        if (touched && before != null) report("paused", force = true)
                    }
                    RemoteState.Ended -> { disarmWatchdog(); onEnded() }
                    RemoteState.Failed -> castFailed("")
                    // The television went away (switched off, or the session was ended on it): carry on here.
                    RemoteState.Disconnected -> { remoteJob = null; val keep = remote; remote = null; remoteTarget = null; keep?.stop(); _ui.update { it.copy(castName = null) }; open(sourcePosition(), session?.audioTracks?.firstOrNull { it.selected }?.index, _ui.value.selectedSubtitle) }
                }
            }
        }
    }

    private fun castFailed(detail: String) {
        disarmWatchdog()
        _ui.update { it.copy(phase = Phase.Error, buffering = false, isPlaying = false, error = PlayerError(CAST_FAILED, detail, true)) }
    }

    private fun restartRun(target: Long) {
        val s = session ?: return
        startJob?.cancel()
        _ui.update { it.copy(buffering = true) }
        armWatchdog(StartStage.Preparing)
        startJob = scope.launch {
            try {
                api.playbackSeek(s.id, target)
                val off = waitForRun(s.id, target)
                baseOffsetMs = off
                attach(s, target, _ui.value.selectedSubtitle)
            } catch (e: ApiException) {
                if (e.code == "not_found" || e.status == 404) open(target, s.audioTracks.firstOrNull { it.selected }?.index, _ui.value.selectedSubtitle) else fail(e)
            }
        }
    }

    private fun initialSubtitle(subs: List<SubtitleTrack>): Long? {
        val usable = subs.filter { it.url != null }
        val lang = prefs.subtitleLang
        return when (prefs.subtitleMode) {
            "always" -> (usable.firstOrNull { it.language == lang && !it.forced } ?: usable.firstOrNull { !it.forced })?.id
            "forced" -> (usable.firstOrNull { it.forced && (lang == null || it.language == lang) } ?: usable.firstOrNull { it.forced })?.id
            else -> null
        }
    }

    private fun subLabel(t: SubtitleTrack): String =
        buildString {
            append(langName(t.language) ?: "?")
            if (t.forced) append(" · forced")
            if (t.sdh) append(" · SDH")
        }

    private fun applySubtitle(id: Long?) {
        _ui.update { it.copy(selectedSubtitle = id) }
        var params = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
        if (id == null) {
            params = params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            val group = player.currentTracks.groups.firstOrNull { g ->
                g.type == C.TRACK_TYPE_TEXT && (0 until g.length).any { g.getTrackFormat(it).id?.endsWith("sub-$id") == true }
            }
            if (group != null) params = params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
        }
        player.trackSelectionParameters = params.build()
    }

    /**
     * A start that never shows a first frame ends with a message and a retry instead of an endless spinner.
     * Only the first frame of a start counts: stalls during playback are handled by the reconnect path.
     */
    private fun armWatchdog(stage: StartStage) {
        watchdog?.cancel()
        firstFrameReady = false
        val began = SystemClock.elapsedRealtime()
        _ui.update { it.copy(stage = stage, startedAtMs = began) }
        watchdog = scope.launch {
            while (isActive) {
                delay(1_000)
                if (firstFrameReady || closed) return@launch
                val limit = if (session?.mode.let { it == null || it == "direct" }) START_TIMEOUT_MS else CONVERT_START_TIMEOUT_MS
                if (SystemClock.elapsedRealtime() - began >= limit) {
                    startJob?.cancel()
                    runCatching { player.stop() }
                    _ui.update { it.copy(phase = Phase.Error, buffering = false, isPlaying = false, reconnecting = false, startedAtMs = 0, error = PlayerError(START_TIMEOUT, "${limit / 1000}", true)) }
                    return@launch
                }
            }
        }
    }

    private fun disarmWatchdog() {
        firstFrameReady = true
        watchdog?.cancel()
    }

    private fun fail(e: ApiException) {
        disarmWatchdog()
        _ui.update { it.copy(phase = Phase.Error, buffering = false, isPlaying = false, error = PlayerError(e.code, e.message ?: "", retryable = e.code in RETRYABLE || e.status == 0)) }
    }

    // ---- Player events ----

    private fun listener() = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            when (state) {
                Player.STATE_READY -> { recoverAttempts = 0; disarmWatchdog(); _ui.update { it.copy(phase = Phase.Playing, buffering = false, reconnecting = false, startedAtMs = 0) } }
                Player.STATE_BUFFERING -> _ui.update { it.copy(buffering = true) }
                Player.STATE_ENDED -> onEnded()
                else -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _ui.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying) { touched = true; ended = false }
            if (!isPlaying && player.playbackState != Player.STATE_ENDED && touched) report("paused", force = true)
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (!appliedInitialTracks && tracks.groups.any { it.type == C.TRACK_TYPE_TEXT }) {
                appliedInitialTracks = true
                pendingSubtitle?.let { applySubtitle(it) }
            }
        }

        override fun onVideoSizeChanged(size: androidx.media3.common.VideoSize) {
            if (size.height > 0) _ui.update { it.copy(videoAspect = size.width * size.pixelWidthHeightRatio / size.height) }
        }

        override fun onPlayerError(error: PlaybackException) = handlePlayerError(error)
    }

    private fun handlePlayerError(e: PlaybackException) {
        val position = sourcePosition()
        disarmWatchdog()
        when (e.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_TIMEOUT,
            PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> reconnect(position)
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> {
                // The grant was refused or expired: ask for a new one at the same place.
                if (recoverAttempts++ < 2) open(position, session?.audioTracks?.firstOrNull { it.selected }?.index, _ui.value.selectedSubtitle)
                else _ui.update { it.copy(phase = Phase.Error, buffering = false, error = PlayerError("stream_refused", e.message ?: "", true)) }
            }
            else -> {
                if (session?.mode == "direct" && !forcedStream) {
                    // The device could not decode it after all: ask the server to remux or convert.
                    forcedStream = true
                    open(position, session?.audioTracks?.firstOrNull { it.selected }?.index, _ui.value.selectedSubtitle)
                } else {
                    _ui.update { it.copy(phase = Phase.Error, buffering = false, error = PlayerError("decode_failed", e.errorCodeName, true)) }
                }
            }
        }
    }

    private fun reconnect(position: Long) {
        if (closed) return
        _ui.update { it.copy(reconnecting = true, buffering = true) }
        startJob?.cancel()
        startJob = scope.launch {
            var attempt = 0
            while (isActive && attempt < 6) {
                attempt++
                delay(1_500L * attempt)
                try {
                    val id = session?.id ?: return@launch
                    api.playbackStatus(id)
                    player.prepare()
                    return@launch
                } catch (e: ApiException) {
                    if (e.status == 404) { open(position, session?.audioTracks?.firstOrNull { it.selected }?.index, _ui.value.selectedSubtitle); return@launch }
                    if (e.isAuth) { fail(e); return@launch }
                }
            }
            _ui.update { it.copy(phase = Phase.Error, buffering = false, reconnecting = false, error = PlayerError(Codes.NETWORK, "", true)) }
        }
    }

    private fun onEnded() {
        ended = true
        report("ended", force = true)
        _ui.update { it.copy(phase = Phase.Ended, isPlaying = false, positionMs = durationMs) }
        val id = titleId
        if (isEpisode && id != null) {
            scope.launch {
                runCatching { api.next(id, fileId) }.onSuccess { r -> _ui.update { it.copy(next = r.data, autoplay = r.autoplay) } }
            }
        }
    }

    // ---- Progress ----

    private fun startTicker() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (isActive) {
                delay(500)
                val p = sourcePosition()
                _ui.update { it.copy(positionMs = p, bufferedMs = baseOffsetMs + (if (remote != null) mediaPosition() else player.bufferedPosition), durationMs = durationMs) }
                if (playingNow()) report("playing")
            }
        }
    }

    private fun report(state: String, force: Boolean = false) {
        val url = streamUrl ?: return
        val now = System.currentTimeMillis()
        if (!ProgressPolicy.due(now, lastReportAt, force)) return
        if (!touched) return
        lastReportAt = now
        val pos = sourcePosition()
        scope.launch {
            val outcome = if (state == "playing") reporter.playing(url, pos) else reporter.last(url, pos, state)
            // Confirmed access loss (the server says this title is no longer shared with this account): stop at once.
            if (outcome is ProgressReporter.Outcome.Refused && outcome.error.code == ACCESS_REVOKED) { runCatching { player.stop() }; touched = false; fail(outcome.error) }
        }
    }

    companion object {
        const val ACCESS_REVOKED = "access_revoked"
        const val START_TIMEOUT = "start_timeout"
        const val CAST_FAILED = "cast_failed"
        /** How long a start may take before the first frame: a direct file, and a file the server converts first. */
        private const val START_TIMEOUT_MS = 45_000L
        private const val CONVERT_START_TIMEOUT_MS = 90_000L
        private val RETRYABLE = setOf(Codes.NETWORK, Codes.TIMEOUT, START_TIMEOUT, "stream_limit_reached", "transcode_limit_reached", "stream_failed")

        fun langName(code: String?): String? =
            code?.takeIf { it.isNotBlank() }?.let { c -> Locale.forLanguageTag(c).getDisplayLanguage(Locale.getDefault()).takeIf { it.isNotBlank() } ?: c }
    }
}
