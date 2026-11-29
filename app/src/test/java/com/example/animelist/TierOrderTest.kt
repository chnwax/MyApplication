package com.example.animelist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TierOrderTest {

    private fun anime(id: Long, pos: Int, tier: String? = null) =
        AnimeItem(id = id, title = "A$id", position = pos, listType = ListType.MANGA, tierLabel = tier)

    private fun sep(id: Long, pos: Int, label: String) =
        TierSeparator(id = id, listType = ListType.MANGA, position = pos, label = label)

    private fun order(r: TierOrder.Result): List<String> =
        TierOrder.displayOrder(r.anime, r.separators).map {
            when (it) {
                is TierOrder.Row.Anime -> "A${it.item.id}"
                is TierOrder.Row.Sep   -> "|${it.sep.label}"
            }
        }

    @Test
    fun `tie between anime and separator keeps anime first and is renumbered apart`() {
        // Shape found in a real backup: "The Climber" and separator "S" both at position 5.
        val anime = listOf(anime(1, 4), anime(2, 5), anime(3, 6))
        val seps  = listOf(sep(10, 1, "SSS"), sep(11, 5, "S"))

        val fixed = TierOrder.normalize(anime, seps)

        assertEquals(listOf("|SSS", "A1", "A2", "|S", "A3"), order(fixed))
        val positions = (fixed.anime.map { it.position } + fixed.separators.map { it.position }).sorted()
        assertEquals((1..5).toList(), positions)
    }

    @Test
    fun `tier labels are derived from the separator above each row`() {
        val anime = listOf(anime(1, 1), anime(2, 3, tier = "F"), anime(3, 5))
        val seps  = listOf(sep(10, 2, "S"), sep(11, 4, "A"))

        val byId = TierOrder.normalize(anime, seps).anime.associateBy { it.id }

        assertNull(byId.getValue(1).tierLabel)          // above the first separator
        assertEquals("S", byId.getValue(2).tierLabel)   // stale "F" corrected
        assertEquals("A", byId.getValue(3).tierLabel)
    }

    @Test
    fun `already consistent list produces no changes`() {
        val anime = listOf(anime(1, 2, "S"), anime(2, 3, "S"), anime(3, 5, "A"))
        val seps  = listOf(sep(10, 1, "S"), sep(11, 4, "A"))

        val fixed = TierOrder.normalize(anime, seps)

        assertTrue(fixed.changedAnime(anime).isEmpty())
        assertTrue(fixed.changedSeparators(seps).isEmpty())
    }

    @Test
    fun `list without separators is left untouched (manual tier labels)`() {
        val anime = listOf(anime(1, 1, "A"), anime(2, 1, "SSS"))

        val fixed = TierOrder.normalize(anime, emptyList())

        assertSame(anime, fixed.anime)
    }

    @Test
    fun `anime rows that tie keep their incoming order`() {
        // AnimeAdapter.buildRows delegates to displayOrder; it relies on the sort being stable.
        val anime = listOf(anime(7, 2), anime(3, 2))
        val seps  = listOf(sep(10, 2, "S"))

        val rows = TierOrder.displayOrder(anime, seps)

        assertEquals(listOf(7L, 3L), rows.filterIsInstance<TierOrder.Row.Anime>().map { it.item.id })
        assertTrue(rows.last() is TierOrder.Row.Sep)
    }
}
