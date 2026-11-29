package com.example.animelist

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface AnimeDao {

    @Query("SELECT * FROM anime_items WHERE listType = :type ORDER BY position ASC")
    fun observeByType(type: String): Flow<List<AnimeItem>>

    @Query("SELECT * FROM anime_items WHERE listType = :type ORDER BY position ASC")
    suspend fun getByType(type: String): List<AnimeItem>

    @Query("SELECT COALESCE(MAX(position), 0) FROM anime_items WHERE listType = :type")
    suspend fun getMaxPosition(type: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(item: AnimeItem): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(items: List<AnimeItem>)

    @Delete
    suspend fun delete(item: AnimeItem)

    @Update
    suspend fun update(item: AnimeItem)

    @Query("UPDATE anime_items SET position = position + 1 WHERE listType = :type AND position >= :fromPosition")
    suspend fun shiftPositionsUp(type: String, fromPosition: Int)

    @Query("UPDATE anime_items SET position = position - 1 WHERE listType = :type AND position > :deletedPosition")
    suspend fun shiftPositionsDown(type: String, deletedPosition: Int)

    @Query("UPDATE anime_items SET position = :newPosition WHERE id = :id")
    suspend fun updatePosition(id: Long, newPosition: Int)

    @Query("UPDATE anime_items SET title = :title WHERE id = :id")
    suspend fun updateTitle(id: Long, title: String)

    @Query("SELECT * FROM anime_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): AnimeItem?

    @Query("UPDATE anime_items SET backdropUrl = :url WHERE id = :id")
    suspend fun updateBackdropUrl(id: Long, url: String?)

    @Query("UPDATE anime_items SET localImagePath = :path WHERE id = :id")
    suspend fun updateLocalImagePath(id: Long, path: String?)

    @Query("UPDATE anime_items SET isOngoing = :isOngoing WHERE id = :id")
    suspend fun updateOngoingStatus(id: Long, isOngoing: Boolean?)

    @Query("UPDATE anime_items SET malId = :malId, backdropUrl = NULL, localImagePath = NULL WHERE id = :id")
    suspend fun updateMalId(id: Long, malId: Int?)

    @Query("UPDATE anime_items SET imageOffsetX = :offsetX, imageOffsetY = :offsetY WHERE id = :id")
    suspend fun updateImageOffset(id: Long, offsetX: Float, offsetY: Float)

    /** Updates episode-related fields for a watchlist item. */
    @Query("""UPDATE anime_items
              SET isOngoing = :isOngoing,
                  episodesAired = :episodesAired,
                  totalEpisodes = :totalEpisodes,
                  episodeDuration = :episodeDuration
              WHERE id = :id""")
    suspend fun updateEpisodeInfo(
        id: Long,
        isOngoing: Boolean?,
        episodesAired: Int?,
        totalEpisodes: Int?,
        episodeDuration: Int?
    )

    /** Updates title fields populated from search. */
    @Query("UPDATE anime_items SET titleEn = :titleEn, titleJp = :titleJp WHERE id = :id")
    suspend fun updateTitles(id: Long, titleEn: String?, titleJp: String?)

    @Query("UPDATE anime_items SET tierLabel = :tierLabel WHERE id = :id")
    suspend fun updateTierLabel(id: Long, tierLabel: String?)

    @Query("UPDATE anime_items SET malScore = :malScore WHERE id = :id")
    suspend fun updateMalScore(id: Long, malScore: Double?)

    @Query("UPDATE anime_items SET isVisibleToAi = :isVisibleToAi WHERE id = :id")
    suspend fun updateAiVisibility(id: Long, isVisibleToAi: Boolean)

    @Query("UPDATE anime_items SET enjoymentRating = :rating WHERE id = :id")
    suspend fun updateEnjoymentRating(id: Long, rating: Int?)

    @Query("UPDATE anime_items SET opinionNote = :note WHERE id = :id")
    suspend fun updateOpinionNote(id: Long, note: String?)

    @Transaction
    suspend fun updateAiVisibility(updates: List<Pair<Long, Boolean>>) {
        updates.forEach { (id, visible) -> updateAiVisibility(id, visible) }
    }

    // ── Shared position space ─────────────────────────────────────────────────
    // Anime rows and tier separators are numbered in ONE position sequence but stored in two
    // tables. Every insert/delete therefore has to shift both tables, otherwise an anime ends up
    // on the same number as a separator and silently changes tier on the next edit.

    @Query("UPDATE tier_separators SET position = position + 1 WHERE listType = :type AND position >= :fromPosition")
    suspend fun shiftSeparatorsUp(type: String, fromPosition: Int)

    @Query("UPDATE tier_separators SET position = position - 1 WHERE listType = :type AND position > :deletedPosition")
    suspend fun shiftSeparatorsDown(type: String, deletedPosition: Int)

    /** Highest position used by either an anime row or a separator of this list. */
    @Query("""SELECT MAX(
                COALESCE((SELECT MAX(position) FROM anime_items    WHERE listType = :type), 0),
                COALESCE((SELECT MAX(position) FROM tier_separators WHERE listType = :type), 0))""")
    suspend fun getMaxCombinedPosition(type: String): Int

    /** 1-based rank among anime only (separators excluded) of the row stored at [position]. */
    @Query("SELECT COUNT(*) FROM anime_items WHERE listType = :type AND position <= :position")
    suspend fun countAnimeUpTo(type: String, position: Int): Int

    @Query("SELECT * FROM tier_separators WHERE id = :id LIMIT 1")
    suspend fun getSeparatorById(id: Long): TierSeparator?

    @Query("DELETE FROM tier_separators WHERE id = :id")
    suspend fun deleteSeparatorById(id: Long)

    @Query("UPDATE tier_separators SET position = :position WHERE id = :id")
    suspend fun updateSeparatorPosition(id: Long, position: Int)

    @Query("UPDATE anime_items SET position = :position, tierLabel = :tierLabel WHERE id = :id")
    suspend fun updatePositionAndTier(id: Long, position: Int, tierLabel: String?)

    @Transaction
    suspend fun addAnimeAtomic(type: String, item: AnimeItem, fromPosition: Int): Long {
        shiftPositionsUp(type, fromPosition)
        shiftSeparatorsUp(type, fromPosition)
        return insert(item)
    }

    @Transaction
    suspend fun deleteAndShiftDown(item: AnimeItem) {
        delete(item)
        shiftPositionsDown(item.listType.name, item.position)
        shiftSeparatorsDown(item.listType.name, item.position)
    }

    /** Removes a separator and closes the gap it leaves. Returns the removed row, if any. */
    @Transaction
    suspend fun deleteSeparatorAndShiftDown(id: Long): TierSeparator? {
        val sep = getSeparatorById(id) ?: return null
        deleteSeparatorById(id)
        shiftPositionsDown(sep.listType.name, sep.position)
        shiftSeparatorsDown(sep.listType.name, sep.position)
        return sep
    }

    /** Writes the result of [TierOrder.normalize] in one transaction. */
    @Transaction
    suspend fun applyTierOrder(anime: List<AnimeItem>, separators: List<TierSeparator>) {
        anime.forEach { updatePositionAndTier(it.id, it.position, it.tierLabel) }
        separators.forEach { updateSeparatorPosition(it.id, it.position) }
    }

    @Transaction
    suspend fun updatePositions(updates: List<Pair<Long, Int>>) {
        updates.forEach { (id, pos) -> updatePosition(id, pos) }
    }

    @Query("DELETE FROM anime_items WHERE listType = :type")
    suspend fun deleteByType(type: String)

    @Transaction
    suspend fun replaceAll(items: List<AnimeItem>) {
        ListType.entries.forEach { deleteByType(it.name) }
        if (items.isNotEmpty()) insertAll(items)
    }
}
