package ro.personalmedia.pms

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.security.cert.X509Certificate
import java.util.Locale
import kotlinx.coroutines.Job
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ro.personalmedia.pms.data.Api
import ro.personalmedia.pms.data.ApiException
import ro.personalmedia.pms.data.Capabilities
import ro.personalmedia.pms.data.Card
import ro.personalmedia.pms.data.Codes
import ro.personalmedia.pms.data.DeviceSignIn
import ro.personalmedia.pms.data.Home
import ro.personalmedia.pms.data.Profile
import ro.personalmedia.pms.data.Store
import ro.personalmedia.pms.data.Tls
import ro.personalmedia.pms.player.DeviceCapabilities

sealed interface Loadable<out T> {
    data object Loading : Loadable<Nothing>
    data class Ready<T>(val value: T) : Loadable<T>
    data class Failed(val error: ApiException) : Loadable<Nothing>
}

sealed interface Stage {
    data object Booting : Stage
    data object Server : Stage
    data class Auth(val revoked: Boolean = false) : Stage
    data object Profiles : Stage
    data object Main : Stage
    data class Offline(val error: ApiException) : Stage
}

data class CertPrompt(val subject: String, val issuer: String, val fingerprint: String, val validUntil: String, val anchor: X509Certificate)

data class ServerForm(val busy: Boolean = false, val error: ApiException? = null, val cert: CertPrompt? = null, val note: String? = null)

data class SignInForm(val busy: Boolean = false, val error: ApiException? = null)

data class PairUi(
    val userCode: String? = null,
    val verificationUrl: String? = null,
    val qrText: String? = null,
    val expiresAtMs: Long = 0,
    val error: ApiException? = null,
    val denied: Boolean = false,
    val starting: Boolean = true,
)

data class PinPrompt(val profile: Profile, val error: ApiException? = null, val busy: Boolean = false)

data class GridState(
    val items: List<Card> = emptyList(),
    val total: Int = 0,
    val page: Int = 0,
    val loading: Boolean = false,
    val error: ApiException? = null,
    val query: String = "",
    val sort: String = "name",
    val state: String? = null,
)

sealed interface Route {
    data class Details(val id: Long, val kind: String) : Route
    data class Player(val fileId: Long, val titleId: Long, val name: String, val startMs: Long, val isEpisode: Boolean, val audioIndex: Int? = null) : Route
    data object Settings : Route
}

enum class Tab { Home, Movies, Shows, Search }

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    private val perPage = 60

    val isTv: Boolean = run {
        val pm = app.packageManager
        val ui = app.getSystemService(android.content.Context.UI_MODE_SERVICE) as android.app.UiModeManager
        when (store.uiMode) {
            "tv" -> true
            "phone" -> false
            else -> ui.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION ||
                pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
        }
    }

    val isAutomotive: Boolean = app.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_AUTOMOTIVE)

    private val _stage = MutableStateFlow<Stage>(Stage.Booting)
    val stage: StateFlow<Stage> = _stage.asStateFlow()

    private val _server = MutableStateFlow(ServerForm())
    val serverForm: StateFlow<ServerForm> = _server.asStateFlow()

    private val _signIn = MutableStateFlow(SignInForm())
    val signInForm: StateFlow<SignInForm> = _signIn.asStateFlow()

    private val _pair = MutableStateFlow(PairUi())
    val pair: StateFlow<PairUi> = _pair.asStateFlow()

    private val _profiles = MutableStateFlow<Loadable<List<Profile>>>(Loadable.Loading)
    val profiles: StateFlow<Loadable<List<Profile>>> = _profiles.asStateFlow()

    private val _pin = MutableStateFlow<PinPrompt?>(null)
    val pin: StateFlow<PinPrompt?> = _pin.asStateFlow()

    private val _profile = MutableStateFlow<Profile?>(null)
    val profile: StateFlow<Profile?> = _profile.asStateFlow()

    private val _home = MutableStateFlow<Loadable<Home>>(Loadable.Loading)
    val home: StateFlow<Loadable<Home>> = _home.asStateFlow()

    private val _grids = MutableStateFlow<Map<String, GridState>>(emptyMap())
    val grids: StateFlow<Map<String, GridState>> = _grids.asStateFlow()

    private val _tab = MutableStateFlow(Tab.Home)
    val tab: StateFlow<Tab> = _tab.asStateFlow()

    private val _stack = MutableStateFlow<List<Route>>(emptyList())
    val stack: StateFlow<List<Route>> = _stack.asStateFlow()

    private val _serverUrl = MutableStateFlow(store.serverUrl)
    val serverUrl: StateFlow<String?> = _serverUrl.asStateFlow()

    var api: Api? = null
        private set

    /** Last focused item per TV screen, so closing a page returns to where the person was. */
    val lastFocus = mutableMapOf<String, Long>()

    private var pairJob: Job? = null
    private var capsCache: Capabilities? = null

    val deviceName: String get() = "Personal Media (${Build.MODEL})".take(60)
    val platform: String get() = if (isTv) "google_tv" else "android"
    val accountName: String? get() = store.accountName
    val deviceScope: String get() = store.deviceScope
    val trustedAnchorCount: Int get() = store.trustedAnchors.size
    val uiModeSetting: String get() = store.uiMode

    init { boot() }

    fun capabilities(): Capabilities = capsCache ?: DeviceCapabilities.build(getApplication(), isTv).also { capsCache = it }

    // ---- Boot and server ----

    private fun buildApi(url: String): Api {
        val base = Api.normalize(url)!!
        val anchors = store.trustedAnchors.mapNotNull { runCatching { Tls.decode(it) }.getOrNull() }
        return Api(base, { store.token }, anchors, { Locale.getDefault().language.ifEmpty { "en" } }).also { Http.client = it.client }
    }

    private fun boot() {
        val url = store.serverUrl
        if (url == null || Api.normalize(url) == null) { _stage.value = Stage.Server; return }
        api = buildApi(url)
        if (store.token == null) { _stage.value = Stage.Auth(); startAuth(); return }
        viewModelScope.launch { resume() }
    }

    private suspend fun resume() {
        val a = api ?: return
        _stage.value = Stage.Booting
        try {
            val me = a.me()
            me.account?.let { store.accountName = it.username }
            me.device?.let { store.deviceScope = it.scope }
            val p = me.profile
            if (p != null && p.id == store.activeProfileId) { _profile.value = p; enterMain() } else openProfiles()
        } catch (e: ApiException) {
            if (e.isAuth) revoked() else _stage.value = Stage.Offline(e)
        }
    }

    fun retryBoot() = viewModelScope.launch { resume() }

    /** Checks the typed address with `GET /api/v1/server`; with no scheme HTTPS first, then HTTP on a private address. */
    fun connect(input: String) {
        val trimmed = input.trim()
        if (_server.value.busy) return
        _server.value = ServerForm(busy = true)
        viewModelScope.launch {
            val hasScheme = trimmed.contains("://")
            val candidates = if (hasScheme) listOfNotNull(Api.normalize(trimmed)) else listOfNotNull(Api.normalize(trimmed, "https"), Api.normalize(trimmed, "http"))
            if (candidates.isEmpty()) { _server.value = ServerForm(error = ApiException(0, Codes.BAD_ADDRESS, "")); return@launch }
            var last: ApiException? = null
            for (base in candidates) {
                if (base.scheme == "http" && !Tls.isPrivateHost(base.host)) { last = ApiException(0, Codes.CLEARTEXT_PUBLIC, ""); continue }
                val probe = Api(base, { null }, store.trustedAnchors.mapNotNull { runCatching { Tls.decode(it) }.getOrNull() })
                try {
                    val info = probe.serverInfo()
                    if (info.product != "pms") { last = ApiException(200, Codes.NOT_PMS, ""); continue }
                    store.serverUrl = base.toString()
                    _serverUrl.value = base.toString()
                    api = buildApi(base.toString())
                    _server.value = ServerForm()
                    if (store.token == null) { _stage.value = Stage.Auth(); startAuth() } else resume()
                    return@launch
                } catch (e: ApiException) {
                    last = e
                    if (e.code == Codes.CERT) {
                        val chain = Tls.peekChain(base.host, if (base.port > 0) base.port else 443)
                        val top = chain?.lastOrNull()
                        if (top != null) {
                            _server.value = ServerForm(
                                error = e,
                                cert = CertPrompt(top.subjectX500Principal.name, top.issuerX500Principal.name, Tls.fingerprint(top), top.notAfter.toString(), top),
                                note = base.toString(),
                            )
                            return@launch
                        }
                    }
                    // A 404 or odd answer on one scheme: try the next candidate.
                    if (e.status == 404 || e.code == Codes.BAD_RESPONSE) last = ApiException(e.status, Codes.NOT_PMS, "")
                }
            }
            _server.value = ServerForm(error = last)
        }
    }

    /** The person looked at the fingerprint and accepted this authority for this app only. */
    fun trustCertificate() {
        val prompt = _server.value.cert ?: return
        val url = _server.value.note ?: return
        store.trustedAnchors = store.trustedAnchors + Tls.encode(prompt.anchor)
        _server.value = ServerForm()
        connect(url)
    }

    fun dismissCertificate() { _server.value = ServerForm() }

    fun clearTrustedCertificates() { store.trustedAnchors = emptySet(); store.serverUrl?.let { api = buildApi(it) } }

    fun changeServer() {
        pairJob?.cancel()
        runCatching { viewModelScope.launch { api?.let { runCatching { it.logout() } } } }
        store.forgetServer()
        clearUserData()
        api = null
        _serverUrl.value = null
        _server.value = ServerForm()
        _stage.value = Stage.Server
    }

    fun setUiMode(mode: String) { store.uiMode = mode }

    // ---- Authentication ----

    private fun startAuth() { if (isTv) startPairing() }

    fun signIn(username: String, password: String) {
        val a = api ?: return
        if (_signIn.value.busy) return
        _signIn.value = SignInForm(busy = true)
        viewModelScope.launch {
            try {
                accept(a.signIn(username.trim(), password, deviceName, platform))
                _signIn.value = SignInForm()
            } catch (e: ApiException) {
                _signIn.value = SignInForm(error = e)
            }
        }
    }

    private suspend fun accept(r: DeviceSignIn) {
        store.token = r.token
        store.deviceScope = r.device.scope
        store.accountName = r.account.username
        store.activeProfileId = -1
        openProfiles()
    }

    fun startPairing() {
        val a = api ?: return
        pairJob?.cancel()
        _pair.value = PairUi()
        pairJob = viewModelScope.launch {
            while (isActive) {
                try {
                    val p = a.pairStart(deviceName, "google_tv")
                    val qr = qrAddress(p.verificationUrl, p.userCode, a)
                    val expires = System.currentTimeMillis() + p.expiresIn * 1000L
                    _pair.value = PairUi(userCode = p.userCode, verificationUrl = displayAddress(p.verificationUrl, a), qrText = qr, expiresAtMs = expires, starting = false)
                    val interval = p.interval.coerceAtLeast(5) * 1000L
                    while (isActive && System.currentTimeMillis() < expires) {
                        delay(interval)
                        try {
                            val done = a.pairPoll(p.deviceCode)
                            if (done != null) { accept(done); return@launch }
                        } catch (e: ApiException) {
                            when {
                                e.code == "access_denied" -> { _pair.value = PairUi(denied = true, starting = false); return@launch }
                                e.status == 410 || e.code == "expired" -> break
                                e.status == 429 -> delay(((e.retryAfterSec ?: 10) * 1000L))
                                else -> { _pair.update { it.copy(error = e) }; delay(interval) }
                            }
                        }
                    }
                    _pair.update { it.copy(error = null) }
                } catch (e: ApiException) {
                    _pair.value = PairUi(error = e, starting = false)
                    delay(if (e.status == 429) (e.retryAfterSec ?: 30) * 1000L else 10_000L)
                }
            }
        }
    }

    /** A server behind `localhost` hands out an address a phone cannot open; use the one this device reached it by. */
    private fun fixHost(url: String, a: Api): okhttp3.HttpUrl? {
        val u = url.toHttpUrlOrNull() ?: return null
        val local = u.host in setOf("localhost", "127.0.0.1", "::1", "10.0.2.2", "0.0.0.0")
        return if (local && u.host != a.base.host) u.newBuilder().scheme(a.base.scheme).host(a.base.host).port(a.base.port).build() else u
    }

    private fun displayAddress(url: String, a: Api): String = fixHost(url, a)?.toString() ?: url

    private fun qrAddress(url: String, code: String, a: Api): String =
        (fixHost(url, a)?.newBuilder()?.addQueryParameter("code", code)?.build()?.toString()) ?: "$url?code=$code"

    fun revoked() {
        store.signOutLocal()
        clearUserData()
        _stage.value = Stage.Auth(revoked = true)
        startAuth()
    }

    fun signOut() {
        pairJob?.cancel()
        viewModelScope.launch {
            runCatching { api?.logout() }
            store.signOutLocal()
            clearUserData()
            _stage.value = Stage.Auth()
            startAuth()
        }
    }

    // ---- Profiles ----

    fun openProfiles() {
        clearUserData()
        _stage.value = Stage.Profiles
        loadProfiles()
    }

    fun loadProfiles() {
        val a = api ?: return
        _profiles.value = Loadable.Loading
        viewModelScope.launch {
            _profiles.value = try { Loadable.Ready(a.profiles()) } catch (e: ApiException) {
                if (e.isAuth) { revoked(); return@launch }
                Loadable.Failed(e)
            }
        }
    }

    fun chooseProfile(p: Profile) {
        if (p.hasPin) { _pin.value = PinPrompt(p) } else selectProfile(p, null)
    }

    fun cancelPin() { _pin.value = null }

    fun submitPin(pin: String) { _pin.value?.let { selectProfile(it.profile, pin) } }

    private fun selectProfile(p: Profile, pin: String?) {
        val a = api ?: return
        _pin.update { it?.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                val chosen = a.selectProfile(p.id, pin)
                store.activeProfileId = chosen.id
                _profile.value = chosen
                _pin.value = null
                enterMain()
            } catch (e: ApiException) {
                if (e.isAuth) { revoked(); return@launch }
                if (p.hasPin) _pin.update { it?.copy(busy = false, error = e) } else _profiles.value = Loadable.Failed(e)
            }
        }
    }

    // ---- Catalog ----

    private fun clearUserData() {
        _home.value = Loadable.Loading
        _grids.value = emptyMap()
        _stack.value = emptyList()
        _tab.value = Tab.Home
        _profile.value = null
        _pin.value = null
        lastFocus.clear()
    }

    private fun enterMain() {
        _stage.value = Stage.Main
        refreshHome(initial = true)
    }

    /** Runs a call and sends authorization problems to the right screen. */
    suspend fun <T> call(block: suspend (Api) -> T): Result<T> {
        val a = api ?: return Result.failure(ApiException(0, Codes.NETWORK, ""))
        return try { Result.success(block(a)) } catch (e: ApiException) {
            when {
                e.isAuth -> revoked()
                e.code == "profile_required" || e.code == "pin_required" -> openProfiles()
            }
            Result.failure(e)
        }
    }

    fun refreshHome(initial: Boolean = false) {
        if (initial || _home.value !is Loadable.Ready) _home.value = Loadable.Loading
        viewModelScope.launch {
            call { it.home() }
                .onSuccess { _home.value = Loadable.Ready(it) }
                .onFailure { if (_home.value !is Loadable.Ready) _home.value = Loadable.Failed(it as ApiException) }
        }
    }

    fun grid(kind: String): GridState = _grids.value[kind] ?: GridState()

    fun loadGrid(kind: String, reset: Boolean = false, query: String? = null, sort: String? = null, state: String? = null) {
        val cur = if (reset) GridState(query = query ?: grid(kind).query, sort = sort ?: grid(kind).sort, state = if (state == null) grid(kind).state else state.ifEmpty { null }) else grid(kind)
        if (cur.loading || (!reset && cur.page > 0 && cur.items.size >= cur.total)) return
        _grids.update { it + (kind to cur.copy(loading = true, error = null)) }
        viewModelScope.launch {
            val next = cur.page + 1
            call { it.titles(kind, next, perPage, cur.query.ifBlank { null }, cur.state, cur.sort, reverse = cur.sort in setOf("added", "rating", "played", "year")) }
                .onSuccess { page ->
                    _grids.update { it + (kind to cur.copy(items = (if (reset) emptyList() else cur.items) + page.data, total = page.meta.total, page = next, loading = false)) }
                }
                .onFailure { e -> _grids.update { it + (kind to cur.copy(loading = false, error = e as? ApiException)) } }
        }
    }

    // ---- Navigation ----

    fun selectTab(t: Tab) { _tab.value = t; _stack.value = emptyList() }

    fun push(r: Route) { _stack.update { it + r } }

    /** Returns false when nothing is left to close, so the system may leave the app. */
    fun back(): Boolean {
        if (_stack.value.isNotEmpty()) {
            val closed = _stack.value.last()
            _stack.update { it.dropLast(1) }
            if (closed is Route.Player) refreshHome()
            return true
        }
        if (_tab.value != Tab.Home && _stage.value == Stage.Main) { _tab.value = Tab.Home; return true }
        return false
    }

    fun openPlayer(r: Route.Player) = push(r)

    /** Absolute address of a signed picture, only ever on the server this app is connected to. */
    fun img(path: String?): String? = api?.resolve(path)

    fun stateOfProfile(): Profile? = _profile.value
}
