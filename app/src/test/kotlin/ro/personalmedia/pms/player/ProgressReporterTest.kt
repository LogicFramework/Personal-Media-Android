package ro.personalmedia.pms.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ro.personalmedia.pms.data.ApiException
import ro.personalmedia.pms.data.Codes
import ro.personalmedia.pms.player.ProgressReporter.Outcome

@OptIn(ExperimentalCoroutinesApi::class)
class ProgressReporterTest {
    private data class Sent(val pos: Long, val state: String, val release: Boolean)

    private val sent = mutableListOf<Sent>()
    private val noted = mutableListOf<Pair<Int, String>>()

    private fun reporter(timeout: Long = 15_000, send: suspend (String, Long, String, Boolean) -> Int) =
        ProgressReporter(send = { u, p, s, r -> sent += Sent(p, s, r); send(u, p, s, r) }, timeoutMs = timeout, retryDelayMs = 1_000, note = { s, c -> noted += s to c })

    @Test fun `a normal report is delivered and nothing is noted for 204`() = runTest {
        val r = reporter { _, _, _, _ -> 204 }
        assertEquals(Outcome.Delivered, r.last("u", 5_000, "paused"))
        assertEquals(listOf(Sent(5_000, "paused", false)), sent)
        assertTrue(noted.isEmpty())
    }

    @Test fun `an answer other than 204 is noted without address or body`() = runTest {
        val r = reporter { _, _, _, _ -> 200 }
        r.last("https://secret.example/stream/TOKEN/file", 1, "playing")
        assertEquals(listOf(200 to ""), noted)
    }

    @Test fun `the closing report is tried once more after a network fault`() = runTest {
        var calls = 0
        val r = reporter { _, _, _, _ -> if (++calls == 1) throw ApiException(0, Codes.NETWORK, "") else 204 }
        assertEquals(Outcome.Delivered, r.last("u", 9_000, "paused", release = true))
        assertEquals(2, sent.size)
        assertTrue(sent.all { it.release && it.pos == 9_000L })
    }

    @Test fun `a report that fails twice is lost, not retried forever`() = runTest {
        val r = reporter { _, _, _, _ -> throw ApiException(503, "unavailable", "") }
        assertEquals(Outcome.Lost, r.last("u", 1, "ended", release = true))
        assertEquals(2, sent.size)
    }

    @Test fun `a refusal is not retried and is handed back`() = runTest {
        val r = reporter { _, _, _, _ -> throw ApiException(403, "access_revoked", "") }
        val o = r.last("u", 1, "paused")
        assertTrue(o is Outcome.Refused && o.error.code == "access_revoked")
        assertEquals(1, sent.size)
    }

    @Test fun `a hung call is given up after the timeout so it cannot hold the queue`() = runTest {
        var calls = 0
        val r = reporter(timeout = 15_000) { _, _, _, _ -> if (++calls == 1) { delay(10 * 60_000); 204 } else 204 }
        val first = launch { assertEquals(Outcome.Delivered, r.last("u", 1, "paused")) }
        advanceTimeBy(15_000 + 1_000 + 100); runCurrent()
        first.join()
        assertEquals(2, calls)
        assertTrue(noted.contains(0 to "timeout"))
    }

    @Test fun `a periodic report is skipped while the previous one is on its way`() = runTest {
        val gate = CompletableDeferred<Int>()
        val r = reporter { _, _, _, _ -> gate.await() }
        val first = launch { r.playing("u", 10_000) }
        runCurrent()
        assertNull(r.playing("u", 20_000))
        gate.complete(204); first.join()
        assertEquals(1, sent.size)
        assertEquals(Outcome.Delivered, r.playing("u", 30_000))
    }

    @Test fun `reports go one at a time and in order`() = runTest {
        val gate = CompletableDeferred<Int>()
        var first = true
        val r = reporter { _, _, _, _ -> if (first) { first = false; gate.await() } else 204 }
        val a = launch { r.playing("u", 10_000) }
        runCurrent()
        val b = launch { r.last("u", 11_000, "paused") }
        runCurrent()
        assertEquals("the pause waits for the slow report", 1, sent.size)
        gate.complete(204); a.join(); b.join()
        assertEquals(listOf(10_000L, 11_000L), sent.map { it.pos })
    }
}
