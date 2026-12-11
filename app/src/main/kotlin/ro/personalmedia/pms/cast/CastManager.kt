package ro.personalmedia.pms.cast

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * One list for every way to send the picture to a television: Google Cast receivers and DLNA renderers.
 * Discovery runs only while the list is on screen. Everything here is called from the main thread.
 */
class CastManager(context: Context, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val google = GoogleCastBackend(app)
    private val dlna = DlnaDiscovery(app)

    private val _targets = MutableStateFlow<List<CastTarget>>(emptyList())
    val targets: StateFlow<List<CastTarget>> = _targets
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning

    private var scanJob: Job? = null
    private var googleJob: Job? = null
    private val dlnaFound = linkedMapOf<String, Pair<DlnaDevice, Int>>()
    private var round = 0

    fun startDiscovery() {
        if (scanJob?.isActive == true) return
        google.startDiscovery()
        googleJob = scope.launch { google.targets.collect { publish() } }
        scanJob = scope.launch {
            while (isActive) {
                _scanning.value = true
                round++
                val seen = runCatching { dlna.scan() }.getOrDefault(emptyList())
                seen.forEach { dlnaFound[it.udn] = it to round }
                // A renderer missing from two rounds in a row has gone away.
                dlnaFound.entries.removeAll { it.value.second < round - 1 }
                publish()
                _scanning.value = false
                delay(5_000)
            }
        }
    }

    fun stopDiscovery() {
        scanJob?.cancel(); googleJob?.cancel()
        scanJob = null; googleJob = null
        google.stopDiscovery()
        _scanning.value = false
    }

    private fun publish() {
        val g = google.targets.value
        val gNames = g.map { it.name.lowercase() }.toSet()
        // A television that offers both is listed once, as Cast: it follows the server's progress and subtitles better.
        val d = dlnaFound.values.map { it.first }.filter { it.name.lowercase() !in gNames }
            .map { CastTarget(it.udn, it.name, CastKind.Dlna) }
        _targets.value = (g + d).sortedBy { it.name.lowercase() }
    }

    /** Connects to [target]; the returned session plays what [RemoteSession.load] is given. */
    suspend fun connect(target: CastTarget): RemoteSession = when (target.kind) {
        CastKind.Google -> google.connect(target)
        CastKind.Dlna -> {
            val device = dlnaFound[target.id]?.first ?: throw CastException("The device is no longer there")
            DlnaSession(device, scope)
        }
    }

    fun release() = stopDiscovery()
}
