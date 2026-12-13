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

enum class Step { Email, Captcha, Code, Admin }

enum class LocalError { BadEmail, BadCode }

data class SignInState(
    val step: Step = Step.Email,
    val email: String = "",
    val masked: String = "",
    val busy: Boolean = false,
    val error: ApiException? = null,
    val localError: LocalError? = null,
    /** Wall-clock time after which a new code may be requested (server timing, 60 s by default). */
    val resendAtMs: Long = 0,
    val codeExpiresAtMs: Long = 0,
    /** The code can no longer be tried (five guesses, or expired): only "send a new code" remains. */
    val codeDead: Boolean = false,
    val adminPassword: Boolean = false,
    /** The server-hosted challenge page, shown too in case no browser opens (a television, for instance). */
    val captchaUrl: String? = null,
    val invitation: InvitationInfo? = null,
)

sealed interface SignInEvent {
    /** Open this address in the system browser: the server-hosted reCAPTCHA page. Never carries a token. */
    data class OpenBrowser(val url: String) : SignInEvent
}

/**
 * Member and administrator sign-in against one server, as one transaction bound to this app by PKCE and `state`.
 *
 * reCAPTCHA cannot run natively, so the server hosts it: the app opens the transaction's page in the system browser and polls the
 * transaction until the server reports the challenge passed (the explicit approval/polling default). The email code is then asked for
 * and typed in the app; one successful verification accepts a pending invitation and signs in in the same call.
 * Nothing about an email, including whether it belongs to an administrator, differs in what this class sends or shows.
 */
class SignInFlow(
    private val scope: CoroutineScope,
    private val gateway: AuthGateway,
    private val deviceName: String,
    private val platform: String,
    private val invitationToken: String? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onGranted: suspend (SessionGrant) -> Unit,
) {
    private val _state = MutableStateFlow(SignInState())
    val state: StateFlow<SignInState> = _state.asStateFlow()
    private val _events = MutableSharedFlow<SignInEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<SignInEvent> = _events

    private var pkce: Pkce? = null
    private var tx: TransactionStart? = null
    private var txExpiresAt = 0L
    private var captchaPassed = false
    private var job: Job? = null

    val hasInvitation: Boolean get() = invitationToken != null

    init {
        if (invitationToken != null) scope.launch { _state.update { it.copy(invitation = runCatching { gateway.invitation(invitationToken) }.getOrNull()) } }
    }

    /** True while a request or the browser step is running; a second tap does nothing. */
    private fun launchGuarded(block: suspend () -> Unit) {
        if (job?.isActive == true) return
        job = scope.launch { block() }
    }

    fun submitEmail(raw: String) {
        val email = raw.trim()
        if (!looksLikeEmail(email)) { _state.update { it.copy(localError = LocalError.BadEmail, error = null) }; return }
        launchGuarded { sendCode(email, rotate = false) }
    }

    fun adminPasswordChoice(on: Boolean) = _state.update { it.copy(adminPassword = on, error = null, localError = null, step = if (on) Step.Admin else Step.Email) }

    fun resend() {
        val s = _state.value
        if (s.step != Step.Code || clock() < s.resendAtMs) return
        launchGuarded { sendCode(s.email, rotate = true) }
    }

    fun changeEmail() {
        job?.cancel(); job = null
        _state.update { it.copy(step = Step.Email, masked = "", codeDead = false, error = null, localError = null, busy = false) }
    }

    fun reopenBrowser() { tx?.let { _events.tryEmit(SignInEvent.OpenBrowser(it.captchaUrl)) } }

    fun submitCode(typed: String) {
        val code = typed.filter { it.isDigit() }
        val s = _state.value
        if (code.length != CODE_LENGTH || s.step != Step.Code || s.codeDead) { _state.update { it.copy(localError = LocalError.BadCode) }; return }
        launchGuarded {
            val p = pkce; val t = tx ?: return@launchGuarded
            _state.update { it.copy(busy = true, error = null, localError = null) }
            try {
                val g = gateway.verify(t.transactionId, s.email, code, p!!.verifier, invitationToken)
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
            try {
                if (!ensureTransaction()) return@launchGuarded
                if (!captchaPassed && !awaitCaptcha()) return@launchGuarded
                _state.update { it.copy(step = Step.Admin, busy = true) }
                val g = gateway.adminPassword(tx!!.transactionId, username.trim(), password, pkce!!.verifier)
                onGranted(g)
                resetSecrets()
                _state.update { it.copy(busy = false) }
            } catch (e: ApiException) { failGeneric(e, Step.Admin) }
        }
    }

    fun cancel() {
        job?.cancel(); job = null
        resetSecrets()
        _state.value = SignInState(invitation = _state.value.invitation)
    }

    // ---- internals ----

    private suspend fun sendCode(email: String, rotate: Boolean, retried: Boolean = false) {
        _state.update { it.copy(busy = true, error = null, localError = null, email = email) }
        try {
            if (!ensureTransaction()) return
            if (!captchaPassed && !awaitCaptcha()) return
            val issued = gateway.requestCode(tx!!.transactionId, email, invitationToken)
            val now = clock()
            _state.update {
                it.copy(
                    step = Step.Code, busy = false, masked = issued.maskedDestination, codeDead = false,
                    resendAtMs = now + issued.resendAfter.coerceAtLeast(1) * 1000L,
                    codeExpiresAtMs = now + issued.expiresIn * 1000L,
                )
            }
        } catch (e: ApiException) {
            if (e.code == ContractV2.Errors.CAPTCHA_REQUIRED && !retried) { captchaPassed = false; sendCode(email, rotate, retried = true) }  // the server wants a fresh challenge
            else failGeneric(e, if (rotate) Step.Code else Step.Email)
        }
    }

    private suspend fun ensureTransaction(): Boolean {
        if (tx != null && clock() < txExpiresAt) return true
        captchaPassed = false
        return try {
            val p = Pkce.create()
            val t = gateway.startTransaction(p.challenge, p.state, deviceName, platform)
            pkce = p; tx = t; txExpiresAt = clock() + t.expiresIn * 1000L
            true
        } catch (e: ApiException) { failGeneric(e, _state.value.step.takeIf { it != Step.Captcha } ?: Step.Email); false }
    }

    /** Opens the server's page in the browser and polls, honoring the server's interval, until it reports the challenge passed. */
    private suspend fun awaitCaptcha(): Boolean {
        val t = tx ?: return false
        val p = pkce ?: return false
        _state.update { it.copy(step = Step.Captcha, busy = true, captchaUrl = t.captchaUrl) }
        _events.tryEmit(SignInEvent.OpenBrowser(t.captchaUrl))
        var wait = t.interval.coerceAtLeast(1) * 1000L
        while (scope.isActive) {
            delay(wait)
            if (clock() >= txExpiresAt) { tx = null; failGeneric(ApiException(410, ContractV2.Errors.TRANSACTION_EXPIRED, ""), Step.Email); return false }
            try {
                when (gateway.transactionStatus(t.transactionId, p.state).status) {
                    "captcha_passed" -> { captchaPassed = true; return true }
                    "expired" -> { tx = null; failGeneric(ApiException(410, ContractV2.Errors.TRANSACTION_EXPIRED, ""), Step.Email); return false }
                }
                wait = t.interval.coerceAtLeast(1) * 1000L
            } catch (e: ApiException) {
                if (e.status == 429) wait = ((e.retryAfterSec ?: 10) * 1000L).coerceAtLeast(wait)
                else if (e.status in 400..499 && e.status != 408) { tx = null; failGeneric(e, Step.Email); return false }
                else wait = (wait * 2).coerceAtMost(30_000L)  // transient: back off, keep waiting
            }
        }
        return false
    }

    private fun failVerify(e: ApiException) {
        when (e.code) {
            ContractV2.Errors.CODE_LOCKED, ContractV2.Errors.CODE_EXPIRED -> _state.update { it.copy(busy = false, error = e, codeDead = true) }
            ContractV2.Errors.TRANSACTION_EXPIRED -> { tx = null; failGeneric(e, Step.Email) }
            ContractV2.Errors.CAPTCHA_REQUIRED -> { captchaPassed = false; failGeneric(e, Step.Code) }
            else -> _state.update { it.copy(busy = false, error = e) }
        }
    }

    private fun failGeneric(e: ApiException, step: Step) = _state.update { it.copy(busy = false, error = e, step = step) }

    private fun resetSecrets() { pkce = null; tx = null; captchaPassed = false }

    companion object {
        const val CODE_LENGTH = 6
        fun looksLikeEmail(s: String): Boolean = s.length in 3..254 && s.count { it == '@' } == 1 && s.substringAfter('@').contains('.') && !s.startsWith("@") && !s.endsWith(".") && s.none { it.isWhitespace() }
    }
}
