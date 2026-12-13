package ro.personalmedia.pms.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** [Loading] while `GET /api/v1/server` is read, [Browser] while the person approves this device in the external browser. */
enum class Step { Loading, Email, Code, Admin, Browser }

enum class LocalError { BadEmail, BadCode }

data class SignInState(
    val step: Step = Step.Loading,
    val email: String = "",
    val busy: Boolean = false,
    val error: ApiException? = null,
    val localError: LocalError? = null,
    /** Wall-clock time after which a new code may be requested (the server's `resend_after`, 60 s). */
    val resendAtMs: Long = 0,
    val codeExpiresAtMs: Long = 0,
    /** Wrong guesses left on the current code, as the server counts them. */
    val attemptsLeft: Int? = null,
    /** The code can no longer be tried (five wrong guesses, or expired): the person starts again. */
    val codeDead: Boolean = false,
    val adminPassword: Boolean = false,
    /** What the server said about itself when this sign-in began; decides which ways in are offered. */
    val info: ServerInfo? = null,
    /** Where the external browser was sent; shown too, in case no browser opens (a television, for instance). */
    val authorizationUrl: String? = null,
    val invitation: InvitationPreview? = null,
    /** The server does not know this invitation (revoked, expired, used up or malformed: one answer, so tokens cannot be probed). */
    val invitationProblem: Boolean = false,
) {
    /** True when the server requires a challenge: the only way in is the external browser. */
    val browserOnly: Boolean get() = info?.captchaRequired == true
}

sealed interface SignInEvent {
    /** Open this address in the system browser. It carries a one-time user code of the server's page, never a credential. */
    data class OpenBrowser(val url: String) : SignInEvent
}

/**
 * Member and administrator sign-in against one server, following `docs/mobile-contract-v2.md` of the server.
 *
 * - Captcha not required (`captcha: null`): the email code is asked for here (`auth/code/start`, `resend`, `verify`; one successful
 *   verification accepts a pending invitation and signs in in the same call), and an administrator may use `auth/password`.
 * - Captcha required: reCAPTCHA cannot run natively, so the app starts the native flow (`auth/native/start`, PKCE S256 and `state`),
 *   opens `authorization_url` in the external browser and polls `auth/native/token` no faster than the server's `interval`.
 *   No credential ever appears in an address and no cookie is copied.
 *
 * Nothing about an email, including whether it belongs to an administrator, differs in what this class sends or shows.
 */
class SignInFlow(
    private val scope: CoroutineScope,
    private val gateway: AuthGateway,
    private val deviceName: String,
    private val platform: String,
    private val invitationToken: String? = null,
    /** The instance id this sign-in was started for; another answer means the address changed hands. */
    private val expectedInstanceId: String? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pause: suspend (ms: Long) -> Unit = { delay(it) },
    private val onGranted: suspend (SessionGrant) -> Unit,
) {
    private val _state = MutableStateFlow(SignInState())
    val state: StateFlow<SignInState> = _state.asStateFlow()
    private val _events = MutableSharedFlow<SignInEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<SignInEvent> = _events

    private var transactionId: String? = null
    private var job: Job? = null

    val hasInvitation: Boolean get() = invitationToken != null

    private val client get() = ClientInfo("app", deviceName, platform)

    init {
        scope.launch { loadInfo() }
        if (invitationToken != null) scope.launch {
            try { _state.update { it.copy(invitation = gateway.invitation(invitationToken)) } }
            catch (e: ApiException) { if (e.status in 400..499) _state.update { it.copy(invitationProblem = true) } }
        }
    }

    /** True while a request or the browser step is running; a second tap does nothing. */
    private fun launchGuarded(block: suspend () -> Unit) {
        if (job?.isActive == true) return
        job = scope.launch { block() }
    }

    private suspend fun loadInfo(): ServerInfo? {
        _state.value.info?.let { return it }
        return try {
            val i = gateway.serverInfo()
            when {
                !i.supported -> { fail(ApiException(426, ContractV2.Errors.UNSUPPORTED_CONTRACT, ""), Step.Email); null }
                expectedInstanceId != null && i.instanceId != expectedInstanceId -> { fail(ApiException(200, ContractV2.Errors.INSTANCE_CHANGED, ""), Step.Email); null }
                else -> { _state.update { it.copy(info = i, step = if (it.step == Step.Loading) Step.Email else it.step) }; i }
            }
        } catch (e: ApiException) { fail(e, Step.Email); null }
    }

    fun submitEmail(raw: String) {
        val email = raw.trim()
        if (!looksLikeEmail(email)) { _state.update { it.copy(localError = LocalError.BadEmail, error = null) }; return }
        launchGuarded { startCode(email) }
    }

    /** The external browser, for a server that requires a challenge and as a choice on any server that offers native authorization. */
    fun startBrowser() = launchGuarded { runBrowser() }

    fun adminPasswordChoice(on: Boolean) = _state.update { it.copy(adminPassword = on, error = null, localError = null, step = if (on) Step.Admin else Step.Email) }

    fun resend() {
        val s = _state.value
        val tx = transactionId ?: return
        if (s.step != Step.Code || clock() < s.resendAtMs) return
        launchGuarded {
            _state.update { it.copy(busy = true, error = null, localError = null) }
            try { applyChallenge(gateway.codeResend(tx), s.email) }
            catch (e: ApiException) {
                when (e.code) {
                    ContractV2.Errors.TRANSACTION_EXPIRED -> { transactionId = null; fail(e, Step.Email) }
                    ContractV2.Errors.TOO_MANY_ATTEMPTS -> _state.update { it.copy(busy = false, error = e, resendAtMs = clock() + (e.retryAfterSec ?: 60) * 1000L) }
                    else -> fail(e, Step.Code)
                }
            }
        }
    }

    fun changeEmail() {
        job?.cancel(); job = null
        resetSecrets()
        _state.update { it.copy(step = Step.Email, codeDead = false, error = null, localError = null, busy = false, authorizationUrl = null, attemptsLeft = null) }
    }

    fun reopenBrowser() { _state.value.authorizationUrl?.let { _events.tryEmit(SignInEvent.OpenBrowser(it)) } }

    fun submitCode(typed: String) {
        val code = typed.filter { it.isDigit() }
        val s = _state.value
        if (code.length != CODE_LENGTH || s.step != Step.Code || s.codeDead) { _state.update { it.copy(localError = LocalError.BadCode) }; return }
        val tx = transactionId ?: return
        launchGuarded {
            _state.update { it.copy(busy = true, error = null, localError = null) }
            try {
                val g = gateway.codeVerify(tx, code)
                onGranted(g)
                resetSecrets()
                _state.update { it.copy(busy = false) }
            } catch (e: ApiException) { failVerify(e) }
        }
    }

    fun submitAdminPassword(username: String, password: String) {
        if (username.isBlank() || password.isEmpty()) return
        launchGuarded {
            _state.update { it.copy(busy = true, error = null) }
            val info = loadInfo() ?: return@launchGuarded
            if (info.captchaRequired) { runBrowser(); return@launchGuarded }
            try {
                val g = gateway.password(username.trim(), password, client)
                onGranted(g)
                resetSecrets()
                _state.update { it.copy(busy = false) }
            } catch (e: ApiException) {
                if (e.code == ContractV2.Errors.CAPTCHA_REQUIRED) { requireBrowser(info); runBrowser() } else fail(e, Step.Admin)
            }
        }
    }

    fun cancel() {
        job?.cancel(); job = null
        resetSecrets()
        _state.value = SignInState(step = Step.Email, info = _state.value.info, invitation = _state.value.invitation, invitationProblem = _state.value.invitationProblem)
    }

    // ---- email code ----

    private suspend fun startCode(email: String) {
        _state.update { it.copy(busy = true, error = null, localError = null, email = email) }
        val info = loadInfo() ?: return
        if (info.captchaRequired) { runBrowser(); return }
        try {
            applyChallenge(gateway.codeStart(email, invitationToken, client), email)
        } catch (e: ApiException) {
            // The server's answer wins over what it said earlier: it wants a challenge, so the browser is the way in.
            if (e.code == ContractV2.Errors.CAPTCHA_REQUIRED) { requireBrowser(info); runBrowser() } else fail(e, Step.Email)
        }
    }

    private fun applyChallenge(c: CodeChallenge, email: String) {
        transactionId = c.transactionId
        val now = clock()
        _state.update {
            it.copy(
                step = Step.Code, busy = false, email = email, codeDead = false, attemptsLeft = c.attemptsLeft,
                resendAtMs = now + c.resendAfter.coerceAtLeast(1) * 1000L,
                codeExpiresAtMs = now + c.expiresIn * 1000L,
            )
        }
    }

    private fun requireBrowser(info: ServerInfo) =
        _state.update { it.copy(info = info.copy(captcha = (info.captcha ?: CaptchaInfo()).copy(required = true))) }

    private fun failVerify(e: ApiException) {
        when (e.code) {
            // Wrong code: shown with the guesses left. The fifth wrong guess ends the transaction.
            ContractV2.Errors.INVALID_CODE -> _state.update { it.copy(busy = false, error = e, attemptsLeft = e.attemptsLeft, codeDead = e.attemptsLeft == 0) }
            // Expired, used, superseded by a resend or out of guesses: only starting again helps.
            ContractV2.Errors.TRANSACTION_EXPIRED -> { transactionId = null; fail(e, Step.Email) }
            ContractV2.Errors.ACCOUNT_SUSPENDED, ContractV2.Errors.ACCESS_EXPIRED -> { transactionId = null; fail(e, Step.Email) }
            else -> _state.update { it.copy(busy = false, error = e) }
        }
    }

    // ---- native sign-in in the external browser ----

    /** Opens the server's approval page and polls, honoring the server's interval, until the person approved, refused or it expired. */
    private suspend fun runBrowser() {
        _state.update { it.copy(busy = true, error = null, localError = null) }
        val info = loadInfo() ?: return
        if (!info.nativeSignIn) { fail(ApiException(426, ContractV2.Errors.UNSUPPORTED_CONTRACT, ""), Step.Email); return }
        val p = Pkce.create()
        val start = try { gateway.nativeStart(deviceName, platform, p.state, p.challenge) } catch (e: ApiException) { fail(e, Step.Email); return }
        _state.update { it.copy(step = Step.Browser, busy = true, authorizationUrl = start.authorizationUrl) }
        _events.tryEmit(SignInEvent.OpenBrowser(start.authorizationUrl))
        val interval = start.interval.coerceAtLeast(1) * 1000L
        val endsAt = clock() + start.expiresIn * 1000L
        var wait = interval
        while (scope.isActive) {
            pause(wait)
            if (clock() >= endsAt) { fail(ApiException(410, ContractV2.Errors.EXPIRED, ""), Step.Email); return }
            try {
                when (val r = gateway.nativePoll(start.deviceCode, p.verifier)) {
                    NativePoll.Pending -> wait = interval
                    is NativePoll.Granted -> {
                        // The answer must belong to this attempt.
                        if (r.state != p.state) { fail(ApiException(200, ContractV2.Errors.STATE_MISMATCH, ""), Step.Email); return }
                        onGranted(r.credentials)
                        resetSecrets()
                        _state.update { it.copy(busy = false) }
                        return
                    }
                }
            } catch (e: ApiException) {
                when {
                    e.status == 429 -> wait = ((e.retryAfterSec ?: 10) * 1000L).coerceAtLeast(interval)
                    // pkce_mismatch, access_denied, expired and the like finish the transaction: nothing more to ask.
                    e.status in 400..499 && e.status != 408 -> { fail(e, Step.Email); return }
                    else -> wait = (wait * 2).coerceAtMost(30_000L)  // transient: back off, keep waiting
                }
            }
        }
    }

    private fun fail(e: ApiException, step: Step) = _state.update { it.copy(busy = false, error = e, step = step, authorizationUrl = if (step == Step.Browser) it.authorizationUrl else null) }

    private fun resetSecrets() { transactionId = null }

    companion object {
        const val CODE_LENGTH = 6
        fun looksLikeEmail(s: String): Boolean = s.length in 3..254 && s.count { it == '@' } == 1 && s.substringAfter('@').contains('.') && !s.startsWith("@") && !s.endsWith(".") && s.none { it.isWhitespace() }
    }
}
