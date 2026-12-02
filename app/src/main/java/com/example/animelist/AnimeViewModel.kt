@file:OptIn(kotlinx.coroutines.FlowPreview::class)
package com.example.animelist

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class AnimeViewModel @Inject constructor(
    application: Application,
    private val repo: AnimeRepository,
    private val jikan: JikanService,
    private val dao: AnimeDao,
    private val sepDao: TierSeparatorDao,
    private val backupRepo: BackupRepository
) : AndroidViewModel(application) {

    private var undoBuffer: Pair<ListType, AnimeItem>? = null

    // Debounced auto-backup: emit a signal, single collector flushes after 2s quiet
    private val backupTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val generalList: LiveData<List<AnimeItem>> =
        repo.observeGeneral().asLiveData(Dispatchers.IO)
    val romanceList: LiveData<List<AnimeItem>> =
        repo.observeRomance().asLiveData(Dispatchers.IO)
    val watchlist: LiveData<List<AnimeItem>> =
        repo.observeWatchlist().asLiveData(Dispatchers.IO)
    val mangaList: LiveData<List<AnimeItem>> =
        repo.observeManga().asLiveData(Dispatchers.IO)
    /** Manga counterpart of [watchlist] — the "to read" side of the watchlist tab flip. */
    val readlist: LiveData<List<AnimeItem>> =
        repo.observeReadlist().asLiveData(Dispatchers.IO)
    val generalSeparators: LiveData<List<TierSeparator>> =
        repo.observeGeneralSeparators().asLiveData(Dispatchers.IO)
    val romanceSeparators: LiveData<List<TierSeparator>> =
        repo.observeRomanceSeparators().asLiveData(Dispatchers.IO)
    val mangaSeparators: LiveData<List<TierSeparator>> =
        repo.observeMangaSeparators().asLiveData(Dispatchers.IO)

    private var cachedBackdropLimit: Int = application
        .getSharedPreferences(AnimeAdapter.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        .getInt(AnimeAdapter.KEY_BACKDROP_LIMIT, AnimeRepository.BACKDROP_LIMIT)

    init {
        viewModelScope.launch(Dispatchers.IO) {
            // First: heal position ties older builds left between anime and separators, so every
            // later rank/top-N computation sees the list exactly as it is drawn.
            repo.repairAllTierLists()
            // Fresh autosave (and a push to the PC program, if enabled) on every app start, so the
            // computer catches up on anything it missed while it was off. Called directly: the
            // debounced trigger may not have its collector subscribed yet this early.
            backupRepo.doAutoBackup()
            // Sequential, not five parallel sweeps: they all hit the same ~5 req/s API.
            // The flat lists fetch artwork at insert time, but a rate-limited or offline add leaves
            // a row bare forever otherwise — and with no artwork the ambient backdrop behind the
            // list never comes up, which reads as a broken flat background.
            listOf(ListType.GENERAL, ListType.ROMANCE, ListType.MANGA, ListType.WATCHLIST, ListType.READLIST)
                .forEach { repo.fetchMissingBackdrops(it, cachedBackdropLimit) }
        }
        viewModelScope.launch(Dispatchers.IO) {
            backupTrigger.debounce(2000L).collect { backupRepo.doAutoBackup() }
        }
    }

    private fun saveAutoBackup() { backupTrigger.tryEmit(Unit) }

    /**
     * Converts a user-visible anime rank (1-based, separators excluded) to
     * the raw DB position used for insertion.
     */
    fun animeRankToDbPosition(type: ListType, animeRank: Int): Int {
        val list = when (type) {
            ListType.GENERAL   -> generalList.value ?: emptyList()
            ListType.ROMANCE   -> romanceList.value ?: emptyList()
            ListType.WATCHLIST -> watchlist.value  ?: emptyList()
            ListType.MANGA     -> mangaList.value  ?: emptyList()
            ListType.READLIST  -> readlist.value   ?: emptyList()
        }
        val separators = when (type) {
            ListType.GENERAL   -> generalSeparators.value ?: emptyList()
            ListType.ROMANCE   -> romanceSeparators.value ?: emptyList()
            ListType.MANGA     -> mangaSeparators.value   ?: emptyList()
            // Flat lists: no tier dividers, so the visible rank is the DB position.
            ListType.WATCHLIST, ListType.READLIST -> emptyList()
        }
        if (separators.isEmpty()) return animeRank
        data class RowPos(val position: Int, val isSep: Boolean)
        val combined = (list.map { RowPos(it.position, false) } +
                        separators.map { RowPos(it.position, true) })
            .sortedBy { it.position }
        var animeCount = 0
        for (row in combined) {
            if (!row.isSep) {
                animeCount++
                if (animeCount == animeRank) return row.position
            }
        }
        return (combined.lastOrNull()?.position ?: 0) + 1
    }

    /**
     * Returns a map of animeId → 1-based visible rank (separators excluded).
     * Use this instead of AnimeItem.position when labeling spinners for the user.
     */
    fun computeAnimeRanks(type: ListType): Map<Long, Int> {
        val anime = when (type) {
            ListType.GENERAL   -> generalList.value ?: emptyList()
            ListType.ROMANCE   -> romanceList.value ?: emptyList()
            ListType.WATCHLIST -> watchlist.value   ?: emptyList()
            ListType.MANGA     -> mangaList.value   ?: emptyList()
            ListType.READLIST  -> readlist.value    ?: emptyList()
        }
        val seps = when (type) {
            ListType.GENERAL   -> generalSeparators.value ?: emptyList()
            ListType.ROMANCE   -> romanceSeparators.value ?: emptyList()
            ListType.MANGA     -> mangaSeparators.value   ?: emptyList()
            ListType.WATCHLIST, ListType.READLIST -> emptyList()
        }
        val combined = (anime.map { Triple(it.position, it.id, false) } +
                        seps.map  { Triple(it.position, 0L,    true)  })
            .sortedWith(compareBy({ it.first }, { it.third }))
        var rank = 0
        val result = mutableMapOf<Long, Int>()
        for ((_, id, isSep) in combined) if (!isSep) result[id] = ++rank
        return result
    }

    fun addSeparator(type: ListType, label: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.addSeparator(type, label)
            ActionHistory.add(getApplication(), "➕ Dodano separator \"$label\" (${type.label})")
            saveAutoBackup()
        }
    }

    fun removeSeparator(type: ListType, id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            // The label comes from the separator row itself — the old lookup searched the anime
            // table by the separator's id and logged an unrelated title (or "?").
            val label = repo.removeSeparator(id) ?: return@launch
            ActionHistory.add(getApplication(), "🗑 Usunięto separator \"$label\" (${type.label})")
            saveAutoBackup()
        }
    }

    fun addAnime(type: ListType, title: String, position: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.addAnime(type, title, position)
            repo.fetchMissingBackdrops(type, cachedBackdropLimit)
            ActionHistory.add(getApplication(), "➕ Dodano \"$title\" (${type.label}, poz. $position)")
            saveAutoBackup()
        }
    }

    fun removeAnime(type: ListType, id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.getById(id)?.let { item -> undoBuffer = Pair(type, item) }
            val title = repo.getTitle(id)
            repo.removeAnime(type, id)
            repo.fetchMissingBackdrops(type, cachedBackdropLimit)
            ActionHistory.add(getApplication(), "🗑 Usunięto \"$title\" (${type.label})")
            saveAutoBackup()
        }
    }

    fun reorderList(type: ListType, anime: List<AnimeItem>, separators: List<TierSeparator>) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.reorderList(type, anime, separators)
            repo.fetchMissingBackdrops(type, cachedBackdropLimit)
            saveAutoBackup()
        }
    }

    fun reorderList(type: ListType, anime: List<AnimeItem>) =
        reorderList(type, anime, emptyList())

    fun logMove(type: ListType, title: String, from: Int, to: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            ActionHistory.add(getApplication(), "↕ Przesunięto \"$title\" ($from → $to) [${type.label}]")
        }
    }

    /** [onDone] receives how many rows were added — duplicates of existing titles are skipped. */
    fun importFromText(type: ListType, text: String, onDone: ((added: Int) -> Unit)? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val added = repo.importFromText(type, text)
            withContext(Dispatchers.Main) { onDone?.invoke(added) }
            if (added == 0) return@launch
            val what = PolishPlural.format(added, "pozycję", "pozycje", "pozycji")
            ActionHistory.add(getApplication(), "📥 Zaimportowano $what (${type.label})")
            saveAutoBackup()
            repo.fetchMissingBackdrops(type, cachedBackdropLimit)
        }
    }

    fun addToWatchlist(title: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.addToWatchlist(title)
            ActionHistory.add(getApplication(), "➕ Dodano do watchlisty \"$title\"")
            saveAutoBackup()
        }
    }

    fun addAnimeFromSearch(
        type: ListType,
        result: AnimeSearchResult,
        insertAt: Int? = null,
        enjoymentRating: Int? = null,
        onDone: (() -> Unit)? = null,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.addAnimeFromSearch(type, result, cachedBackdropLimit, insertAt, enjoymentRating)
            val posStr = if (insertAt != null) " na poz. $insertAt" else ""
            ActionHistory.add(getApplication(), "➕ Dodano \"${result.titleEn}\" (${type.label}$posStr)")
            saveAutoBackup()
            withContext(Dispatchers.Main) { onDone?.invoke() }
        }
    }

    fun addToWatchlistFromSearch(result: AnimeSearchResult, onDone: (() -> Unit)? = null) =
        addToFlatListFromSearch(ListType.WATCHLIST, result, onDone = onDone)

    /** Appends to a flat list — [ListType.WATCHLIST] or [ListType.READLIST]. */
    fun addToFlatListFromSearch(
        type: ListType,
        result: AnimeSearchResult,
        onDone: (() -> Unit)? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.addToFlatListFromSearch(type, result)
            val where = if (type == ListType.WATCHLIST) "watchlisty" else "readlisty"
            ActionHistory.add(getApplication(), "➕ Dodano do $where \"${result.titleEn}\"")
            saveAutoBackup()
            withContext(Dispatchers.Main) { onDone?.invoke() }
        }
    }

    fun removeFromWatchlist(id: Long) = removeFromFlatList(ListType.WATCHLIST, id)

    fun removeFromFlatList(type: ListType, id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            val item = dao.getById(id)
            if (item != null) undoBuffer = Pair(type, item)
            val title = repo.getTitle(id)
            repo.removeAnime(type, id)
            val where = if (type == ListType.WATCHLIST) "watchlisty" else "readlisty"
            ActionHistory.add(getApplication(), "🗑 Usunięto z $where \"$title\"")
            saveAutoBackup()
        }
    }

    fun undoLastDelete() {
        val (_, item) = undoBuffer ?: return
        undoBuffer = null
        viewModelScope.launch(Dispatchers.IO) {
            // removeAnime() renumbered the rows below and deleted the cached backdrop file,
            // so re-insert through the shifting path and drop the now-dangling local path.
            repo.reAddItem(item.copy(localImagePath = null))
            saveAutoBackup()
        }
    }

    fun updateMalId(item: AnimeItem, malId: Int?) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.updateMalId(item, malId, cachedBackdropLimit)
            ActionHistory.add(getApplication(), "🔗 MAL ID \"${item.title}\" → ${malId ?: "brak"}")
            saveAutoBackup()
        }
    }

    fun updateImageOffset(id: Long, offsetX: Float, offsetY: Float) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.updateImageOffset(id, offsetX, offsetY)
            saveAutoBackup()
        }
    }

    fun updateTierLabel(item: AnimeItem, tierLabel: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.updateTierLabel(item.id, tierLabel)
            ActionHistory.add(getApplication(), "🏷 Tier \"${item.title}\" → ${tierLabel ?: "brak"}")
            saveAutoBackup()
        }
    }

    fun renameAnime(item: AnimeItem, newTitle: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.renameAnime(item.id, newTitle)
            ActionHistory.add(getApplication(), "✏ Zmieniono nazwę \"${item.title}\" → \"$newTitle\"")
            saveAutoBackup()
        }
    }

    fun updateEnjoymentRating(item: AnimeItem, rating: Int?) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.updateEnjoymentRating(item.id, rating)
            val value = rating?.let { "$it/10" } ?: "brak"
            ActionHistory.add(getApplication(), "⭐ Ocena przyjemności \"${item.title}\" → $value")
            saveAutoBackup()
        }
    }

    fun updateOpinionNote(item: AnimeItem, note: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            val normalized = OpinionNotes.normalized(note)
            repo.updateOpinionNote(item.id, normalized)
            val action = if (normalized == null) "Usunięto" else "Zmieniono"
            ActionHistory.add(getApplication(), "✏ $action wyjaśnienie opinii: \"${item.title}\"")
            saveAutoBackup()
        }
    }

    /** Applies one dialog's changes atomically and writes a single debounced backup. */
    fun updateAiVisibility(updates: List<Pair<Long, Boolean>>) {
        if (updates.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            repo.updateAiVisibility(updates)
            ActionHistory.add(
                getApplication(),
                "Zmieniono widoczność dla AI (${updates.size} pozycji)"
            )
            saveAutoBackup()
        }
    }

    fun refreshWatchlistOngoingStatus(
        onProgress: ((current: Int, total: Int) -> Unit)? = null,
        onDone: (() -> Unit)? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.refreshWatchlistOngoingStatus { cur, tot ->
                viewModelScope.launch(Dispatchers.Main) { onProgress?.invoke(cur, tot) }
            }
            withContext(Dispatchers.Main) { onDone?.invoke() }
        }
    }

    fun updateMalScore(id: Long, score: Double) {
        viewModelScope.launch(Dispatchers.IO) { repo.updateMalScore(id, score) }
    }

    fun refreshWatchlistScores(
        onProgress: ((current: Int, total: Int) -> Unit)? = null,
        onDone: (() -> Unit)? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.refreshWatchlistScores { cur, tot ->
                viewModelScope.launch(Dispatchers.Main) { onProgress?.invoke(cur, tot) }
            }
            withContext(Dispatchers.Main) { onDone?.invoke() }
        }
    }

    fun refreshWatchlistTotalTime(onDone: (() -> Unit)? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.refreshWatchlistTotalTime()
            withContext(Dispatchers.Main) { onDone?.invoke() }
        }
    }

    fun calculateTotalWatchTime(): Pair<Int, Int> {
        val items = watchlist.value ?: return Pair(0, 0)
        var totalMinutes = 0
        for (item in items) {
            val eps = (if (item.isOngoing == true) item.episodesAired else item.totalEpisodes) ?: item.totalEpisodes ?: continue
            val dur = item.episodeDuration ?: continue
            totalMinutes += eps * dur
        }
        return Pair(totalMinutes / 60, totalMinutes % 60)
    }

    fun searchAnime(query: String, onResult: (List<AnimeSearchResult>?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val results = jikan.searchAnime(query)
            withContext(Dispatchers.Main) { onResult(results) }
        }
    }

    fun searchManga(query: String, onResult: (List<AnimeSearchResult>?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val results = jikan.searchManga(query)
            withContext(Dispatchers.Main) { onResult(results) }
        }
    }

    /** Routes to the anime or manga endpoint depending on which list is being filled. */
    fun searchForList(type: ListType, query: String, onResult: (List<AnimeSearchResult>?) -> Unit) {
        if (type.isMangaMedium) searchManga(query, onResult) else searchAnime(query, onResult)
    }

    /** Powód ostatniego błędu wyszukiwania Jikan (do wyświetlenia w UI). */
    fun lastJikanError(): String? = jikan.lastSearchError

    fun calculateTotalWatchTimeAllLists(): Pair<Int, Int> {
        val allItems = (generalList.value ?: emptyList()) + (romanceList.value ?: emptyList())
        var totalMinutes = 0
        for (item in allItems) {
            val eps = item.totalEpisodes ?: continue
            val dur = item.episodeDuration ?: continue
            totalMinutes += eps * dur
        }
        return Pair(totalMinutes / 60, totalMinutes % 60)
    }

    fun refreshAllListsTotalTime(
        onProgress: ((current: Int, total: Int) -> Unit)? = null,
        onDone: ((hours: Int, minutes: Int, contributing: Int, total: Int) -> Unit)? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.refreshAllListsTotalTime { cur, tot ->
                viewModelScope.launch(Dispatchers.Main) { onProgress?.invoke(cur, tot) }
            }
            val allItems = dao.getByType(ListType.GENERAL.name) + dao.getByType(ListType.ROMANCE.name)
            var totalMinutes = 0; var contributing = 0
            for (item in allItems) {
                val eps = item.totalEpisodes ?: continue
                val dur = item.episodeDuration ?: continue
                totalMinutes += eps * dur; contributing++
            }
            val hours = totalMinutes / 60; val minutes = totalMinutes % 60
            withContext(Dispatchers.Main) { onDone?.invoke(hours, minutes, contributing, allItems.size) }
        }
    }

    // ── Backup / Restore — delegates to BackupRepository ─────────────────────

    fun exportTotalToUri(
        uri: android.net.Uri,
        includeApiKeys: Boolean = false,
        onResult: (Boolean) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = backupRepo.exportTotalToUri(uri, includeApiKeys)
            withContext(Dispatchers.Main) { onResult(ok) }
        }
    }

    fun importTotalFromUri(uri: android.net.Uri, onResult: (ImportResult) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = backupRepo.importTotalFromUri(uri)
            afterRestore(result)
            withContext(Dispatchers.Main) { onResult(result) }
        }
    }

    /**
     * Backups written by older builds can carry anime/separator position ties and stale tier
     * labels; normalise them right away, then refill the artwork the restore did not bring along.
     */
    private suspend fun afterRestore(result: ImportResult) {
        if (result !is ImportResult.Success) return
        repo.repairAllTierLists()
        ActionHistory.add(getApplication(), "♻ Przywrócono kopię zapasową (${result.count} pozycji)")
        viewModelScope.launch(Dispatchers.IO) {
            ListType.entries.forEach { repo.fetchMissingBackdrops(it, cachedBackdropLimit) }
        }
    }

    /** "Wyślij teraz" in Ustawienia → Dane. */
    fun pushToPcNow(onResult: (PcSync.Result) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = backupRepo.pushToPcNow()
            withContext(Dispatchers.Main) { onResult(result) }
        }
    }

    fun exportBackupToUri(uri: android.net.Uri, onResult: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = backupRepo.exportToUri(uri)
            withContext(Dispatchers.Main) { onResult(ok) }
        }
    }

    fun exportBackup(onResult: (String?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val path = backupRepo.exportToFile()
            withContext(Dispatchers.Main) { onResult(path) }
        }
    }

    fun importBackup(filePath: String, onResult: (ImportResult) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = backupRepo.importFromFile(filePath)
            afterRestore(result)
            withContext(Dispatchers.Main) { onResult(result) }
        }
    }

    fun importBackupFromUri(uri: android.net.Uri, onResult: (ImportResult) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = backupRepo.importFromUri(uri)
            afterRestore(result)
            withContext(Dispatchers.Main) { onResult(result) }
        }
    }

    // ── List management ───────────────────────────────────────────────────────

    fun clearList(type: ListType) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.deleteByType(type.name)
            sepDao.deleteByType(type.name)
            ActionHistory.add(getApplication(), "🗑 Wyczyszczono listę ${type.label}")
            saveAutoBackup()
        }
    }

    fun fetchBackdropsUpTo(limit: Int, type: ListType) {
        cachedBackdropLimit = limit
        viewModelScope.launch(Dispatchers.IO) {
            repo.fetchMissingBackdrops(type, cachedBackdropLimit)
        }
    }

    /** [title] widens the manga search to MangaDex, whose index is keyed on title rather than MAL id. */
    fun fetchCoversForAnime(
        malId: Int,
        type: ListType,
        title: String = "",
        onResult: (List<String>) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val urls = if (type.isMangaMedium) jikan.fetchMangaCovers(malId, title)
                       else jikan.fetchAllCoversWithMain(malId)
            withContext(Dispatchers.Main) { onResult(urls) }
        }
    }

    fun applySelectedCover(item: AnimeItem, url: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val ctx      = getApplication<Application>().applicationContext
            val fileName = "backdrop_${item.id}_${System.currentTimeMillis()}.jpg"
            val destFile = java.io.File(ctx.filesDir, fileName)
            val ok       = jikan.downloadImageToFile(url, destFile)
            if (ok) {
                item.localImagePath?.let { old ->
                    val f = java.io.File(old)
                    if (f.exists() && f.absolutePath != destFile.absolutePath) f.delete()
                }
                repo.updateLocalImagePath(item.id, destFile.absolutePath)
            }
            withContext(Dispatchers.Main) { onResult(ok) }
        }
    }

    fun autoAssignMalIds(onProgress: (current: Int, total: Int) -> Unit,
                         onResult: (assigned: Int) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            // Flat lists too: rows pasted in through "Importuj z tekstu" carry no MAL id, and
            // without one they never get a score, episode counts or artwork.
            val allItems = ListType.entries.flatMap { dao.getByType(it.name) }
                .filter { it.malId == null }
                .distinctBy { it.id }
            val total = allItems.size
            if (total == 0) { withContext(Dispatchers.Main) { onResult(0) }; return@launch }
            var assigned = 0
            for ((idx, item) in allItems.withIndex()) {
                ensureActive()
                if (idx % 5 == 0 || idx == total - 1) {
                    withContext(Dispatchers.Main) { onProgress(idx + 1, total) }
                }
                // Manga IDs live in a different MAL namespace, so they need the manga endpoint.
                val malId = if (item.listType.isMangaMedium) jikan.fetchMangaMalIdByTitle(item.title)
                            else jikan.fetchMalIdByTitle(item.title)
                if (malId != null) { repo.updateMalId(item, malId, cachedBackdropLimit); assigned++ }
                kotlinx.coroutines.delay(TENRAI_REQUEST_SPACING_MS)
            }
            withContext(Dispatchers.Main) { onResult(assigned) }
        }
    }
}
