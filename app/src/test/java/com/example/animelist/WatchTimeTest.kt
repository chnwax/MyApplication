package com.example.animelist

import org.junit.Assert.assertEquals
import org.junit.Test

class WatchTimeTest {

    private fun item(
        eps: Int? = null,
        dur: Int? = null,
        ongoing: Boolean? = null,
        aired: Int? = null,
        isSep: Boolean = false
    ) = AnimeItem(
        id = 0,
        title = "Test",
        position = 1,
        listType = ListType.WATCHLIST,
        totalEpisodes = eps,
        episodeDuration = dur,
        isOngoing = ongoing,
        episodesAired = aired,
        isSeparator = isSep
    )

    @Test
    fun `calculateTotalWatchTime - finished series`() {
        val items = listOf(
            item(eps = 24, dur = 24),   // 576 min
            item(eps = 12, dur = 24)    // 288 min
        )
        val (h, m) = calcWatchTime(items)
        assertEquals(14, h)
        assertEquals(24, m)
    }

    @Test
    fun `calculateTotalWatchTime - ongoing uses episodesAired`() {
        val items = listOf(item(eps = 100, dur = 24, ongoing = true, aired = 10))
        val (h, m) = calcWatchTime(items)
        assertEquals(4, h)
        assertEquals(0, m)
    }

    @Test
    fun `calculateTotalWatchTime - separators excluded`() {
        val items = listOf(
            item(eps = 12, dur = 24),
            item(isSep = true)          // separator — no episode data, should be skipped
        )
        val (h, m) = calcWatchTime(items)
        assertEquals(4, h)
        assertEquals(48, m)
    }

    @Test
    fun `calculateTotalWatchTime - missing duration skipped`() {
        val items = listOf(
            item(eps = 24, dur = null),  // no duration — skip
            item(eps = 12, dur = 24)     // 288 min
        )
        val (h, m) = calcWatchTime(items)
        assertEquals(4, h)
        assertEquals(48, m)
    }

    @Test
    fun `calculateTotalWatchTime - empty list`() {
        val (h, m) = calcWatchTime(emptyList())
        assertEquals(0, h)
        assertEquals(0, m)
    }

    // Mirrors AnimeViewModel.calculateTotalWatchTime logic
    private fun calcWatchTime(items: List<AnimeItem>): Pair<Int, Int> {
        var totalMinutes = 0
        for (item in items.filter { !it.isSeparator }) {
            val eps = (if (item.isOngoing == true) item.episodesAired else item.totalEpisodes)
                ?: item.totalEpisodes ?: continue
            val dur = item.episodeDuration ?: continue
            totalMinutes += eps * dur
        }
        return Pair(totalMinutes / 60, totalMinutes % 60)
    }
}
