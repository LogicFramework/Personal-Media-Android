package ro.personalmedia.pms

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.security.cert.X509Certificate
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import ro.personalmedia.pms.data.Api
import ro.personalmedia.pms.data.ApiException
import ro.personalmedia.pms.data.AuthGateway
import ro.personalmedia.pms.data.BlockingRenewer
import ro.personalmedia.pms.data.Capabilities
import ro.personalmedia.pms.data.Card
import ro.personalmedia.pms.data.unwatchedTargetId
import ro.personalmedia.pms.data.Slide
import ro.personalmedia.pms.data.slidePicks
import ro.personalmedia.pms.data.Codes
import ro.personalmedia.pms.data.ContractV2
import ro.personalmedia.pms.data.Home
import ro.personalmedia.pms.data.HttpAuthGateway
import ro.personalmedia.pms.data.Identity
import ro.personalmedia.pms.data.InvitationLink
import ro.personalmedia.pms.data.LegacyMigration
import ro.personalmedia.pms.data.Permissions
import ro.personalmedia.pms.data.Renewal
import ro.personalmedia.pms.data.Secrets
import ro.personalmedia.pms.data.ServerEntry
import ro.personalmedia.pms.data.ServerInfo
import ro.personalmedia.pms.data.SessionGrant
import ro.personalmedia.pms.data.SessionHealth
import ro.personalmedia.pms.data.SessionRow
import ro.personalmedia.pms.data.SignInEvent
import ro.personalmedia.pms.data.SignInFlow
import ro.personalmedia.pms.data.Store
import ro.personalmedia.pms.data.Tls
import ro.personalmedia.pms.data.TokenManager
import ro.personalmedia.pms.player.DeviceCapabilities

sealed interface Loadable<out T> {
    data object Loading : Loadable<Nothing>
    data class Ready<T>(val value: T) : Loadable<T>
    data class Failed(val error: ApiException) : Loadable<Nothing>
}

/** Why the selected server cannot be shown right now. Nothing here erases another server's session. */
sealed interface Recovery {
    data class Unreachable(val error: ApiException) : Recovery
    /** The server confirmed the credential is no longer valid (logout, revocation, suspension, expired access). */
    data class SignedOut(val code: String) : Recovery
    /** The address answers with a different instance id than the one this entry was created for. */
    data class IdentityChanged(val foundInstanceId: String) : Recovery
    /** The server does not offer contract revision 2 ("this server is too old"): members cannot sign in, and no password fallback exists. */
    data object Unsupported : Recovery
}

sealed interface Stage {
    data object Booting : Stage
    data object Connect : Stage
    data object Auth : Stage
    data object Main : Stage
    data class Problem(val entry: ServerEntry, val recovery: Recovery) : Stage
}

data class CertPrompt(val subject: String, val issuer: String, val fingerprint: String, val validUntil: String, val anchor: X509Certificate)

/** A server the person typed, checked and not yet added. The person confirms name, address and identity before anything is stored. */
data class FoundServer(
    val base: HttpUrl,
    val name: String,
    val instanceId: String,
    /** What the server said about itself when it was checked: login methods, captcha, capabilities. */
    val info: ServerInfo?,
    val anchors: Set<String>,
    val kind: Kind,
    val existing: ServerEntry? = null,
    val invitationToken: String? = null,
) {
    enum class Kind { New, AlreadyAdded, NewAddress, IdentityChanged }
}

data class ServerForm(
    val busy: Boolean = false,
    val error: ApiException? = null,
    val cert: CertPrompt? = null,
    val note: String? = null,
    val found: FoundServer? = null,
    /** The address answered as a Personal Media server that does not publish contract revision 2. */
    val unsupported: String? = null,
)

data class PairUi(
    val userCode: String? = null,
    val verificationUrl: String? = null,
    val qrText: String? = null,
    val expiresAtMs: Long = 0,
    val error: ApiException? = null,
    val denied: Boolean = false,
    val expired: Boolean = false,
    val starting: Boolean = true,
)

data class DevicesUi(val rows: Loadable<List<SessionRow>> = Loadable.Loading, val busy: Boolean = false, val error: ApiException? = null)

/** A removal or sign-out of a server that is still waiting to reach that server. */
data class PendingNote(val label: String)

data class GridState(
    val items: List<Card> = emptyList(),
    val total: Int = 0,
    val page: Int = 0,
    val loading: Boolean = false,
    /** A pull-to-refresh is running: the old items stay on screen until the new first page arrives. */
    val refreshing: Boolean = false,
    val error: ApiException? = null,
    val query: String = "",
    val sort: String = "name",
    val state: String? = null,
)

sealed interface Route {
    data class Details(val id: Long, val kind: String) : Route
    data class Player(val fileId: Long, val titleId: Long, val name: String, val startMs: Long, val isEpisode: Boolean, val audioIndex: Int? = null) : Route
    data object Settings : Route
    data object Servers : Route
    data object Devices : Route
    data object Account : Route
}

enum class Tab { Home, Movies, Shows, Search }

/** A late answer from a server the person has already left; never shown. */
class StaleResult : Exception()

/** Everything that belongs to one open server: its credential, its client, and a scope that ends when the person leaves it. */
class ActiveSession(
    val entry: ServerEntry,
    val generation: Int,
    val api: Api,
    val tokens: TokenManager,
    val gateway: AuthGateway,
    val scope: CoroutineScope,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    private val registry = store.registry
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

    private val _form = MutableStateFlow(ServerForm())
    val serverForm: StateFlow<ServerForm> = _form.asStateFlow()

    private val _servers = MutableStateFlow(registry.entries())
    val servers: StateFlow<List<ServerEntry>> = _servers.asStateFlow()

    private val _activeId = MutableStateFlow(registry.activeId)
    val activeId: StateFlow<String?> = _activeId.asStateFlow()

    private val _pendingRevocations = MutableStateFlow(registry.pending().map { PendingNote(it.label) })
    val pendingRevocations: StateFlow<List<PendingNote>> = _pendingRevocations.asStateFlow()

    private val _flow = MutableStateFlow<SignInFlow?>(null)
    val signInFlow: StateFlow<SignInFlow?> = _flow.asStateFlow()

    private val _authServer = MutableStateFlow<FoundServer?>(null)
    /** The server being signed in to (not necessarily the open one: adding a server leaves the open one untouched). */
    val authServer: StateFlow<FoundServer?> = _authServer.asStateFlow()

    /** Opened in the system browser by the UI: the server-hosted reCAPTCHA page. Never carries a token. */
    private val _browser = MutableSharedFlow<String>(extraBufferCapacity = 2)
    val openBrowser: SharedFlow<String> = _browser

    private val _pair = MutableStateFlow(PairUi())
    val pair: StateFlow<PairUi> = _pair.asStateFlow()

    private val _identity = MutableStateFlow<Identity?>(null)
    val identity: StateFlow<Identity?> = _identity.asStateFlow()

    private val _permissions = MutableStateFlow<Permissions?>(null)
    val permissions: StateFlow<Permissions?> = _permissions.asStateFlow()

    /** What the open server said about itself the last time it was reached. Decides what the screens offer. */
    private val _serverInfo = MutableStateFlow<ServerInfo?>(null)
    val serverInfo: StateFlow<ServerInfo?> = _serverInfo.asStateFlow()

    private val _home = MutableStateFlow<Loadable<Home>>(Loadable.Loading)
    val home: StateFlow<Loadable<Home>> = _home.asStateFlow()

    /** The large titles at the top of Home (up to five), the server's `featured` first. */
    private val _slides = MutableStateFlow<List<Slide>>(emptyList())
    val slides: StateFlow<List<Slide>> = _slides.asStateFlow()

    /** Home row "Movies you have not watched": not started, newest first, as on the web home page. */
    private val _unwatchedMovies = MutableStateFlow<List<Card>>(emptyList())
    val unwatchedMovies: StateFlow<List<Card>> = _unwatchedMovies.asStateFlow()
    private var homeExtras: Job? = null
    /** A Home row holds at most this many, as on the server. */
    private val HOME_ROW = 20

    private val _homeRefreshing = MutableStateFlow(false)
    val homeRefreshing: StateFlow<Boolean> = _homeRefreshing.asStateFlow()

    /** The last pull-to-refresh that failed, shown once as a short message; what was on screen stays. */
    private val _refreshNote = MutableStateFlow<ApiException?>(null)
    val refreshNote: StateFlow<ApiException?> = _refreshNote.asStateFlow()
    fun clearRefreshNote() { _refreshNote.value = null }

    /** A Continue watching card the person long-pressed, waiting for a yes. */
    private val _unwatchedAsk = MutableStateFlow<Card?>(null)
    val unwatchedAsk: StateFlow<Card?> = _unwatchedAsk.asStateFlow()
    fun askUnwatched(card: Card) { if (card.unwatchedTargetId() != null) _unwatchedAsk.value = card }
    fun cancelUnwatched() { _unwatchedAsk.value = null }

    /** Shown once as a short message: the title was marked unwatched (what was watched stays in the history). */
    private val _unwatchedDone = MutableStateFlow(false)
    val unwatchedDone: StateFlow<Boolean> = _unwatchedDone.asStateFlow()
    fun clearUnwatchedDone() { _unwatchedDone.value = false }

    /**
     * "Mark as unwatched" on a Continue watching card: `DELETE /titles/{id}/watched` (the movie, or the whole show for an episode),
     * never the hide-only `/continue`. On `204` the row is loaded again and the lists, which may show a state, are dropped so they
     * load fresh; on failure a short message is shown and nothing changes.
     */
    fun markUnwatched(card: Card) {
        _unwatchedAsk.value = null
        val id = card.unwatchedTargetId() ?: return
        val s = session ?: return
        s.scope.launch {
            call { it.setWatched(id, false) }
                .onSuccess { _unwatchedDone.value = true; _grids.value = emptyMap(); refreshHome() }
                .onFailure { if (it !is StaleResult) _refreshNote.value = it as? ApiException ?: ApiException(0, Codes.NETWORK, "") }
        }
    }

    private val _grids = MutableStateFlow<Map<String, GridState>>(emptyMap())
    val grids: StateFlow<Map<String, GridState>> = _grids.asStateFlow()

    private val _tab = MutableStateFlow(Tab.Home)
    val tab: StateFlow<Tab> = _tab.asStateFlow()

    private val _stack = MutableStateFlow<List<Route>>(emptyList())
    val stack: StateFlow<List<Route>> = _stack.asStateFlow()

    private val _devices = MutableStateFlow(DevicesUi())
    val devices: StateFlow<DevicesUi> = _devices.asStateFlow()

    /** Set while the person is asked to confirm leaving a playing title for another server. */
    private val _switchPrompt = MutableStateFlow<String?>(null)
    val switchPrompt: StateFlow<String?> = _switchPrompt.asStateFlow()

    private var session: ActiveSession? = null
    private var generation = 0
    private var returnStage: Stage? = null

    /** The client of the open server, for the screens that stream from it. Null while no server is open. */
    val api: Api? get() = session?.api
    val activeEntry: ServerEntry? get() = session?.entry

    /** Last focused item per TV screen, so closing a page returns to where the person was. */
    val lastFocus = mutableMapOf<String, Long>()

    private var pairJob: Job? = null
    private var capsCache: Capabilities? = null

    val deviceName: String get() = "Personal Media (${Build.MODEL})".take(60)
    val platform: String get() = if (isTv) "google_tv" else "android"
    val deviceScope: String get() = session?.let { registry.secrets(it.entry.instanceId)?.scope } ?: "full"
    val uiModeSetting: String get() = store.uiMode
    val suggestedAddress: String? get() = store.suggestedAddress

    /** True when the person has somewhere to go back to, so Connect and sign-in show a Cancel. */
    val canCancelAdd: Boolean get() = returnStage != null

    init { boot() }

    fun capabilities(): Capabilities = capsCache ?: DeviceCapabilities.build(getApplication(), isTv).also { capsCache = it }

    // ---- Boot ----

    private fun refreshRegistryState() {
        _servers.value = registry.entries()
        _activeId.value = registry.activeId
        _pendingRevocations.value = registry.pending().map { PendingNote(it.label) }
    }

    private fun boot() {
        // State of the profile-era app: never carried over (it cannot be tied to a verified server and account).
        LegacyMigration.run(store.kv, registry)
        refreshRegistryState()
        retryPendingRevocations()
        val entry = registry.active ?: registry.entries().firstOrNull()
        if (entry == null) { _stage.value = Stage.Connect; return }
        open(entry)
    }

    // ---- Opening a server ----

    private fun anchorsOf(e: ServerEntry) = e.anchors.mapNotNull { runCatching { Tls.decode(it) }.getOrNull() }

    private fun language() = Locale.getDefault().language.ifEmpty { "en" }

    private fun buildSession(e: ServerEntry): ActiveSession {
        val base = Api.normalize(e.baseUrl)!!
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        // The renewing client carries no access token: it sends the refresh token in the body and nothing else.
        val anon = Api(base, { null }, anchorsOf(e), ::language)
        val tokens = TokenManager(
            load = { registry.secrets(e.instanceId) },
            save = { registry.saveSecrets(e.instanceId, it) },
            renew = { HttpAuthGateway(anon).refresh(it) },
        )
        val renewer = object : BlockingRenewer {
            override fun ensureFresh() { if (tokens.isStale()) runBlocking { tokens.renewIfNeeded(null) } }
            override fun renewAfter401(sent: String?): Boolean = runBlocking { tokens.renewIfNeeded(sent, force = true) } is Renewal.Renewed
        }
        val api = Api(base, { tokens.access() }, anchorsOf(e), ::language, renewer)
        return ActiveSession(e, ++generation, api, tokens, HttpAuthGateway(api), scope)
    }

    /** Makes [entry] the one open server: ends the previous session's work, then checks identity and credential. */
    private fun open(entry: ServerEntry) {
        session?.scope?.cancel()
        clearUserData()
        returnStage = null
        val s = buildSession(entry)
        session = s
        registry.activeId = entry.instanceId
        Http.client = s.api.client
        Http.scope = entry.instanceId
        refreshRegistryState()
        if (registry.secrets(entry.instanceId) == null) { beginAuth(entry); return }
        _stage.value = Stage.Booting
        s.scope.launch { resume(s) }
    }

    private suspend fun resume(s: ActiveSession) {
        try {
            val info = s.api.serverInfo()
            if (!info.supported) { problem(s, Recovery.Unsupported); return }
            // The instance id only detects change; it is never what makes this server trusted (the certificate of the chosen origin is).
            if (info.instanceId != s.entry.instanceId) { problem(s, Recovery.IdentityChanged(info.instanceId)); return }
            val me = s.api.me()
            // Best effort: a server that cannot say still shows its catalog, and a refusal here is raised by the next real call.
            val perms = if (info.can(ContractV2.Capability.EFFECTIVE_PERMISSIONS)) runCatching { s.api.permissions() }.getOrNull() else null
            if (!live(s)) return
            me.account?.let { a ->
                registry.upsert(
                    s.entry.copy(
                        accountId = a.id, accountEmail = a.email ?: s.entry.accountEmail, displayName = me.identity?.displayName ?: s.entry.displayName,
                        avatar = me.identity?.avatar ?: s.entry.avatar, role = a.role, serverName = info.serverName.ifBlank { s.entry.serverName },
                    ),
                )
                refreshRegistryState()
            }
            _identity.value = me.identity
            _permissions.value = perms
            _serverInfo.value = info
            enterMain()
        } catch (e: ApiException) {
            if (!live(s)) return
            // Only a refusal of the renewal credential by the server is a revocation; a 401 with no answer to the renewal is not.
            if (e.isAuth && s.tokens.health == SessionHealth.Revoked) problem(s, Recovery.SignedOut(s.tokens.revokedCode ?: e.code))
            else problem(s, Recovery.Unreachable(e))
        }
    }

    private fun live(s: ActiveSession) = session === s && s.scope.isActive

    private fun problem(s: ActiveSession, r: Recovery) { if (live(s)) _stage.value = Stage.Problem(s.entry, r) }

    fun retryBoot() { val s = session ?: return; _stage.value = Stage.Booting; s.scope.launch { resume(s) } }

    /** "Sign in again" after a confirmed revocation: the stored credential is already refused, so a fresh sign-in replaces it. */
    fun reauth() { val e = session?.entry ?: return; returnStage = _stage.value; beginAuth(e) }

    // ---- Adding a server ----

    private fun candidates(trimmed: String): List<HttpUrl> =
        if (trimmed.contains("://")) listOfNotNull(Api.normalize(trimmed)) else listOfNotNull(Api.normalize(trimmed, "https"), Api.normalize(trimmed, "http"))

    /** Authorities the person trusted during this attempt, per address. They reach the registry only when the server is added. */
    private val trustedForProbe = mutableMapOf<String, Set<String>>()
    private var pendingInvitation: String? = null

    /** Checks the typed address (or the address in a pasted invitation) with `GET /api/v1/server`. Nothing is stored yet. */
    fun connect(input: String, invitation: String? = null) {
        if (_form.value.busy) return
        val parsed = invitation?.takeIf { it.isNotBlank() }?.let { InvitationLink.parse(it) ?: run { _form.value = ServerForm(error = ApiException(0, ContractV2.Errors.INVITATION_UNREADABLE, "")); return } }
        val typed = input.trim().ifEmpty { parsed?.base?.toString().orEmpty() }
        _form.value = ServerForm(busy = true)
        viewModelScope.launch {
            val cands = candidates(typed)
            if (cands.isEmpty()) { _form.value = ServerForm(error = ApiException(0, Codes.BAD_ADDRESS, "")); return@launch }
            probe(cands, parsed?.token)
        }
    }

    private suspend fun probe(cands: List<HttpUrl>, invitation: String?) {
        var last: ApiException? = null
        for (base in cands) {
            if (base.scheme == "http" && !Tls.isPrivateHost(base.host)) { last = ApiException(0, Codes.CLEARTEXT_PUBLIC, ""); continue }
            val trusted = trustedForProbe[base.toString()].orEmpty()
            val probe = Api(base, { null }, trusted.mapNotNull { runCatching { Tls.decode(it) }.getOrNull() }, ::language)
            try {
                val info = probe.serverInfo()
                if (info.product != "pms") { last = ApiException(200, Codes.NOT_PMS, ""); continue }
                _form.value = classify(base, info, trusted, invitation)
                return
            } catch (e: ApiException) {
                last = e
                if (e.code == Codes.CERT) {
                    val chain = Tls.peekChain(base.host, if (base.port > 0) base.port else 443)
                    val top = chain?.lastOrNull()
                    if (top != null) {
                        pendingInvitation = invitation
                        _form.value = ServerForm(error = e, note = base.toString(), cert = CertPrompt(top.subjectX500Principal.name, top.issuerX500Principal.name, Tls.fingerprint(top), top.notAfter.toString(), top))
                        return
                    }
                }
                if (e.status == 404 || e.code == Codes.BAD_RESPONSE) last = ApiException(e.status, Codes.NOT_PMS, "")
            }
        }
        _form.value = ServerForm(error = last)
    }

    private fun classify(base: HttpUrl, info: ServerInfo, anchors: Set<String>, invitation: String?): ServerForm {
        // No contract_revision >= 2 (or no instance id): too old. Never a fallback to username and password for members.
        if (!info.supported) return ServerForm(unsupported = base.toString())
        val byId = registry.entry(info.instanceId)
        val byAddress = registry.entries().firstOrNull { Api.normalize(it.baseUrl) == base }
        val kind = when {
            byId != null && Api.normalize(byId.baseUrl) == base -> FoundServer.Kind.AlreadyAdded
            byId != null -> FoundServer.Kind.NewAddress
            byAddress != null -> FoundServer.Kind.IdentityChanged
            else -> FoundServer.Kind.New
        }
        return ServerForm(found = FoundServer(base, info.serverName.ifBlank { base.host }, info.instanceId, info, anchors, kind, byId ?: byAddress, invitation))
    }

    /** The person looked at the fingerprint and accepted this authority for this one server only. */
    fun trustCertificate() {
        val prompt = _form.value.cert ?: return
        val url = _form.value.note ?: return
        trustedForProbe[url] = trustedForProbe[url].orEmpty() + Tls.encode(prompt.anchor)
        val inv = pendingInvitation
        _form.value = ServerForm(busy = true)
        viewModelScope.launch { probe(listOfNotNull(url.toHttpUrlOrNull()), inv) }
    }

    fun dismissCertificate() { _form.value = ServerForm(); pendingInvitation = null }

    fun dismissFound() { _form.value = ServerForm() }

    /** The person confirmed the server's name, address and identity: start signing in to it. The open server is not touched. */
    fun confirmFound() {
        val f = _form.value.found ?: return
        _form.value = ServerForm()
        val existing = f.existing
        if (f.kind == FoundServer.Kind.AlreadyAdded) { if (existing != null) switchTo(existing.instanceId); return }
        // A changed identity at a known address is a different server: it gets its own entry and shares nothing with the old one.
        val old = existing?.takeIf { f.kind == FoundServer.Kind.NewAddress }
        val entry = (old ?: ServerEntry(instanceId = f.instanceId, baseUrl = f.base.toString(), serverName = f.name))
            .copy(baseUrl = f.base.toString(), serverName = f.name, anchors = old?.anchors.orEmpty() + f.anchors)
        beginAuth(entry, f)
    }

    // ---- Signing in ----

    private fun foundOf(e: ServerEntry) = FoundServer(Api.normalize(e.baseUrl)!!, e.serverName, e.instanceId, null, e.anchors, FoundServer.Kind.AlreadyAdded, e)

    private fun beginAuth(entry: ServerEntry, found: FoundServer? = null) {
        pairJob?.cancel()
        _flow.value?.cancel()
        val f = found ?: foundOf(entry)
        _authServer.value = f
        val anon = Api(f.base, { null }, anchorsOf(entry), ::language)
        _stage.value = Stage.Auth
        if (isTv) { startPairing(anon, entry); return }
        val flow = SignInFlow(
            scope = viewModelScope, gateway = HttpAuthGateway(anon), deviceName = deviceName, platform = platform,
            invitationToken = f.invitationToken, expectedInstanceId = entry.instanceId,
            onGranted = { g -> accept(entry, g) },
        )
        _flow.value = flow
        viewModelScope.launch { flow.events.collect { if (it is SignInEvent.OpenBrowser) _browser.tryEmit(it.url) } }
    }

    /** One verified sign-in or approval: store the credential under this server's id, then open it. */
    private fun accept(entry: ServerEntry, g: SessionGrant) {
        val before = registry.entry(entry.instanceId)
        // Same server, different account: nothing cached for the previous person may survive.
        if (before?.accountId != null && before.accountId != g.account.id) purgeInstanceData()
        val e = entry.copy(
            accountId = g.account.id, accountEmail = g.account.email, displayName = g.identity?.displayName, avatar = g.identity?.avatar, role = g.account.role,
            addedAtMs = if (entry.addedAtMs == 0L) System.currentTimeMillis() else entry.addedAtMs,
        )
        registry.upsert(e)
        registry.saveSecrets(e.instanceId, Secrets(g.bearer, g.expiresIn?.let { System.currentTimeMillis() + it * 1000L }, g.refreshToken, g.device.id.takeIf { it != 0L }, g.device.scope))
        _flow.value = null
        _authServer.value = null
        switchTo(e.instanceId, force = true)
    }

    // ---- Television pairing: approval on a trusted device, polling at the server's pace ----

    fun startPairing() {
        val f = _authServer.value ?: return
        val e = f.existing ?: ServerEntry(f.instanceId, f.base.toString(), f.name, anchors = f.anchors)
        startPairing(Api(f.base, { null }, anchorsOf(e), ::language), e)
    }

    private fun startPairing(a: Api, entry: ServerEntry) {
        pairJob?.cancel()
        _pair.value = PairUi()
        pairJob = viewModelScope.launch {
            var backoff = 10_000L
            while (isActive) {
                try {
                    val p = a.pairStart(deviceName, "google_tv")
                    val qr = qrAddress(p.verificationUrl, p.userCode, a)
                    val expires = System.currentTimeMillis() + p.expiresIn * 1000L
                    _pair.value = PairUi(userCode = p.userCode, verificationUrl = displayAddress(p.verificationUrl, a), qrText = qr, expiresAtMs = expires, starting = false)
                    var interval = p.interval.coerceAtLeast(5) * 1000L
                    while (isActive && System.currentTimeMillis() < expires) {
                        delay(interval)
                        try {
                            val done = a.pairPoll(p.deviceCode)
                            if (done != null) { accept(entry, done); return@launch }
                            interval = p.interval.coerceAtLeast(5) * 1000L
                        } catch (e: ApiException) {
                            when {
                                e.code == "access_denied" -> { _pair.value = PairUi(denied = true, starting = false); return@launch }
                                e.status == 410 || e.code == "expired" -> break
                                e.status == 429 -> interval = ((e.retryAfterSec ?: 10) * 1000L).coerceAtLeast(interval)
                                else -> { _pair.update { it.copy(error = e) }; interval = (interval * 2).coerceAtMost(60_000L) }
                            }
                        }
                    }
                    // Expired: say so and wait for the person to ask for a fresh code, instead of looping on a dead one.
                    _pair.value = PairUi(expired = true, starting = false)
                    return@launch
                } catch (e: ApiException) {
                    _pair.value = PairUi(error = e, starting = false)
                    delay(if (e.status == 429) (e.retryAfterSec ?: 30) * 1000L else backoff)
                    backoff = (backoff * 2).coerceAtMost(120_000L)
                }
            }
        }
    }

    /** A server behind `localhost` hands out an address a television cannot open; use the one this device reached it by. */
    private fun fixHost(url: String, a: Api): HttpUrl? {
        val u = url.toHttpUrlOrNull() ?: return null
        val local = u.host in setOf("localhost", "127.0.0.1", "::1", "10.0.2.2", "0.0.0.0")
        return if (local && u.host != a.base.host) u.newBuilder().scheme(a.base.scheme).host(a.base.host).port(a.base.port).build() else u
    }

    private fun displayAddress(url: String, a: Api): String = fixHost(url, a)?.toString() ?: url

    private fun qrAddress(url: String, code: String, a: Api): String =
        (fixHost(url, a)?.newBuilder()?.addQueryParameter("code", code)?.build()?.toString()) ?: "$url?code=$code"

    /** Leaves Connect or sign-in. Whatever was open is shown again exactly as it was; a first launch stays on Connect. */
    fun cancelAuth() {
        _flow.value?.cancel(); _flow.value = null
        pairJob?.cancel(); pairJob = null
        _authServer.value = null
        _form.value = ServerForm()
        val back = returnStage
        returnStage = null
        _stage.value = back ?: when {
            session?.let { registry.secrets(it.entry.instanceId) != null } == true -> Stage.Main
            session != null -> Stage.Problem(session!!.entry, Recovery.SignedOut("signed_out"))
            else -> Stage.Connect
        }
    }

    // ---- Server management ----

    /** Shows Connect on top of the open server; cancelling returns to it unchanged. */
    fun addServer() {
        returnStage = _stage.value.takeIf { it != Stage.Connect && it != Stage.Auth } ?: returnStage
        _form.value = ServerForm()
        _stage.value = Stage.Connect
    }

    fun rename(id: String, alias: String?) { registry.rename(id, alias); refreshRegistryState() }

    /** Asks before leaving a title that is playing; otherwise switches at once. */
    fun requestSwitch(id: String) {
        if (id == session?.entry?.instanceId) { _stack.value = emptyList(); _tab.value = Tab.Home; return }
        if (_stack.value.any { it is Route.Player }) _switchPrompt.value = id else switchTo(id)
    }

    fun dismissSwitch() { _switchPrompt.value = null }
    fun confirmSwitch() { _switchPrompt.value?.let { _switchPrompt.value = null; switchTo(it) } }

    /**
     * A to B: the player screen closes first (it reports A's last position and releases A's playback session through A's own client),
     * then A's requests are cancelled and their late answers refused, A's data leaves the screen, and only B's session is restored.
     * A's credential is never touched.
     */
    fun switchTo(id: String, force: Boolean = false) {
        val e = registry.entry(id) ?: return
        if (!force && id == session?.entry?.instanceId) return
        _stack.value = emptyList()
        _authServer.value = null; _flow.value?.cancel(); _flow.value = null; pairJob?.cancel()
        open(e)
    }

    /**
     * "Sign out of this server": ends this device's session on the server and forgets the credential here. If the server cannot be
     * reached the local credential is still removed and the remote revocation is queued; the Servers screen shows it as pending.
     */
    fun signOutOf(id: String) {
        val e = registry.entry(id) ?: return
        val s = registry.secrets(id)
        val wasOpen = session?.entry?.instanceId == id
        viewModelScope.launch {
            if (s != null) deliverRevocation(e, s)
            registry.signOutLocal(id)
            purgeInstanceData()
            refreshRegistryState()
            if (wasOpen) open(registry.entry(id)!!)
        }
    }

    /** "Remove server": forgets the entry and everything stored under it on this device. It tries a remote revocation first but is not one. */
    fun removeServer(id: String) {
        val e = registry.entry(id) ?: return
        val s = registry.secrets(id)
        val wasOpen = session?.entry?.instanceId == id
        viewModelScope.launch {
            if (s != null) deliverRevocation(e, s)
            registry.remove(id)
            if (wasOpen) purgeInstanceData()
            refreshRegistryState()
            if (wasOpen) {
                session?.scope?.cancel(); session = null; clearUserData()
                val next = registry.entries().firstOrNull()
                if (next != null) open(next) else _stage.value = Stage.Connect
            }
        }
    }

    /**
     * `POST /api/v1/auth/logout` ends the credential it is sent with. An access token lives one hour, so a stale one is first exchanged
     * for a fresh pair through the rotating refresh token; the pair that is current afterwards is what gets queued if the server is still
     * unreachable (the old refresh token is dead the moment a renewal succeeds).
     */
    private suspend fun deliverRevocation(e: ServerEntry, s: Secrets) {
        val base = Api.normalize(e.baseUrl)!!
        var cur = s
        val settled = try {
            if (cur.refresh != null && (cur.accessExpiresAtMs ?: 0L) - 60_000L <= System.currentTimeMillis()) {
                val r = HttpAuthGateway(Api(base, { null }, anchorsOf(e), ::language)).refresh(cur.refresh!!)
                cur = cur.copy(access = r.accessToken, accessExpiresAtMs = System.currentTimeMillis() + r.expiresIn * 1000L, refresh = r.refreshToken)
            }
            HttpAuthGateway(Api(base, { cur.access }, anchorsOf(e), ::language)).logout(); true
        } catch (ex: ApiException) { ex.status in 400..499 }  // refused as already invalid: nothing is left to revoke
        if (settled) registry.clearPending(e.instanceId) else registry.queueRevocation(e, cur)
        _pendingRevocations.value = registry.pending().map { PendingNote(it.label) }
    }

    /** Tries again every revocation that could not reach its server; any answer from the server settles it. */
    fun retryPendingRevocations() {
        val items = registry.pending()
        if (items.isEmpty()) return
        viewModelScope.launch {
            for (p in items) {
                val s = registry.revealPending(p) ?: run { registry.clearPending(p.instanceId); continue }
                val base = Api.normalize(p.baseUrl) ?: continue
                val a = Api(base, { s.access }, p.anchors.mapNotNull { runCatching { Tls.decode(it) }.getOrNull() }, ::language)
                try { HttpAuthGateway(a).logout(); registry.clearPending(p.instanceId) }
                catch (ex: ApiException) { if (ex.status in 400..499) registry.clearPending(p.instanceId) }
            }
            _pendingRevocations.value = registry.pending().map { PendingNote(it.label) }
        }
    }

    /** Pictures cached on this device. The disk cache is keyed by address, which a reinstalled server may reuse, so it goes with the identity. */
    private fun purgeInstanceData() {
        runCatching {
            val loader = coil3.SingletonImageLoader.get(getApplication<Application>())
            loader.memoryCache?.clear()
            loader.diskCache?.clear()
        }
    }

    // ---- Account, devices ----

    fun setUiMode(mode: String) { store.uiMode = mode }

    fun clearTrustedCertificates(id: String) {
        val e = registry.entry(id) ?: return
        registry.upsert(e.copy(anchors = emptySet())); refreshRegistryState()
        if (session?.entry?.instanceId == id) { switchTo(id, force = true) }
    }

    fun hasCredential(id: String): Boolean = registry.secrets(id) != null

    fun trustedCount(id: String): Int = registry.entry(id)?.anchors?.size ?: 0

    /** Where a person manages devices in a browser, on the open server only: the web page `/account` (docs/API.md, devices). */
    fun webSettingsUrl(): String? = session?.api?.base?.newBuilder()?.addPathSegment("account")?.build()?.toString()

    fun loadDevices() {
        val s = session ?: return
        _devices.value = DevicesUi()
        s.scope.launch {
            val r = guard(s) { s.gateway.sessions() }
            if (live(s)) _devices.value = r.fold({ DevicesUi(Loadable.Ready(it)) }, { DevicesUi(Loadable.Failed(it as? ApiException ?: ApiException(0, Codes.NETWORK, ""))) })
        }
    }

    fun revokeDevice(id: String) = mutateDevices { it.gateway.revokeSession(id) }
    fun revokeOtherDevices() = mutateDevices { it.gateway.revokeOthers() }

    private fun mutateDevices(block: suspend (ActiveSession) -> Unit) {
        val s = session ?: return
        if (deviceScope == "view") return  // a limited television session only looks
        _devices.update { it.copy(busy = true, error = null) }
        s.scope.launch {
            val r = guard(s) { block(s) }
            if (!live(s)) return@launch
            r.onFailure { e -> _devices.update { it.copy(busy = false, error = e as? ApiException) } }
            r.onSuccess { loadDevices() }
        }
    }

    // ---- Catalog ----

    private fun clearUserData() {
        _home.value = Loadable.Loading
        homeExtras?.cancel(); _slides.value = emptyList(); _unwatchedMovies.value = emptyList()
        _grids.value = emptyMap()
        _stack.value = emptyList()
        _tab.value = Tab.Home
        _identity.value = null
        _permissions.value = null
        _serverInfo.value = null
        _devices.value = DevicesUi()
        _switchPrompt.value = null
        lastFocus.clear()
    }

    private fun enterMain() {
        _stage.value = Stage.Main
        refreshHome(initial = true)
    }

    private suspend fun <T> guard(s: ActiveSession, block: suspend () -> T): Result<T> = try {
        val v = block()
        if (live(s)) Result.success(v) else Result.failure(StaleResult())
    } catch (e: ApiException) {
        if (!live(s)) Result.failure(StaleResult()) else {
            if (e.isAuth && s.tokens.health == SessionHealth.Revoked) problem(s, Recovery.SignedOut(s.tokens.revokedCode ?: e.code))
            Result.failure(e)
        }
    }

    /**
     * Runs a call on the open server. Its answer is dropped (a [StaleResult] failure) when the person has left that server meanwhile,
     * so a late answer from A can never appear under B. Callers ignore [StaleResult].
     */
    suspend fun <T> call(block: suspend (Api) -> T): Result<T> {
        val s = session ?: return Result.failure(ApiException(0, Codes.NETWORK, ""))
        return guard(s) { block(s.api) }
    }

    /**
     * Home arrived. The server's JSON home has one featured title and two rows; the web page also shows a slider and a row of
     * unwatched movies. Both are rebuilt here from routes the API already has (title details, the filtered title list), after the
     * page itself is on screen, so a slow extra never delays it. A failed extra is simply not shown.
     */
    private fun homeLoaded(h: Home) {
        _home.value = Loadable.Ready(h)
        val s = session ?: return
        val first = h.featured?.let { Slide(it.title, it.mediaFileId ?: it.title.mediaFileId, it.backdrop, it.overview) }
        val picks = h.slidePicks().drop(1)
        // Slides already loaded stay until their replacements arrive, so the slider does not shrink and jump on a refresh.
        val kept = _slides.value.drop(1).filter { old -> picks.any { it.first.id == old.card.id } }
        _slides.value = listOfNotNull(first) + if (first != null) kept else emptyList()
        homeExtras?.cancel()
        homeExtras = s.scope.launch {
            launch {
                call { it.titles("movie", 1, HOME_ROW, state = "unwatched", sort = "added", reverse = true) }
                    .onSuccess { _unwatchedMovies.value = it.data }
            }
            if (first == null) return@launch
            val rest = picks.map { (card, inProgress) ->
                async {
                    call { it.title(card.showId ?: card.id) }.getOrNull()?.let { d ->
                        val file = if (inProgress) card.mediaFileId else if (d.kind == "movie") d.state.mediaFileId else d.upNext?.mediaFileId
                        Slide(card, file, d.backdrop, d.overview)
                    }
                }
            }.awaitAll().filterNotNull()
            _slides.value = listOf(first) + rest
        }
    }

    fun refreshHome(initial: Boolean = false) {
        val s = session ?: return
        if (initial || _home.value !is Loadable.Ready) _home.value = Loadable.Loading
        s.scope.launch {
            call { it.home() }
                .onSuccess { homeLoaded(it) }
                .onFailure { if (it !is StaleResult && _home.value !is Loadable.Ready) _home.value = Loadable.Failed(it as? ApiException ?: ApiException(0, Codes.NETWORK, "")) }
        }
    }

    /** Pull-to-refresh on Home: new data replaces the old only when it arrives; on failure the old screen stays and a note is shown. */
    fun pullHome() {
        val s = session ?: return
        if (_homeRefreshing.value) return
        _homeRefreshing.value = true
        s.scope.launch {
            call { it.home() }
                .onSuccess { homeLoaded(it) }
                .onFailure { if (it !is StaleResult) _refreshNote.value = it as? ApiException ?: ApiException(0, Codes.NETWORK, "") }
            _homeRefreshing.value = false
        }
    }

    /** Pull-to-refresh on a library list: the first page again with the same sort and filter; the list is replaced only on success. */
    fun pullGrid(kind: String) {
        val s = session ?: return
        val cur = grid(kind)
        if (cur.refreshing || cur.loading) return
        _grids.update { it + (kind to cur.copy(refreshing = true)) }
        s.scope.launch {
            call { it.titles(kind, 1, perPage, cur.query.ifBlank { null }, cur.state, cur.sort, reverse = cur.sort in setOf("added", "rating", "played", "year")) }
                .onSuccess { page ->
                    _grids.update { it + (kind to cur.copy(items = page.data, total = page.meta.total, page = 1, refreshing = false, error = null)) }
                }
                .onFailure { e ->
                    if (e !is StaleResult) {
                        _grids.update { it + (kind to grid(kind).copy(refreshing = false)) }
                        _refreshNote.value = e as? ApiException ?: ApiException(0, Codes.NETWORK, "")
                    }
                }
        }
    }

    fun grid(kind: String): GridState = _grids.value[kind] ?: GridState()

    fun loadGrid(kind: String, reset: Boolean = false, query: String? = null, sort: String? = null, state: String? = null) {
        val s = session ?: return
        val cur = if (reset) GridState(query = query ?: grid(kind).query, sort = sort ?: grid(kind).sort, state = if (state == null) grid(kind).state else state.ifEmpty { null }) else grid(kind)
        if (cur.loading || (!reset && cur.page > 0 && cur.items.size >= cur.total)) return
        _grids.update { it + (kind to cur.copy(loading = true, error = null)) }
        s.scope.launch {
            val next = cur.page + 1
            call { it.titles(kind, next, perPage, cur.query.ifBlank { null }, cur.state, cur.sort, reverse = cur.sort in setOf("added", "rating", "played", "year")) }
                .onSuccess { page ->
                    _grids.update { it + (kind to cur.copy(items = (if (reset) emptyList() else cur.items) + page.data, total = page.meta.total, page = next, loading = false)) }
                }
                .onFailure { e -> if (e !is StaleResult) _grids.update { it + (kind to cur.copy(loading = false, error = e as? ApiException)) } }
        }
    }

    // ---- Navigation ----

    fun selectTab(t: Tab) { _tab.value = t; _stack.value = emptyList() }

    fun push(r: Route) { _stack.update { if (it.lastOrNull() == r) it else it + r } }

    /** Returns false when nothing is left to close, so the system may leave the app. */
    fun back(): Boolean {
        val st = _stage.value
        if ((st == Stage.Connect || st == Stage.Auth) && returnStage != null) { cancelAuth(); return true }
        if (_stack.value.isNotEmpty()) {
            val closed = _stack.value.last()
            _stack.update { it.dropLast(1) }
            if (closed is Route.Player) refreshHome()
            return true
        }
        if (_tab.value != Tab.Home && st == Stage.Main) { _tab.value = Tab.Home; return true }
        return false
    }

    fun openPlayer(r: Route.Player) = push(r)

    /** Absolute address of a signed picture, only ever on the server that is open. */
    fun img(path: String?): String? = session?.api?.resolve(path)
}
