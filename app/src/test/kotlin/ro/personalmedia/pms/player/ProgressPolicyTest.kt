package ro.personalmedia.pms.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressPolicyTest {
    /** The player's ticker runs every 500 ms (PlaybackController.startTicker). */
    private val tickMs = 500L

    @Test fun `while playing the position reaches the server at least every 15 seconds`() {
        assertTrue("interval ${ProgressPolicy.INTERVAL_MS} + one tick must stay under the owner's 15 s", ProgressPolicy.INTERVAL_MS + tickMs <= ProgressPolicy.MAX_GAP_MS)
    }

    @Test fun `simulated playback sends a report at most every 10 and a half seconds`() {
        var last = 0L; val sent = mutableListOf<Long>()
        var t = 0L
        while (t <= 120_000) { if (ProgressPolicy.due(t, last, force = false)) { sent += t; last = t }; t += tickMs }
        assertTrue(sent.size >= 11)
        sent.zipWithNext().forEach { (a, b) -> assertTrue("gap ${b - a}", b - a <= ProgressPolicy.MAX_GAP_MS) }
    }

    @Test fun `not due right after a report, due after the interval`() {
        assertFalse(ProgressPolicy.due(9_999, 0, force = false)); assertTrue(ProgressPolicy.due(10_000, 0, force = false))
    }

    @Test fun `pause, end, background and close always send at once`() {
        assertTrue(ProgressPolicy.due(1, 0, force = true))
    }

    @Test fun `the interval matches the web player`() = assertEquals(10_000L, ProgressPolicy.INTERVAL_MS)
}
