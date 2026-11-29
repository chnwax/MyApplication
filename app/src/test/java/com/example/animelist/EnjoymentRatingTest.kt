package com.example.animelist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EnjoymentRatingTest {
    @Test
    fun `choice indexes map exactly to no rating or one through ten`() {
        assertEquals(11, EnjoymentRating.CHOICE_LABELS.size)
        assertNull(EnjoymentRating.fromChoiceIndex(0))
        assertEquals(1, EnjoymentRating.fromChoiceIndex(1))
        assertEquals(10, EnjoymentRating.fromChoiceIndex(10))
        assertNull(EnjoymentRating.fromChoiceIndex(11))
    }

    @Test
    fun `suffix distinguishes private enjoyment from MAL score`() {
        val item = AnimeItem(
            title = "Test",
            position = 1,
            listType = ListType.MANGA,
            enjoymentRating = 8,
        )

        assertEquals("  [Ocena przyjemności: 8/10]", EnjoymentRating.suffix(item))
    }
}
