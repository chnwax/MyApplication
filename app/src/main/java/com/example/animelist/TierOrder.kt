package com.example.animelist

/**
 * Anime rows and tier separators share one position space but live in two tables. This object is
 * the single definition of how the two interleave, so the adapter, the repository repair pass and
 * the AI/copy exports all agree on what the user is looking at.
 *
 * Ordering rule (unchanged from what [AnimeAdapter.buildRows] always displayed): ascending
 * position; on a tie the anime row comes first, then the separator. Ties used to be created by
 * inserts and deletes that shifted only the anime table — see [normalize].
 */
object TierOrder {

    sealed class Row {
        abstract val position: Int
        data class Anime(val item: AnimeItem) : Row() { override val position get() = item.position }
        data class Sep(val sep: TierSeparator) : Row() { override val position get() = sep.position }
    }

    /** Display order. Stable, so anime rows that tie keep their DAO (position, rowid) order. */
    fun displayOrder(anime: List<AnimeItem>, separators: List<TierSeparator>): List<Row> =
        (anime.map { Row.Anime(it) } + separators.map { Row.Sep(it) })
            .sortedWith(compareBy<Row> { it.position }.thenBy { if (it is Row.Sep) 1 else 0 })

    data class Result(
        val anime: List<AnimeItem>,
        val separators: List<TierSeparator>,
    ) {
        fun changedAnime(before: List<AnimeItem>): List<AnimeItem> {
            val old = before.associateBy { it.id }
            return anime.filter { n -> old[n.id].let { it == null || it.position != n.position || it.tierLabel != n.tierLabel } }
        }
        fun changedSeparators(before: List<TierSeparator>): List<TierSeparator> {
            val old = before.associateBy { it.id }
            return separators.filter { n -> old[n.id]?.position != n.position }
        }
    }

    /**
     * Renumbers a tiered list to 1..N in its current display order and derives every anime's
     * [AnimeItem.tierLabel] from the separator above it (null above the first separator), which is
     * exactly what a drag commits in [AnimeAdapter.onDragComplete].
     *
     * The visible order is preserved bit-for-bit; only the stored numbers change. Lists without
     * separators are returned untouched: there the user picks tier labels by hand (legacy mode).
     */
    fun normalize(anime: List<AnimeItem>, separators: List<TierSeparator>): Result {
        if (separators.isEmpty()) return Result(anime, separators)
        var pos = 1
        var tier: String? = null
        val outAnime = ArrayList<AnimeItem>(anime.size)
        val outSeps = ArrayList<TierSeparator>(separators.size)
        for (row in displayOrder(anime, separators)) {
            when (row) {
                is Row.Sep -> {
                    tier = row.sep.label
                    outSeps += row.sep.copy(position = pos++)
                }
                is Row.Anime -> outAnime += row.item.copy(position = pos++, tierLabel = tier)
            }
        }
        return Result(outAnime, outSeps)
    }

    /**
     * Anime in display order with tier labels as displayed. Callers that serialise a list for the
     * user or for an AI prompt use this instead of trusting the stored labels.
     */
    fun animeAsDisplayed(anime: List<AnimeItem>, separators: List<TierSeparator>): List<AnimeItem> =
        if (separators.isEmpty()) anime.sortedBy { it.position } else normalize(anime, separators).anime
}
