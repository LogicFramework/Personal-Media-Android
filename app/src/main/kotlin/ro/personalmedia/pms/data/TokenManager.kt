package ro.personalmedia.pms.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class SessionHealth { Ok, Revoked }

sealed interface Renewal {
    data object Renewed : Renewal
    /** The server answered and refused the credential: logout, revocation, suspension or access expiry. */
    data class Revoked(val code: String) : Renewal
    /** No answer or a server fault: the credential is kept and the call may be retried later. */
    data class Transient(val error: ApiException) : Renewal
}

/**
 * The credential of one server session. Renewals are serialized: if several calls find the access token stale at once, one renews
 * and the others reuse the result, so a rotating refresh token is never presented twice. Only an answer from the server that
 * refuses the refresh token marks the session revoked; a timeout or a 5xx never does.
 *
 * Server rules (contract section 7): the refresh token rotates, so the answer's pair replaces the stored one at once. Presenting a
 * rotated token again after 30 seconds ends the device (`refresh_reuse_detected`, 401); within 30 seconds the server answers
 * `refresh_conflict` (409, `Retry-After: 1`), which is not a refusal: the newest pair is kept and the renewal is tried once more.
 */
class TokenManager(
    private val load: () -> Secrets?,
    private val save: (Secrets) -> Unit,
    private val renew: suspend (refreshToken: String) -> RefreshResult,
    private val clock: () -> Long = System::currentTimeMillis,
    private val skewMs: Long = 60_000,
    private val pause: suspend (ms: Long) -> Unit = { delay(it) },
) {
    private val mutex = Mutex()
    @Volatile var health: SessionHealth = SessionHealth.Ok
        private set
    @Volatile var revokedCode: String? = null
        private set

    fun access(): String? = load()?.access

    fun isStale(): Boolean = load()?.let { s -> s.refresh != null && s.accessExpiresAtMs != null && s.accessExpiresAtMs - skewMs <= clock() } ?: false

    /** Renews if the token the caller used (or null for "if stale") is no longer the current one. */
    suspend fun renewIfNeeded(usedToken: String?, force: Boolean = false): Renewal = mutex.withLock {
        if (health == SessionHealth.Revoked) return Renewal.Revoked(revokedCode ?: "revoked")
        val cur = load() ?: return Renewal.Revoked("signed_out").also { mark(it.code) }
        // Another caller already renewed while this one waited for the lock.
        if (usedToken != null && cur.access != usedToken) return Renewal.Renewed
        if (!force && !isStale()) return Renewal.Renewed
        val refresh = cur.refresh ?: return Renewal.Revoked("not_renewable").also { mark(it.code) }
        try {
            val g = try {
                renew(refresh)
            } catch (e: ApiException) {
                if (e.code != ContractV2.Errors.REFRESH_CONFLICT) throw e
                // Another renewal of this credential is in flight on the server: wait as told, then use what is stored now.
                pause((e.retryAfterSec ?: 1).coerceIn(1, 5) * 1000L)
                val now = load()
                if (now != null && now.access != cur.access) return Renewal.Renewed
                renew(now?.refresh ?: refresh)
            }
            save(cur.copy(access = g.accessToken, accessExpiresAtMs = clock() + g.expiresIn * 1000L, refresh = g.refreshToken))
            Renewal.Renewed
        } catch (e: ApiException) {
            // Only a clear refusal is a revocation. 401/403/400 from the renewal endpoint are; 429, 5xx and network errors are not.
            if (e.status in setOf(400, 401, 403) && e.code != Codes.BAD_RESPONSE) { mark(e.code); Renewal.Revoked(e.code) } else Renewal.Transient(e)
        }
    }

    private fun mark(code: String) { health = SessionHealth.Revoked; revokedCode = code }
}
