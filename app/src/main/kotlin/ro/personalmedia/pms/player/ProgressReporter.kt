package ro.personalmedia.pms.player

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import ro.personalmedia.pms.data.ApiException

/**
 * Sends watch positions the way the server's `docs/API.md` (progress reports) describes: **one at a time**, so a slow older report can
 * never arrive after a newer one; a periodic report is dropped when the previous one is still on its way instead of piling up behind
 * it; a call that hangs is given up after [timeoutMs] so it cannot hold the queue; and a report that must not be lost (pause, end,
 * closing, with `release`) waits its turn and is tried once more after a network fault, a timeout or a 5xx.
 *
 * [send] performs the call and returns the HTTP status (204 is the normal answer). [note] hears every other status, so a debug build can
 * log it; it receives no address, token or body.
 */
class ProgressReporter(
    private val send: suspend (url: String, positionMs: Long, state: String, release: Boolean) -> Int,
    private val timeoutMs: Long = 15_000,
    private val retryDelayMs: Long = 1_000,
    private val note: (status: Int, code: String) -> Unit = { _, _ -> },
) {
    sealed interface Outcome {
        /** The server answered 2xx. */
        data object Delivered : Outcome
        /** No answer in time, a network fault or a server error: the position did not arrive. */
        data object Lost : Outcome
        /** The server refused it (4xx other than 429), for example `access_revoked`; trying again would not help. */
        data class Refused(val error: ApiException) : Outcome
    }

    private val lock = Mutex()

    /** A periodic "playing" report. Returns null when it was skipped because the previous report is still in flight. */
    suspend fun playing(url: String, positionMs: Long): Outcome? {
        if (!lock.tryLock()) return null
        try { return attempt(url, positionMs, "playing", false, timeoutMs) } finally { lock.unlock() }
    }

    /** A report that must arrive: pause, `ended`, or the closing one with [release]. Waits for the one in flight, then tries up to twice. */
    suspend fun last(url: String, positionMs: Long, state: String, release: Boolean = false, retry: Boolean = true, timeoutMs: Long = this.timeoutMs): Outcome =
        lock.withLock {
            var o = attempt(url, positionMs, state, release, timeoutMs)
            if (o is Outcome.Lost && retry) { delay(retryDelayMs); o = attempt(url, positionMs, state, release, timeoutMs) }
            o
        }

    private suspend fun attempt(url: String, positionMs: Long, state: String, release: Boolean, timeoutMs: Long): Outcome = try {
        val status = withTimeoutOrNull(timeoutMs) { send(url, positionMs, state, release) }
        when {
            status == null -> { note(0, "timeout"); Outcome.Lost }
            else -> { if (status != 204) note(status, ""); Outcome.Delivered }
        }
    } catch (e: ApiException) {
        note(e.status, e.code)
        if (e.status == 0 || e.status >= 500 || e.status == 429) Outcome.Lost else Outcome.Refused(e)
    }
}
