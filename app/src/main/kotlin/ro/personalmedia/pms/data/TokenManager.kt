package ro.personalmedia.pms.data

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
 */
class TokenManager(
    private val load: () -> Secrets?,
    private val save: (Secrets) -> Unit,
    private val renew: suspend (refreshToken: String) -> SessionGrant,
    private val clock: () -> Long = System::currentTimeMillis,
    private val skewMs: Long = 60_000,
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
            val g = renew(refresh)
            save(
                cur.copy(
                    access = g.bearer,
                    accessExpiresAtMs = g.expiresIn?.let { clock() + it * 1000L },
                    refresh = g.refreshToken ?: cur.refresh,
                    deviceId = g.device.id.takeIf { it != 0L } ?: cur.deviceId,
                    scope = g.device.scope,
                ),
            )
            Renewal.Renewed
        } catch (e: ApiException) {
            // Only a clear refusal is a revocation. 401/403/400 from the renewal endpoint are; 429, 5xx and network errors are not.
            if (e.status in setOf(400, 401, 403) && e.code != Codes.BAD_RESPONSE) { mark(e.code); Renewal.Revoked(e.code) } else Renewal.Transient(e)
        }
    }

    private fun mark(code: String) { health = SessionHealth.Revoked; revokedCode = code }
}
