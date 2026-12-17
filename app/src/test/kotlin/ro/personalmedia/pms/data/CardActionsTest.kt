package ro.personalmedia.pms.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CardActionsTest {
    @Test fun `a movie is marked by its own id`() = assertEquals(7L, Card(id = 7, kind = "movie").unwatchedTargetId())

    @Test fun `an episode marks the whole show by show_id`() = assertEquals(40L, Card(id = 901, kind = "episode", showId = 40).unwatchedTargetId())

    @Test fun `an episode without show_id marks nothing instead of guessing`() = assertNull(Card(id = 901, kind = "episode").unwatchedTargetId())

    @Test fun `a show card is marked by its own id`() = assertEquals(40L, Card(id = 40, kind = "show").unwatchedTargetId())
}
