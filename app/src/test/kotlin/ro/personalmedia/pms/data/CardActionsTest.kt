package ro.personalmedia.pms.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CardActionsTest {
    @Test fun `a movie is marked by its own id`() = assertEquals(7L, Card(id = 7, kind = "movie").unwatchedTargetId())

    @Test fun `an episode marks the whole show by show_id`() = assertEquals(40L, Card(id = 901, kind = "episode", showId = 40).unwatchedTargetId())

    @Test fun `an episode without show_id marks nothing instead of guessing`() = assertNull(Card(id = 901, kind = "episode").unwatchedTargetId())

    @Test fun `a show card is marked by its own id`() = assertEquals(40L, Card(id = 40, kind = "show").unwatchedTargetId())

    private fun ep(id: Long, show: Long) = Card(id = id, kind = "episode", showId = show)

    @Test fun `the slider takes what is in progress first, then the newest, five at most`() {
        val home = Home(continueWatching = listOf(Card(1), ep(900, 40)), recent = listOf(Card(2), Card(3), Card(4), Card(5)))
        assertEquals(listOf(1L to true, 900L to true, 2L to false, 3L to false, 4L to false), home.slidePicks().map { it.first.id to it.second })
    }

    @Test fun `a title shows once in the slider, also a show in progress that is among the newest`() {
        val home = Home(continueWatching = listOf(ep(900, 40), Card(1)), recent = listOf(Card(40, kind = "show"), Card(1), Card(2)))
        assertEquals(listOf(900L, 1L, 2L), home.slidePicks().map { it.first.id })
    }

    @Test fun `an empty home has no slides`() = assertEquals(emptyList<Pair<Card, Boolean>>(), Home().slidePicks())
}
