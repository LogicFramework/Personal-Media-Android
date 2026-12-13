@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package ro.personalmedia.pms.ui.common

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale as drawScale
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import ro.personalmedia.pms.cast.CastKind
import ro.personalmedia.pms.cast.CastManager
import ro.personalmedia.pms.cast.CastTarget
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ro.personalmedia.pms.AppViewModel
import ro.personalmedia.pms.R
import ro.personalmedia.pms.Route
import ro.personalmedia.pms.player.Phase
import ro.personalmedia.pms.player.PlaybackController
import ro.personalmedia.pms.player.PlayerError
import ro.personalmedia.pms.player.StartStage
import ro.personalmedia.pms.player.TrackPrefs

@Composable
fun reasonText(code: String): String = when (code) {
    "container_unsupported" -> stringResource(R.string.reason_container_unsupported)
    "audio_track_not_default" -> stringResource(R.string.reason_audio_track_not_default)
    "video_codec_unsupported" -> stringResource(R.string.reason_video_codec_unsupported)
    "video_profile_unsupported" -> stringResource(R.string.reason_video_profile_unsupported)
    "video_level_unsupported" -> stringResource(R.string.reason_video_level_unsupported)
    "video_resolution_unsupported" -> stringResource(R.string.reason_video_resolution_unsupported)
    "hdr_unsupported" -> stringResource(R.string.reason_hdr_unsupported)
    "video_codec_not_streamable" -> stringResource(R.string.reason_video_codec_not_streamable)
    "audio_codec_unsupported" -> stringResource(R.string.reason_audio_codec_unsupported)
    "audio_codec_not_streamable" -> stringResource(R.string.reason_audio_codec_not_streamable)
    "image_subtitle_unsupported" -> stringResource(R.string.reason_image_subtitle_unsupported)
    else -> stringResource(R.string.reason_other, code)
}

@Composable
fun playerErrorText(e: PlayerError): String = when (e.code) {
    "video_transcode_disabled" -> stringResource(R.string.perr_video_transcode_disabled)
    "image_subtitle_unsupported" -> stringResource(R.string.perr_image_subtitle_unsupported)
    "audio_transcode_disabled" -> stringResource(R.string.perr_audio_transcode_disabled)
    "hdr_unsupported" -> stringResource(R.string.perr_hdr_unsupported)
    "hdr_transcode_unsupported" -> stringResource(R.string.perr_hdr_transcode_unsupported)
    "video_transcode_4k_unsupported" -> stringResource(R.string.perr_video_transcode_4k_unsupported)
    "transcode_target_unsupported" -> stringResource(R.string.perr_transcode_target_unsupported)
    "video_stream_missing" -> stringResource(R.string.perr_video_stream_missing)
    "file_missing" -> stringResource(R.string.perr_file_missing)
    "file_not_ready" -> stringResource(R.string.perr_file_not_ready)
    "stream_limit_reached" -> stringResource(R.string.perr_stream_limit_reached)
    "transcode_limit_reached" -> stringResource(R.string.perr_transcode_limit_reached)
    "stream_failed" -> stringResource(R.string.perr_stream_failed)
    "stream_refused" -> stringResource(R.string.perr_stream_refused)
    PlaybackController.ACCESS_REVOKED -> stringResource(R.string.perr_access_revoked)
    PlaybackController.START_TIMEOUT -> stringResource(R.string.perr_start_timeout, e.detail.toIntOrNull() ?: 45)
    PlaybackController.CAST_FAILED -> stringResource(R.string.perr_cast_failed, if (e.detail.isBlank()) "" else " (${e.detail})")
    "decode_failed" -> stringResource(R.string.perr_decode_failed, e.detail)
    ro.personalmedia.pms.data.Codes.NETWORK, ro.personalmedia.pms.data.Codes.TIMEOUT, ro.personalmedia.pms.data.Codes.UNKNOWN_HOST -> stringResource(R.string.perr_network)
    else -> errorText(ro.personalmedia.pms.data.ApiException(0, e.code, e.detail))
}

@Composable
fun modeLabel(mode: String): String = when (mode) {
    "remux" -> stringResource(R.string.mode_remux)
    "audio_transcode" -> stringResource(R.string.mode_audio_transcode)
    "video_transcode" -> stringResource(R.string.mode_video_transcode)
    else -> stringResource(R.string.mode_direct)
}

private enum class Dialog { None, Audio, Subtitles, Info, Cast }

@Composable
fun PlayerScreen(vm: AppViewModel, route: Route.Player, tv: Boolean) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val profile by vm.identity.collectAsState()
    val api = vm.api ?: run { vm.back(); return }

    val controller = remember(route) {
        PlaybackController(
            context, api, vm.capabilities(), scope,
            TrackPrefs(profile?.preferredAudioLang, profile?.preferredSubtitleLang, profile?.subtitleMode ?: "off"),
            route.titleId, route.isEpisode, route.name,
        )
    }
    val cast = remember { CastManager(context, scope) }
    DisposableEffect(cast) { onDispose { cast.release() } }
    val ui by controller.ui.collectAsState()

    // Start once: read the file's audio tracks to apply the profile's language, then ask the server for a session.
    LaunchedEffect(route) {
        var audioIndex: Int? = route.audioIndex
        if (audioIndex == null && profile?.preferredAudioLang != null) {
            vm.call { it.title(route.titleId) }.onSuccess { d ->
                val f = d.files.firstOrNull { it.id == route.fileId }
                val pref = f?.audio?.firstOrNull { it.language == profile?.preferredAudioLang }
                if (pref != null && !pref.default) audioIndex = pref.index
            }
        }
        controller.start(route.fileId, route.startMs, audioIndex)
    }

    // Playback follows the screen: it pauses when the app leaves the foreground (also what a car expects when it restricts the UI).
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    // On Android Automotive the OS pauses (not stops) the activity when driving restrictions begin, and the app
    // must stop video and audio right then. Elsewhere a brief pause (shade, dialog) must not interrupt the film.
    val automotive = remember { view.context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_AUTOMOTIVE) }
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP || (automotive && e == androidx.lifecycle.Lifecycle.Event.ON_PAUSE)) controller.onBackground()
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); controller.close() }
    }
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    // Immersive: hide the system bars while playing, restore them on leaving.
    DisposableEffect(view) {
        val window = (view.context as? android.app.Activity)?.window
        val ctl = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        ctl?.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl?.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        onDispose { ctl?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
    }

    var overlay by remember { mutableStateOf(true) }
    var lastTouch by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var dialog by remember { mutableStateOf(Dialog.None) }
    var hint by remember { mutableStateOf<String?>(null) }
    fun wake() { overlay = true; lastTouch = System.currentTimeMillis() }
    LaunchedEffect(overlay, lastTouch, ui.isPlaying, dialog) {
        if (overlay && ui.isPlaying && dialog == Dialog.None) { delay(4500); if (System.currentTimeMillis() - lastTouch >= 4400) overlay = false }
    }
    LaunchedEffect(hint) { if (hint != null) { delay(900); hint = null } }

    BackHandler {
        when {
            dialog != Dialog.None -> dialog = Dialog.None
            tv && overlay && ui.phase == Phase.Playing && ui.isPlaying -> overlay = false
            else -> vm.back()
        }
    }

    val root = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { root.requestFocus() } }
    var width by remember { mutableLongStateOf(1) }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onSizeChanged { width = it.width.toLong().coerceAtLeast(1) }
            .focusRequester(root).focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val code = ev.key.nativeKeyCode
                // With the controls shown, arrow keys move focus between them; the rest is shortcuts.
                when (code) {
                    AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { controller.togglePlay(); wake(); true }
                    AndroidKeyEvent.KEYCODE_MEDIA_PLAY -> { controller.player.play(); wake(); true }
                    AndroidKeyEvent.KEYCODE_MEDIA_PAUSE -> { controller.player.pause(); wake(); true }
                    AndroidKeyEvent.KEYCODE_MEDIA_REWIND -> { controller.seekBy(-10_000); true }
                    AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { controller.seekBy(30_000); true }
                    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> if (!overlay) { controller.seekBy(-10_000); hint = "−10 s"; true } else { lastTouch = System.currentTimeMillis(); false }
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> if (!overlay) { controller.seekBy(30_000); hint = "+30 s"; true } else { lastTouch = System.currentTimeMillis(); false }
                    AndroidKeyEvent.KEYCODE_DPAD_UP, AndroidKeyEvent.KEYCODE_DPAD_DOWN -> if (!overlay) { wake(); true } else { lastTouch = System.currentTimeMillis(); false }
                    AndroidKeyEvent.KEYCODE_DPAD_CENTER, AndroidKeyEvent.KEYCODE_ENTER, AndroidKeyEvent.KEYCODE_SPACE ->
                        if (!overlay) { controller.togglePlay(); wake(); true } else { lastTouch = System.currentTimeMillis(); false }
                    else -> false
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { if (overlay) overlay = false else wake() },
                    onDoubleTap = { off: Offset ->
                        if (off.x < width / 2) { controller.seekBy(-10_000); hint = "−10 s" } else { controller.seekBy(30_000); hint = "+30 s" }
                        wake()
                    },
                )
            },
    ) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    useController = false
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setKeepContentOnPlayerReset(true)
                    isFocusable = false
                    isFocusableInTouchMode = false
                    player = controller.player
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (ui.buffering && ui.phase != Phase.Error) {
            val elapsedS by produceState(0L, ui.startedAtMs) {
                while (true) { value = if (ui.startedAtMs > 0) (android.os.SystemClock.elapsedRealtime() - ui.startedAtMs) / 1000 else 0; kotlinx.coroutines.delay(1_000) }
            }
            Column(Modifier.align(Alignment.Center).padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.material3.CircularProgressIndicator(color = Pms.Accent)
                val status = when {
                    ui.reconnecting -> stringResource(R.string.player_reconnecting)
                    ui.phase == Phase.Starting -> when (ui.stage) {
                        StartStage.Contacting -> stringResource(R.string.player_stage_contacting)
                        StartStage.Preparing -> stringResource(R.string.player_stage_preparing)
                        StartStage.Loading -> stringResource(R.string.player_stage_loading)
                    }
                    else -> ""
                }
                Text(status, color = Pms.TextHi, style = MaterialTheme.typography.bodyMedium)
                if (ui.phase == Phase.Starting && !ui.reconnecting && elapsedS >= 8) {
                    Text(stringResource(R.string.player_slow, elapsedS.toInt()), color = Pms.TextMid, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        hint?.let { Box(Modifier.align(Alignment.Center).clip(RoundedCornerShape(24.dp)).background(Color(0xAA000000)).padding(horizontal = 18.dp, vertical = 8.dp)) { Text(it, color = Color.White, style = MaterialTheme.typography.titleMedium) } }

        if (overlay && ui.phase != Phase.Error) Controls(controller, route, tv, castable = !tv && !automotive, onBack = { vm.back() }, onDialog = { dialog = it; wake() }, onActivity = { lastTouch = System.currentTimeMillis() })

        ui.error?.let { e ->
            ErrorPanel(e, onRetry = controller::retry, onBack = { vm.back() })
        }

        if (ui.phase == Phase.Ended && ui.next != null) {
            NextEpisodeCard(ui.next!!.title.name, ui.autoplay, onPlay = {
                val n = ui.next!!
                n.mediaFileId?.let { fid -> vm.back(); vm.openPlayer(Route.Player(fid, n.title.id, (n.title.show?.name ?: "") + " · " + n.title.name, 0, true)) }
            }, onStay = { vm.back() })
        } else if (ui.phase == Phase.Ended) {
            LaunchedEffect(Unit) { delay(1200); vm.back() }
        }
    }

    when (dialog) {
        Dialog.Audio -> TrackDialog(
            title = stringResource(R.string.player_audio),
            entries = ui.audio.map { t -> (PlaybackController.langName(t.language) ?: t.label ?: "#${t.index}") + " · " + t.codec.uppercase() + (t.channels?.let { c -> " " + (if (c == 6) "5.1" else if (c == 8) "7.1" else if (c == 2) "2.0" else "${c}ch") } ?: "") to t.selected },
            onPick = { i -> controller.selectAudio(ui.audio[i].index); dialog = Dialog.None },
            onDismiss = { dialog = Dialog.None },
        )
        Dialog.Subtitles -> {
            val subs = ui.subtitles
            val off = stringResource(R.string.player_subtitles_off)
            val entries = listOf(off to (ui.selectedSubtitle == null)) + subs.map { s ->
                val base = (PlaybackController.langName(s.language) ?: "?") + (if (s.forced) " · forced" else "") + (if (s.sdh) " · SDH" else "") + " · " + s.format.uppercase()
                (if (s.url == null) (if (s.burnIn) stringResource(R.string.player_subtitle_image, base) else "$base — " + stringResource(R.string.player_subtitle_unavailable)) else base) to (ui.selectedSubtitle == s.id)
            }
            TrackDialog(
                title = stringResource(R.string.player_subtitles), entries = entries,
                onPick = { i -> controller.selectSubtitle(if (i == 0) null else subs[i - 1].id); dialog = Dialog.None },
                onDismiss = { dialog = Dialog.None },
            )
        }
        Dialog.Info -> AlertDialog(
            onDismissRequest = { dialog = Dialog.None }, containerColor = Pms.Surface,
            title = { Text(stringResource(R.string.player_info), color = Pms.TextHi) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(modeLabel(ui.mode), color = Pms.AccentHi, style = MaterialTheme.typography.titleMedium)
                    if (ui.reasons.isNotEmpty()) {
                        Text(stringResource(R.string.mode_why), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                        ui.reasons.forEach { Text("• " + reasonText(it), color = Pms.TextHi, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            },
            confirmButton = { PmsButton(stringResource(R.string.close), { dialog = Dialog.None }) },
        )
        Dialog.Cast -> CastDialog(
            cast = cast, activeName = ui.castName,
            onPick = { t -> dialog = Dialog.None; controller.castTo(t, cast) },
            onStop = { dialog = Dialog.None; controller.stopCasting() },
            onMirror = {
                dialog = Dialog.None
                // Miracast belongs to the system: the phone's own cast settings do the connecting, and this screen is mirrored as it is.
                val ok = runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_CAST_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
                if (!ok) runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            },
            onDismiss = { dialog = Dialog.None },
        )
        Dialog.None -> Unit
    }
}

@Composable
private fun CastDialog(cast: CastManager, activeName: String?, onPick: (CastTarget) -> Unit, onStop: () -> Unit, onMirror: () -> Unit, onDismiss: () -> Unit) {
    // Looking costs battery and network: only while this list is open.
    DisposableEffect(cast) { cast.startDiscovery(); onDispose { cast.stopDiscovery() } }
    val targets by cast.targets.collectAsState()
    val scanning by cast.scanning.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Pms.Surface,
        title = { Text(stringResource(R.string.cast_title), color = Pms.TextHi) },
        text = {
            LazyColumn(Modifier.widthIn(min = 280.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (activeName != null) item("stop") {
                    FocusBox(onStop, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(10.dp), container = Pms.Accent, focusedContainer = Pms.AccentHi) {
                        Text(stringResource(R.string.cast_stop) + " · " + activeName, Modifier.padding(horizontal = 14.dp), color = Pms.OnAccent, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                items(targets.size, key = { targets[it].kind.name + targets[it].id }) { i ->
                    val t = targets[i]
                    FocusBox({ onPick(t) }, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(10.dp), container = if (t.name == activeName) Pms.SurfaceTop else Pms.SurfaceHigh) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(t.name, Modifier.weight(1f), color = Pms.TextHi, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(stringResource(if (t.kind == CastKind.Google) R.string.cast_kind_google else R.string.cast_kind_dlna), color = Pms.TextMid, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                item("status") {
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (scanning) androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), color = Pms.Accent, strokeWidth = 2.dp)
                        val msg = if (targets.isNotEmpty()) (if (scanning) stringResource(R.string.cast_scanning) else "")
                        else if (scanning) stringResource(R.string.cast_scanning) else stringResource(R.string.cast_none)
                        if (msg.isNotEmpty()) Text(msg, color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                item("mirror") {
                    FocusBox(onMirror, Modifier.fillMaxWidth().height(60.dp), shape = RoundedCornerShape(10.dp), container = Pms.SurfaceHigh) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalArrangement = Arrangement.Center) {
                            Text(stringResource(R.string.cast_mirror), color = Pms.TextHi, style = MaterialTheme.typography.bodyMedium)
                            Text(stringResource(R.string.cast_mirror_hint), color = Pms.TextMid, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = { PmsButton(stringResource(R.string.close), onDismiss, primary = false) },
    )
}

@Composable
private fun Controls(c: PlaybackController, route: Route.Player, tv: Boolean, castable: Boolean, onBack: () -> Unit, onDialog: (Dialog) -> Unit, onActivity: () -> Unit) {
    val ui by c.ui.collectAsState()
    val big = if (tv) 64.dp else 52.dp
    val playFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (tv) runCatching { playFocus.requestFocus() } }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().height(110.dp).background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent))))
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(170.dp).background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color(0xDD000000)))))
        Row(Modifier.statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RoundButton("←", stringResource(R.string.back), 44.dp, onBack)
            Column(Modifier.weight(1f)) {
                Text(route.name, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ui.castName?.let { n ->
                    Text(
                        stringResource(if (ui.castConnecting) R.string.cast_connecting else R.string.cast_playing_on, n),
                        color = Pms.AccentHi, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (castable) CastButton(active = ui.castName != null, description = stringResource(R.string.player_cast), onClick = { onDialog(Dialog.Cast) })
            ModeBadge(ui.mode, onClick = { onDialog(Dialog.Info) })
        }
        // While a start is pending the centre buttons would sit on top of the status text, so they are hidden (not removed: TV focus lands on play).
        Row(Modifier.align(Alignment.Center).alpha(if (ui.phase == Phase.Starting) 0f else 1f), horizontalArrangement = Arrangement.spacedBy(if (tv) 40.dp else 28.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton("↺10", stringResource(R.string.player_back10), big, { c.seekBy(-10_000); onActivity() })
            RoundButton(if (ui.isPlaying) "❚❚" else "▶", stringResource(if (ui.isPlaying) R.string.player_pause else R.string.player_play), big + 16.dp, { c.togglePlay(); onActivity() }, accent = true, focusRequester = playFocus)
            RoundButton("30↻", stringResource(R.string.player_forward30), big, { c.seekBy(30_000); onActivity() })
        }
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SeekBar(ui.positionMs, ui.durationMs, ui.bufferedMs, onSeek = { c.seekTo(it) }, onActivity = onActivity)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(formatTime(ui.positionMs) + " / " + formatTime(ui.durationMs), color = Color.White, style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.weight(1f))
                if (ui.audio.size > 1) PmsButton(stringResource(R.string.player_audio), { onDialog(Dialog.Audio) }, primary = false, height = 38.dp)
                if (ui.subtitles.isNotEmpty()) { Spacer(Modifier.size(8.dp)); PmsButton(stringResource(R.string.player_subtitles), { onDialog(Dialog.Subtitles) }, primary = false, height = 38.dp) }
            }
        }
    }
}

/** The Material "cast" glyph, drawn from its path so no icon library is needed. */
private val CAST_PATH = "M21,3L3,3c-1.1,0 -2,0.9 -2,2v3h2L3,5h18v14h-7v2h7c1.1,0 2,-0.9 2,-2L23,5c0,-1.1 -0.9,-2 -2,-2zM1,18v3h3c0,-1.66 -1.34,-3 -3,-3zM1,14v2c2.76,0 5,2.24 5,5h2c0,-3.87 -3.13,-7 -7,-7zM1,10v2c4.97,0 9,4.03 9,9h2c0,-6.08 -4.93,-11 -11,-11z"

@Composable
private fun CastButton(active: Boolean, description: String, onClick: () -> Unit) {
    val path = remember { androidx.compose.ui.graphics.vector.PathParser().parsePathString(CAST_PATH).toPath() }
    FocusBox(
        onClick, Modifier.size(44.dp).androidxSemantics(description), shape = CircleShape,
        container = if (active) Pms.Accent else Color(0x99000000), focusedContainer = if (active) Pms.AccentHi else Color(0xCC262C3A),
    ) {
        androidx.compose.foundation.Canvas(Modifier.size(24.dp)) {
            val k = size.width / 24f
            drawScale(k, k, pivot = Offset.Zero) { drawPath(path, if (active) Pms.OnAccent else Color.White) }
        }
    }
}

@Composable
private fun ModeBadge(mode: String, onClick: () -> Unit) {
    FocusBox(onClick, Modifier.height(34.dp), shape = RoundedCornerShape(17.dp), container = Color(0x66000000), focusScale = 1.06f) {
        Text(modeLabel(mode), Modifier.padding(horizontal = 14.dp), color = if (mode == "direct") Pms.Ok else Pms.AccentHi, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun RoundButton(label: String, description: String, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit, accent: Boolean = false, focusRequester: FocusRequester? = null) {
    FocusBox(
        onClick, Modifier.size(size).androidxSemantics(description), shape = CircleShape,
        container = if (accent) Pms.Accent else Color(0x99000000), focusedContainer = if (accent) Pms.AccentHi else Color(0xCC262C3A), focusRequester = focusRequester,
    ) { Text(label, color = if (accent) Pms.OnAccent else Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, maxLines = 1) }
}

private fun Modifier.androidxSemantics(description: String): Modifier = this.semantics { contentDescription = description }

@Composable
private fun SeekBar(position: Long, duration: Long, buffered: Long, onSeek: (Long) -> Unit, onActivity: () -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    var focused by remember { mutableStateOf(false) }
    var widthPx by remember { mutableLongStateOf(1) }
    val frac = drag ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val bufFrac = if (duration > 0) (buffered.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Box(
        Modifier.fillMaxWidth().height(36.dp)
            .onSizeChanged { widthPx = it.width.toLong().coerceAtLeast(1) }
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.key.nativeKeyCode) {
                    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> { onSeek((position - 10_000).coerceAtLeast(0)); onActivity(); true }
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> { onSeek(position + 30_000); onActivity(); true }
                    else -> false
                }
            }
            .pointerInput(duration) {
                detectTapGestures(onTap = { off -> if (duration > 0) { onSeek((off.x / widthPx * duration).toLong()); onActivity() } })
            }
            .pointerInput(duration) {
                detectHorizontalDragGestures(
                    onDragStart = { drag = (it.x / widthPx).coerceIn(0f, 1f) },
                    onDragEnd = { drag?.let { f -> onSeek((f * duration).toLong()) }; drag = null; onActivity() },
                    onDragCancel = { drag = null },
                    onHorizontalDrag = { change, _ -> drag = (change.position.x / widthPx).coerceIn(0f, 1f); onActivity() },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val h = if (focused) 8.dp else 4.dp
        Box(Modifier.fillMaxWidth().height(h).clip(RoundedCornerShape(4.dp)).background(Color(0x55FFFFFF)))
        Box(Modifier.fillMaxWidth(bufFrac).height(h).clip(RoundedCornerShape(4.dp)).background(Color(0x77FFFFFF)))
        Box(Modifier.fillMaxWidth(frac).height(h).clip(RoundedCornerShape(4.dp)).background(Pms.Accent))
        if (focused || drag != null) {
            Box(Modifier.fillMaxWidth(frac.coerceAtLeast(0.001f)).height(h)) { Box(Modifier.align(Alignment.CenterEnd).size(18.dp).clip(CircleShape).background(Pms.AccentHi)) }
        }
    }
}

@Composable
private fun TrackDialog(title: String, entries: List<Pair<String, Boolean>>, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Pms.Surface,
        title = { Text(title, color = Pms.TextHi) },
        text = {
            LazyColumn(Modifier.widthIn(min = 280.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(entries.size) { i ->
                    val (label, selected) = entries[i]
                    FocusBox(
                        { onPick(i) }, Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(10.dp),
                        container = if (selected) Pms.SurfaceTop else Pms.SurfaceHigh, focusRequester = if (selected || (i == 0 && entries.none { it.second })) first else null,
                    ) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.weight(1f), color = Pms.TextHi, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (selected) Text("✓", color = Pms.Accent)
                        }
                    }
                }
            }
        },
        confirmButton = { PmsButton(stringResource(R.string.close), onDismiss, primary = false) },
    )
}

@Composable
private fun ErrorPanel(e: PlayerError, onRetry: () -> Unit, onBack: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box(Modifier.fillMaxSize().background(Color(0xE60B0D12)), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 560.dp).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(stringResource(if (e.code == PlaybackController.START_TIMEOUT) R.string.perr_title_timeout else R.string.perr_title), style = MaterialTheme.typography.titleLarge, color = Pms.TextHi)
            Text(playerErrorText(e), style = MaterialTheme.typography.bodyLarge, color = Pms.TextMid, textAlign = TextAlign.Center)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (e.retryable) PmsButton(stringResource(R.string.retry), onRetry, focusRequester = focus)
                PmsButton(stringResource(R.string.back), onBack, primary = !e.retryable, focusRequester = if (e.retryable) null else focus)
            }
        }
    }
}

@Composable
private fun NextEpisodeCard(name: String, autoplay: Boolean, onPlay: () -> Unit, onStay: () -> Unit) {
    var left by remember { mutableStateOf(10) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(autoplay) {
        if (autoplay) { while (left > 0) { delay(1000); left-- }; onPlay() }
    }
    Box(Modifier.fillMaxSize().background(Color(0xCC0B0D12)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(24.dp)) {
            Text(stringResource(R.string.player_next_title), color = Pms.TextMid, style = MaterialTheme.typography.labelLarge)
            Text(name, color = Pms.TextHi, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            if (autoplay) Text(stringResource(R.string.player_next_in, left), color = Pms.AccentHi, style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PmsButton(stringResource(R.string.player_play_now), onPlay, focusRequester = focus)
                PmsButton(stringResource(R.string.player_stay), onStay, primary = false)
            }
        }
    }
}

@Suppress("unused") private val keepBorder = Modifier.border(0.dp, Color.Transparent)
@Suppress("unused") private val keepFill = Modifier.fillMaxHeight()
