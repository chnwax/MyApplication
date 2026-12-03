package com.example.animelist

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    /**
     * Serialises structural edits (insert / delete / reorder / repair) of the shared position
     * space. Never held across a network call.
     */
    private val structureMutex = Mutex()

    /**
     * One backdrop sweep at a time. Startup, every add, delete and reorder each start a sweep;
     * run concurrently they downloaded the same item twice into the same `<id>.jpg` and doubled
     * the request rate against Tenrai's ~5 req/s limit.
     */
    private val backdropMutex = Mutex()

    /** Lists whose rows interleave with tier separators. */
    private val tieredTypes = listOf(ListType.GENERAL, ListType.ROMANCE, ListType.MANGA)

    /**
     * Renumbers a tiered list in its current display order and re-derives tier labels from the
     * separators. Idempotent and cheap (no writes when nothing changed); repairs position ties
     * left behind by older builds, which shifted only the anime table on insert/delete.
     */
    suspend fun repairTierOrder(type: ListType) = structureMutex.withLock { repairTierOrderLocked(type) }

    suspend fun repairAllTierLists() = tieredTypes.forEach { repairTierOrder(it) }

    private suspend fun repairTierOrderLocked(type: ListType) {
        if (type !in tieredTypes) return
        val anime = dao.getByType(type.name)
        val seps  = sepDao.getByType(type.name)
        val fixed = TierOrder.normalize(anime, seps)
        val changedAnime = fixed.changedAnime(anime)
        val changedSeps  = fixed.changedSeparators(seps)
        if (changedAnime.isNotEmpty() || changedSeps.isNotEmpty()) {
            dao.applyTierOrder(changedAnime, changedSeps)
        }
    }

    /** True when the row at [position] is among the first [limit] anime (separators excluded). */
    private suspend fun isWithinTop(type: ListType, position: Int, limit: Int): Boolean =
        dao.countAnimeUpTo(type.name, position) <= limit

    /** Right endpoint for the medium: manga MAL ids live in their own namespace. */
    private suspend fun backdropUrlFor(type: ListType, malId: Int?, title: String): String? = when {
        type.isMangaMedium && malId != null -> jikan.fetchMangaBackdropUrlById(malId)
        type.isMangaMedium                  -> jikan.fetchMangaBackdropUrl(title)
        malId != null                       -> jikan.fetchBackdropUrlById(malId)
        else                                -> jikan.fetchBackdropUrl(title)
    }

    private suspend fun downloadBackdrop(id: Long, url: String) {
        val destFile = backdropsDir.resolve("${id}.jpg")
        if (jikan.downloadImageToFile(url, destFile)) {
            dao.updateLocalImagePath(id, destFile.absolutePath)
        }
    }

    fun observeGeneral():  Flow<List<AnimeItem>> = dao.observeByType(ListType.GENERAL.name)
    fun observeRomance():  Flow<List<AnimeItem>> = dao.observeByType(ListType.ROMANCE.name)
    fun observeWatchlist():Flow<List<AnimeItem>> = dao.observeByType(ListType.WATCHLIST.name)
    fun observeManga():    Flow<List<AnimeItem>> = dao.observeByType(ListType.MANGA.name)
    fun observeReadlist(): Flow<List<AnimeItem>> = dao.observeByType(ListType.READLIST.name)
    fun observeGeneralSeparators():  Flow<List<TierSeparator>> = sepDao.observeByType(ListType.GENERAL.name)
    fun observeRomanceSeparators():  Flow<List<TierSeparator>> = sepDao.observeByType(ListType.ROMANCE.name)
    fun observeMangaSeparators():    Flow<List<TierSeparator>> = sepDao.observeByType(ListType.MANGA.name)

    suspend fun addSeparator(type: ListType, label: String): Long = structureMutex.withLock {
        val nextPos = dao.getMaxCombinedPosition(type.name) + 1
        sepDao.insert(TierSeparator(id = 0, listType = type, position = nextPos, label = label))
    }

    /** Returns the removed separator's label (for the history log), or null if it was gone. */
    suspend fun removeSeparator(id: Long): String? = structureMutex.withLock {
        val removed = dao.deleteSeparatorAndShiftDown(id) ?: return@withLock null
        // Rows of the removed tier now belong to the tier above — keep their stored label honest.
        repairTierOrderLocked(removed.listType)
        removed.label
    }

    suspend fun addAnime(type: ListType, title: String, position: Int): Long = structureMutex.withLock {
        val maxPos    = dao.getMaxCombinedPosition(type.name)
        val insertPos = position.coerceIn(1, maxPos + 1)
        val id = dao.addAnimeAtomic(
            type.name,
            AnimeItem(
                id = 0,
                title = title,
                position = insertPos,
                listType = type,
                opinionNote = OpinionNotes.find(type, title),
            ),
            insertPos
        )
        repairTierOrderLocked(type)
        id
    }

    suspend fun removeAnime(type: ListType, id: Long) {
        val target = structureMutex.withLock {
            val target = dao.getById(id)?.takeIf { it.listType == type } ?: return
            dao.deleteAndShiftDown(target)
            target
        }
        deleteLocalImage(target)
    }

    suspend fun reorderList(
        type: ListType,
        anime: List<AnimeItem>,
        separators: List<TierSeparator>
    ) = structureMutex.withLock {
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

    /** Appends the new titles and returns how many were actually added (duplicates skipped). */
    suspend fun importFromText(type: ListType, text: String): Int = structureMutex.withLock {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return@withLock 0
        val existingTitles = dao.getByType(type.name).map { it.title.trim().lowercase() }.toHashSet()
        // distinctBy: the same title pasted twice must not become two rows either.
        val newLines = lines.filter { it.lowercase() !in existingTitles }.distinctBy { it.lowercase() }
        if (newLines.isEmpty()) return@withLock 0
        // After the last row of either kind, so imports land in the bottom tier, not on a
        // separator's number.
        val nextPos = dao.getMaxCombinedPosition(type.name) + 1
        dao.insertAll(newLines.mapIndexed { i, line ->
            AnimeItem(
                id = 0,
                title = line,
                position = nextPos + i,
                listType = type,
                opinionNote = OpinionNotes.find(type, line),
            )
        })
        repairTierOrderLocked(type)
        newLines.size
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
        // Airing status and the aired count were never set here, so a show still airing landed on
        // the watchlist with no "▶ 7/12" badge — it read as finished until a manual status refresh.
        // Anime only: the readlist badge would otherwise read "▶ ?/N" for a manga still publishing.
        val isOngoing = if (result.isManga) null else airingStatus(result.status)
        val episodesAired = if (isOngoing == true) {
            jikan.fetchEpisodesAiredCount(result.malId)
        } else null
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
            malScore = result.score,
            isOngoing = isOngoing,
            episodesAired = episodesAired,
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
            downloadBackdrop(id, url)
        }
        return id
    }

    /** Search status text → airing flag (true / false / unknown). */
    private fun airingStatus(status: String): Boolean? = when {
        status.contains("Airing", ignoreCase = true) &&
            !status.contains("Finished", ignoreCase = true) -> true
        status.contains("Finished", ignoreCase = true)      -> false
        status.contains("Not yet", ignoreCase = true)       -> false
        else -> null
    }

    suspend fun removeFromWatchlist(id: Long) = removeAnime(ListType.WATCHLIST, id)

    /**
     * Undo of [removeAnime]. The delete closed the gap in both tables, so re-inserting at the old
     * position (shifting both tables again) restores the exact previous layout.
     */
    suspend fun reAddItem(item: AnimeItem) = structureMutex.withLock {
        dao.addAnimeAtomic(
            item.listType.name,
            item.copy(id = 0),
            item.position
        )
        repairTierOrderLocked(item.listType)
    }

    // ── Backdrop fetching ─────────────────────────────────────────────────────

    /**
     * Downloads artwork for the first [limit] anime of the list. "First" is by rank, not by raw
     * position: separators occupy position numbers too, so `position <= limit` used to skip the
     * last few hero rows of any list with tier dividers in its top section.
     */
    suspend fun fetchMissingBackdrops(type: ListType, limit: Int = BACKDROP_LIMIT) = backdropMutex.withLock {
        val missing = dao.getByType(type.name)
            .take(limit)
            .filter { it.localImagePath == null || !java.io.File(it.localImagePath).exists() }
        if (missing.isEmpty()) return@withLock

        missing.chunked(2).forEachIndexed { batchIndex, batch ->
            // Batch fires 2 fetches concurrently, so gap = 2× the single-call spacing.
            if (batchIndex > 0) delay(2 * TENRAI_REQUEST_SPACING_MS)
            coroutineScope {
                batch.map { item ->
                    async {
                        try {
                            withTimeout(30_000L) {
                                val url: String? = item.backdropUrl
                                    ?: backdropUrlFor(type, item.malId, item.title).also { fetched ->
                                        dao.updateBackdropUrl(item.id, fetched)
                                    }
                                if (url != null) downloadBackdrop(item.id, url)
                            }
                        } catch (_: TimeoutCancellationException) { }
                    }
                }.awaitAll()
            }
        }
    }

    suspend fun updateMalId(item: AnimeItem, malId: Int?, backdropLimit: Int = BACKDROP_LIMIT) {
        deleteLocalImage(item)
        dao.updateMalId(item.id, malId)
        val current = dao.getById(item.id) ?: return
        if (isWithinTop(current.listType, current.position, backdropLimit)) {
            val url = backdropUrlFor(current.listType, malId, current.title)
            dao.updateBackdropUrl(item.id, url)
            if (url != null) downloadBackdrop(item.id, url)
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

    /**
     * Removes the auto-fetched `<id>.jpg` and, when the user picked a cover by hand, that file too
     * (it lives at `filesDir/backdrop_<id>_<ts>.jpg` and used to be orphaned forever). Only files
     * inside the app's own storage are touched.
     */
    private fun deleteLocalImage(item: AnimeItem) {
        backdropsDir.resolve("${item.id}.jpg").takeIf { it.exists() }?.delete()
        item.localImagePath?.let { java.io.File(it) }
            ?.takeIf { it.exists() && it.canonicalPath.startsWith(context.filesDir.canonicalPath) }
            ?.delete()
    }

    suspend fun updateLocalImagePath(id: Long, path: String) {
        dao.updateLocalImagePath(id, path)
    }

    suspend fun updateTierLabel(id: Long, tierLabel: String?) {
        dao.updateTierLabel(id, tierLabel)
    }

    suspend fun updateEnjoymentRating(id: Long, rating: Int?) {
        require(EnjoymentRating.isValid(rating)) { "Enjoyment rating must be 1..10" }
        dao.updateEnjoymentRating(id, rating)
    }

    suspend fun updateOpinionNote(id: Long, note: String?) {
        dao.updateOpinionNote(id, OpinionNotes.normalized(note))
    }

    /**
     * Adds to GENERAL or ROMANCE list from a search result — pre-fills malId, titles,
     * episode info, and fetches a backdrop image.
     */
    suspend fun addAnimeFromSearch(
        type: ListType,
        result: AnimeSearchResult,
        backdropLimit: Int,
        insertAt: Int? = null,
        enjoymentRating: Int? = null,
    ): Long {
        require(EnjoymentRating.isValid(enjoymentRating)) { "Enjoyment rating must be 1..10" }

        val isOngoing: Boolean? = airingStatus(result.status)
        // Manga MAL ids live in a different namespace than anime ids — the anime
        // episode endpoint would return another title's data for the same number.
        val episodesAired: Int? = if (isOngoing == true && !result.isManga) {
            jikan.fetchEpisodesAiredCount(result.malId)
        } else null

        val (id, insertPos) = structureMutex.withLock {
            // Computed under the lock: positions may have moved while the episode lookup ran.
            val endPos    = dao.getMaxCombinedPosition(type.name) + 1
            val insertPos = insertAt?.coerceIn(1, endPos) ?: endPos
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
                episodesAired = episodesAired,
                enjoymentRating = enjoymentRating,
                opinionNote = OpinionNotes.find(type, result.titleEn.ifBlank { result.titleJp }),
            )
            // Shifts both anime and separators at/after insertPos, so the new row lands exactly
            // where the user asked and nothing else changes tier.
            val newId = dao.addAnimeAtomic(type.name, item, insertPos)
            // A row inserted under a separator belongs to that tier — record it now instead of
            // leaving tierLabel null until the next drag (the AI prompt and "copy all" read it).
            repairTierOrderLocked(type)
            newId to (dao.getById(newId)?.position ?: insertPos)
        }
        if (isWithinTop(type, insertPos, backdropLimit)) {
            delay(TENRAI_REQUEST_SPACING_MS)
            val url = if (result.isManga) jikan.fetchMangaBackdropUrlById(result.malId)
                      else jikan.fetchBackdropUrlById(result.malId)
            if (url != null) {
                dao.updateBackdropUrl(id, url)
                downloadBackdrop(id, url)
            }
        }
        return id
    }
}
