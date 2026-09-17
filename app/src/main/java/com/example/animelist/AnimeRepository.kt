package com.example.animelist

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AnimeRepository @Inject constructor(
    private val dao: AnimeDao,
    private val sepDao: TierSeparatorDao,
    @ApplicationContext private val context: Context,
    private val jikan: JikanService
) {

    companion object {
        // Single source of truth — AnimeAdapter.TOP_LIMIT_DEFAULT references this.
        const val BACKDROP_LIMIT = 10
    }

    private val backdropsDir: java.io.File by lazy {
        context.filesDir.resolve("backdrops").also { it.mkdirs() }
    }

    fun observeGeneral():  Flow<List<AnimeItem>> = dao.observeByType(ListType.GENERAL.name)
    fun observeRomance():  Flow<List<AnimeItem>> = dao.observeByType(ListType.ROMANCE.name)
    fun observeWatchlist():Flow<List<AnimeItem>> = dao.observeByType(ListType.WATCHLIST.name)
    fun observeManga():    Flow<List<AnimeItem>> = dao.observeByType(ListType.MANGA.name)
    fun observeReadlist(): Flow<List<AnimeItem>> = dao.observeByType(ListType.READLIST.name)
    fun observeGeneralSeparators():  Flow<List<TierSeparator>> = sepDao.observeByType(ListType.GENERAL.name)
    fun observeRomanceSeparators():  Flow<List<TierSeparator>> = sepDao.observeByType(ListType.ROMANCE.name)
    fun observeMangaSeparators():    Flow<List<TierSeparator>> = sepDao.observeByType(ListType.MANGA.name)

    suspend fun addSeparator(type: ListType, label: String): Long {
        val animeMax = dao.getMaxPosition(type.name)
        val sepMax   = sepDao.getMaxPosition(type.name)
        val nextPos  = maxOf(animeMax, sepMax) + 1
        return sepDao.insert(TierSeparator(id = 0, listType = type, position = nextPos, label = label))
    }

    suspend fun removeSeparator(id: Long) {
        sepDao.deleteById(id)
    }

    suspend fun addAnime(type: ListType, title: String, position: Int): Long {
        val maxPos    = dao.getMaxPosition(type.name)
        val insertPos = position.coerceIn(1, maxPos + 1)
        return dao.addAnimeAtomic(
            type.name,
            AnimeItem(id = 0, title = title, position = insertPos, listType = type),
            insertPos
        )
    }

    suspend fun removeAnime(type: ListType, id: Long) {
        val target = dao.getByType(type.name).firstOrNull { it.id == id } ?: return
        dao.deleteAndShiftDown(target)
        deleteLocalImage(target.id)
    }

    suspend fun reorderList(
        type: ListType,
        anime: List<AnimeItem>,
        separators: List<TierSeparator>
    ) {
        val currentAnime = dao.getByType(type.name).associateBy { it.id }
        val animeUpdates = anime.mapIndexedNotNull { _, item ->
            if (currentAnime[item.id]?.position != item.position) item.id to item.position else null
        }
        if (animeUpdates.isNotEmpty()) dao.updatePositions(animeUpdates)
        for (item in anime) {
            val prev = currentAnime[item.id] ?: continue
            if (prev.tierLabel != item.tierLabel) dao.updateTierLabel(item.id, item.tierLabel)
        }
        val currentSeps = sepDao.getByType(type.name).associateBy { it.id }
        for (sep in separators) {
            if (currentSeps[sep.id]?.position != sep.position) {
                sepDao.updatePosition(sep.id, sep.position)
            }
        }
    }

    suspend fun importFromText(type: ListType, text: String) {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return
        val existingTitles = dao.getByType(type.name).map { it.title.trim().lowercase() }.toHashSet()
        val newLines = lines.filter { it.lowercase() !in existingTitles }
        if (newLines.isEmpty()) return
        val nextPos = dao.getMaxPosition(type.name) + 1
        dao.insertAll(newLines.mapIndexed { i, line ->
            AnimeItem(id = 0, title = line, position = nextPos + i, listType = type)
        })
    }

    suspend fun updateMalScore(id: Long, score: Double) = dao.updateMalScore(id, score)

    suspend fun updateAiVisibility(updates: List<Pair<Long, Boolean>>) =
        dao.updateAiVisibility(updates)

    suspend fun addToWatchlist(title: String): Long {
        val nextPos = dao.getMaxPosition(ListType.WATCHLIST.name) + 1
        return dao.insert(
            AnimeItem(id = 0, title = title, position = nextPos, listType = ListType.WATCHLIST)
        )
    }

    /**
     * Adds an anime from a search result — populates malId, titles, episode info,
     * and kicks off a backdrop download.
     */
    suspend fun addToWatchlistFromSearch(result: AnimeSearchResult): Long =
        addToFlatListFromSearch(ListType.WATCHLIST, result)

    /**
     * Appends to one of the flat, un-tiered lists (watchlist / readlist). Unlike
     * [addAnimeFromSearch] the backdrop is always fetched, because these lists show artwork on
     * every row rather than only on the top N.
     */
    suspend fun addToFlatListFromSearch(type: ListType, result: AnimeSearchResult): Long {
        val nextPos = dao.getMaxPosition(type.name) + 1
        val item = AnimeItem(
            id = 0,
            title = result.titleEn.ifBlank { result.titleJp },
            position = nextPos,
            listType = type,
            malId = result.malId,
            titleEn = result.titleEn.ifBlank { null },
            titleJp = result.titleJp.ifBlank { null },
            totalEpisodes = result.episodes,
            episodeDuration = result.durationMin,
            malScore = result.score
        )
        val id = dao.insert(item)
        // The search that produced `result` landed a moment ago; firing the backdrop lookup
        // immediately trips Tenrai's rate limit and the row ends up with no artwork at all.
        delay(TENRAI_REQUEST_SPACING_MS)
        // Falls back to the cover the search already handed us, so a throttled or missing banner
        // still leaves the row — and the ambient backdrop behind the list — with an image.
        val url = (if (type.isMangaMedium) jikan.fetchMangaBackdropUrlById(result.malId)
                   else jikan.fetchBackdropUrlById(result.malId))
            ?: result.imageUrl
        if (url != null) {
            dao.updateBackdropUrl(id, url)
            val destFile = backdropsDir.resolve("${id}.jpg")
            if (jikan.downloadImageToFile(url, destFile)) {
                dao.updateLocalImagePath(id, destFile.absolutePath)
            }
        }
        return id
    }

    suspend fun removeFromWatchlist(id: Long) = removeAnime(ListType.WATCHLIST, id)

    suspend fun reAddItem(item: AnimeItem) {
        dao.addAnimeAtomic(
            item.listType.name,
            item.copy(id = 0),
            item.position
        )
    }

    // ── Backdrop fetching ─────────────────────────────────────────────────────

    suspend fun fetchMissingBackdrops(type: ListType, limit: Int = BACKDROP_LIMIT) {
        val missing = dao.getTopNWithoutBackdrop(type.name, limit)
            .filter { it.localImagePath == null || !java.io.File(it.localImagePath).exists() }
        if (missing.isEmpty()) return

        missing.chunked(2).forEachIndexed { batchIndex, batch ->
            // Batch fires 2 fetches concurrently, so gap = 2× the single-call spacing.
            if (batchIndex > 0) delay(2 * TENRAI_REQUEST_SPACING_MS)
            coroutineScope {
                batch.map { item ->
                    async {
                        try {
                            withTimeout(30_000L) {
                                val url: String? = if (item.backdropUrl != null) {
                                    item.backdropUrl
                                } else {
                                    val fetched = when {
                                        item.malId == null -> jikan.fetchBackdropUrl(item.title)
                                        type.isMangaMedium ->
                                            jikan.fetchMangaBackdropUrlById(item.malId)
                                        else -> jikan.fetchBackdropUrlById(item.malId)
                                    }
                                    dao.updateBackdropUrl(item.id, fetched)
                                    fetched
                                }
                                if (url != null) {
                                    val destFile = backdropsDir.resolve("${item.id}.jpg")
                                    val ok = jikan.downloadImageToFile(url, destFile)
                                    if (ok) dao.updateLocalImagePath(item.id, destFile.absolutePath)
                                }
                            }
                        } catch (_: TimeoutCancellationException) { }
                    }
                }.awaitAll()
            }
        }
    }

    suspend fun updateMalId(item: AnimeItem, malId: Int?, backdropLimit: Int = BACKDROP_LIMIT) {
        deleteLocalImage(item.id)
        dao.updateMalId(item.id, malId)
        if (item.position <= backdropLimit) {
            val url = if (malId != null) {
                jikan.fetchBackdropUrlById(malId)
            } else {
                jikan.fetchBackdropUrl(item.title)
            }
            dao.updateBackdropUrl(item.id, url)
            if (url != null) {
                val destFile = backdropsDir.resolve("${item.id}.jpg")
                val ok = jikan.downloadImageToFile(url, destFile)
                if (ok) dao.updateLocalImagePath(item.id, destFile.absolutePath)
            }
        }
    }

    suspend fun updateImageOffset(id: Long, offsetX: Float, offsetY: Float) {
        dao.updateImageOffset(id, offsetX, offsetY)
    }

    suspend fun renameAnime(id: Long, newTitle: String) {
        dao.updateTitle(id, newTitle)
    }

    suspend fun getTitle(id: Long): String = dao.getById(id)?.title ?: "?"

    suspend fun refreshBackdropsAfterReorder(type: ListType) = fetchMissingBackdrops(type)

    /**
     * For each watchlist item, fetches:
     *  - airing status
     *  - total/aired episode count
     *  - duration per episode
     *  - follows sequel chain to sum all seasons
     *
     * Spaces calls by TENRAI_REQUEST_SPACING_MS to respect Tenrai's ~5 req/s limit.
     */
    suspend fun refreshWatchlistOngoingStatus(onProgress: ((Int, Int) -> Unit)? = null) {
        val items = dao.getByType(ListType.WATCHLIST.name)
        if (items.isEmpty()) return
        val total = items.size
        items.forEachIndexed { idx, item ->
            onProgress?.invoke(idx + 1, total)
            val malId = item.malId
            if (malId != null) {
                val (eps, dur, airing) = jikan.fetchEpisodeInfo(malId)
                // If this season finished, walk sequels to find the currently airing one.
                val ongoingSeasonId: Int? = if (airing) malId else run {
                    delay(TENRAI_REQUEST_SPACING_MS)
                    jikan.fetchChainOngoingSeasonId(malId)
                }
                val effectiveAiring = ongoingSeasonId != null
                // Only update if we got real data — never wipe existing episode info on API failure
                if (eps != null || dur != null) {
                    // For ongoing anime fetch episode counts from the AIRING season, not the base entry.
                    val (ongoingEps, _, _) = if (effectiveAiring && ongoingSeasonId != malId) {
                        delay(TENRAI_REQUEST_SPACING_MS)
                        jikan.fetchEpisodeInfo(ongoingSeasonId!!)
                    } else Triple(eps, dur, airing)

                    val actualAired: Int? = if (effectiveAiring) {
                        delay(TENRAI_REQUEST_SPACING_MS)
                        jikan.fetchEpisodesAiredCount(ongoingSeasonId!!)
                    } else null

                    dao.updateEpisodeInfo(
                        id              = item.id,
                        isOngoing       = effectiveAiring,
                        episodesAired   = actualAired,
                        totalEpisodes   = ongoingEps ?: eps ?: item.totalEpisodes,
                        episodeDuration = dur ?: item.episodeDuration
                    )
                } else if (effectiveAiring) {
                    // Main endpoint failed but anime is ongoing — still fetch aired count
                    delay(TENRAI_REQUEST_SPACING_MS)
                    val actualAired = jikan.fetchEpisodesAiredCount(ongoingSeasonId!!)
                    dao.updateEpisodeInfo(
                        id              = item.id,
                        isOngoing       = true,
                        episodesAired   = actualAired ?: item.episodesAired,
                        totalEpisodes   = item.totalEpisodes,
                        episodeDuration = item.episodeDuration
                    )
                }
                // else: API failed entirely and not ongoing — keep existing data untouched
            } else {
                val (airing, eps) = jikan.fetchOngoingInfo(item.title, null)
                if (airing != null && (eps != null || airing == false)) {
                    dao.updateEpisodeInfo(
                        id              = item.id,
                        isOngoing       = airing,
                        episodesAired   = null,   // can't get real aired count without malId
                        totalEpisodes   = eps ?: item.totalEpisodes,
                        episodeDuration = item.episodeDuration
                    )
                }
            }
            if (idx < total - 1) delay(TENRAI_REQUEST_SPACING_MS)
        }
    }

    /**
     * Fetches MAL scores for all watchlist anime that have a malId,
     * then saves them to the database. Items without malId are skipped.
     */
    suspend fun refreshWatchlistScores(onProgress: ((Int, Int) -> Unit)? = null) {
        val items = dao.getByType(ListType.WATCHLIST.name).filter { it.malId != null }
        if (items.isEmpty()) return
        val total = items.size
        items.forEachIndexed { idx, item ->
            onProgress?.invoke(idx + 1, total)
            val score = jikan.fetchScoreById(item.malId!!)
            if (score != null) {
                dao.updateMalScore(item.id, score)
            }
            if (idx < total - 1) delay(TENRAI_REQUEST_SPACING_MS)
        }
    }

    /**
     * Fetches episode data for all GENERAL + ROMANCE items (via sequel chains),
     * so that total watch time can be calculated from the tier lists.
     */
    suspend fun refreshAllListsTotalTime(onProgress: ((Int, Int) -> Unit)? = null) {
        val items = (dao.getByType(ListType.GENERAL.name) + dao.getByType(ListType.ROMANCE.name))
            .filter { it.malId != null }
        val total = items.size
        if (total == 0) return
        items.forEachIndexed { idx, item ->
            onProgress?.invoke(idx + 1, total)
            val malId = item.malId ?: return@forEachIndexed
            try {
                val (totalEps, dur) = jikan.fetchAllSeasonsEpisodeInfo(malId)
                // Only persist when we got real data
                if (totalEps > 0 || dur != null) {
                    dao.updateEpisodeInfo(
                        id              = item.id,
                        isOngoing       = item.isOngoing,
                        episodesAired   = item.episodesAired,
                        totalEpisodes   = if (totalEps > 0) totalEps else item.totalEpisodes,
                        episodeDuration = dur ?: item.episodeDuration
                    )
                }
            } catch (_: Exception) {}
            delay(TENRAI_REQUEST_SPACING_MS)
        }
    }

    /**
     * Refreshes total episode counts by following sequel chains.
     * More expensive (multiple API calls per item) — run on demand.
     */
    suspend fun refreshWatchlistTotalTime() {
        val items = dao.getByType(ListType.WATCHLIST.name).filter { it.malId != null }
        if (items.isEmpty()) return
        items.forEach { item ->
            val malId = item.malId ?: return@forEach
            try {
                val (totalEps, dur) = jikan.fetchAllSeasonsEpisodeInfo(malId)
                if (totalEps > 0 || dur != null) {
                    dao.updateEpisodeInfo(
                        id              = item.id,
                        isOngoing       = item.isOngoing,
                        episodesAired   = item.episodesAired,
                        totalEpisodes   = if (totalEps > 0) totalEps else item.totalEpisodes,
                        episodeDuration = dur ?: item.episodeDuration
                    )
                }
            } catch (_: Exception) {}
            delay(TENRAI_REQUEST_SPACING_MS)
        }
    }

    private fun deleteLocalImage(id: Long) {
        backdropsDir.resolve("${id}.jpg").takeIf { it.exists() }?.delete()
    }

    suspend fun updateLocalImagePath(id: Long, path: String) {
        dao.updateLocalImagePath(id, path)
    }

    suspend fun updateTierLabel(id: Long, tierLabel: String?) {
        dao.updateTierLabel(id, tierLabel)
    }

    /**
     * Adds to GENERAL or ROMANCE list from a search result — pre-fills malId, titles,
     * episode info, and fetches a backdrop image.
     */
    suspend fun addAnimeFromSearch(type: ListType, result: AnimeSearchResult, backdropLimit: Int, insertAt: Int? = null): Long {
        val maxPos    = dao.getMaxPosition(type.name) + 1
        val insertPos = if (insertAt != null) insertAt.coerceIn(1, maxPos) else maxPos

        val isOngoing: Boolean? = when {
            result.status.contains("Airing", ignoreCase = true) &&
            !result.status.contains("Finished", ignoreCase = true) -> true
            result.status.contains("Finished", ignoreCase = true)  -> false
            result.status.contains("Not yet", ignoreCase = true)   -> false
            else -> null
        }
        // Manga MAL ids live in a different namespace than anime ids — the anime
        // episode endpoint would return another title's data for the same number.
        val episodesAired: Int? = if (isOngoing == true && !result.isManga) {
            jikan.fetchEpisodesAiredCount(result.malId)
        } else null

        val item = AnimeItem(
            id = 0,
            title = result.titleEn.ifBlank { result.titleJp },
            position = insertPos,
            listType = type,
            malId = result.malId,
            titleEn = result.titleEn.ifBlank { null },
            titleJp = result.titleJp.ifBlank { null },
            totalEpisodes = result.episodes,
            episodeDuration = result.durationMin,
            isOngoing = isOngoing,
            episodesAired = episodesAired
        )
        // Shift existing items down if inserting at a specific position
        val id = if (insertAt != null && insertPos < maxPos) {
            dao.addAnimeAtomic(type.name, item, insertPos)
        } else {
            dao.insert(item)
        }
        if (insertPos <= backdropLimit) {
            delay(TENRAI_REQUEST_SPACING_MS)
            val url = if (result.isManga) jikan.fetchMangaBackdropUrlById(result.malId)
                      else jikan.fetchBackdropUrlById(result.malId)
            if (url != null) {
                dao.updateBackdropUrl(id, url)
                val destFile = backdropsDir.resolve("${id}.jpg")
                if (jikan.downloadImageToFile(url, destFile)) {
                    dao.updateLocalImagePath(id, destFile.absolutePath)
                }
            }
        }
        return id
    }
}
