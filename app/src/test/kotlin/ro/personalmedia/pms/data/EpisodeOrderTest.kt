package ro.personalmedia.pms.data

import org.junit.Assert.assertEquals
import org.junit.Test

class EpisodeOrderTest {
    private fun ep(id: Long, n: Int?) = Child(id = id, kind = "episode", name = "E$id", seasonNumber = 1, episodeNumber = n)

    @Test fun `episodes are shown newest first, episode 1 at the bottom`() {
        val fromApi = listOf(ep(10, 1), ep(11, 2), ep(12, 3), ep(13, 10))   // the API lists them first to last
        assertEquals(listOf(13L, 12L, 11L, 10L), fromApi.newestFirst().map { it.id })
    }

    @Test fun `order is by episode number, not by the order of ids`() {
        val shuffled = listOf(ep(5, 3), ep(9, 1), ep(2, 2))
        assertEquals(listOf(3, 2, 1), shuffled.newestFirst().map { it.episodeNumber })
    }

    @Test fun `an episode without a number goes to the bottom and the list is never dropped`() {
        val l = listOf(ep(1, null), ep(2, 2), ep(3, 1)).newestFirst()
        assertEquals(listOf(2L, 3L, 1L), l.map { it.id })
    }

    @Test fun `an empty season stays empty`() = assertEquals(emptyList<Child>(), emptyList<Child>().newestFirst())
}
