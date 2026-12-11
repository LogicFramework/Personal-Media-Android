package ro.personalmedia.pms.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import ro.personalmedia.pms.ui.common.formatTime

class FormatTest {
    @Test fun `times read as minutes and hours`() {
        assertEquals("0:00", formatTime(0))
        assertEquals("0:26", formatTime(26_922))
        assertEquals("2:00", formatTime(120_000))
        assertEquals("1:02:03", formatTime(3_723_000))
        assertEquals("0:00", formatTime(-5))
    }
}
