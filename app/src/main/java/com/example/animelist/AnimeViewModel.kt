package com.example.animelist

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AnimeViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private val STAMP_FMT = ThreadLocal.withInitial {
            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
        }
    }

    private val dao  = AnimeDatabase.getInstance(application).animeDao()
    private val repo = AnimeRepository(dao, application.applicationContext)

    val generalList: LiveData<List<AnimeItem>> =
        repo.observeGeneral().asLiveData(Dispatchers.IO)
    val romanceList: LiveData<List<AnimeItem>> =
        repo.observeRomance().asLiveData(Dispatchers.IO)
    val watchlist: LiveData<List<AnimeItem>> =
        repo.observeWatchlist().asLiveData(Dispatchers.IO)

    private var cachedBackdropLimit: Int = getApplication<Application>()
        .getSharedPreferences(AnimeAdapter.PREFS_NAME, Context.MODE_PRIVATE)
        .getInt(AnimeAdapter.KEY_BACKDROP_LIMIT, AnimeRepository.BACKDROP_LIMIT)

    private fun currentBackdropLimit(): Int = cachedBackdropLimit

    init {
        fetchMissingBackdrops(ListType.GENERAL)
        fetchMissingBackdrops(ListType.ROMANCE)
        // Preload tła do BackdropCache przy starcie i przy każdej zmianie listy
        viewModelScope.launch(Dispatchers.IO) {
            repo.observeGeneral().collect { items -> preloadBackdrops(items) }
        }
        viewModelScope.launch(Dispatchers.IO) {
            repo.observeRomance().collect { items -> preloadBackdrops(items) }
        }
    }

    /**
     * Wczytuje tła wszystkich anime do BackdropCache.
     * Wywoływane przy starcie aplikacji i przy każdej zmianie listy.
     * Pomija pozycje, które są już w cache — nie odpala Coila niepotrzebnie.
     */
    private suspend fun preloadBackdrops(items: List<AnimeItem>) {
        val ctx = getApplication<Application>().applicationContext
        val loader = ctx.imageLoader
        items.forEach { item ->
            val src: Any = when {
                !item.localImagePath.isNullOrEmpty() -> java.io.File(item.localImagePath)
                !item.backdropUrl.isNullOrEmpty()    -> item.backdropUrl
                else                                 -> return@forEach
            }
            val key = src.toString()
            if (BackdropCache.get(key) != null) return@forEach  // już w cache
            try {
                val request = ImageRequest.Builder(ctx)
                    .data(src)
                    .size(Size(960, 540))   // stały rozmiar preloadu — oszczędza pamięć
                    .target(
                        onSuccess = { drawable -> BackdropCache.put(key, drawable) }
                    )
                    .build()
                loader.execute(request)
            } catch (_: Exception) { /* ignoruj błędy sieci przy preloadzie */ }
        }
    }

    /**
     * Converts a user-visible anime rank (1-based, separators excluded) to
     * the raw DB position used for insertion.
     *
     * Example: list has [item(pos=1), item(pos=2), sep(pos=3), item(pos=4)].
     * Anime ranks: item1→1, item2→2, item3→3.
     * animeRankToDbPosition(3) → 4  (the item currently displayed as #3 is at DB pos 4).
     */
    fun animeRankToDbPosition(type: ListType, animeRank: Int): Int {
        val list = when (type) {
            ListType.GENERAL   -> generalList.value ?: emptyList()
            ListType.ROMANCE   -> romanceList.value ?: emptyList()
            ListType.WATCHLIST -> watchlist.value  ?: emptyList()
        }
        if (!list.any { it.isSeparator }) return animeRank  // no separators: 1-to-1
        val sorted = list.sortedBy { it.position }
        var animeCount = 0
        for (item in sorted) {
            if (!item.isSeparator) {
                animeCount++
                if (animeCount == animeRank) return item.position  // insert AT this DB position
            }
        }
        return (sorted.lastOrNull()?.position ?: 0) + 1  // beyond last → append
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
            val title = repo.getTitle(id)
            repo.removeSeparator(type, id)
            ActionHistory.add(getApplication(), "🗑 Usunięto separator \"$title\" (${type.label})")
            saveAutoBackup()
        }
    }

    fun addAnime(type: ListType, title: String, position: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.addAnime(type, title, position)
            repo.fetchMissingBackdrops(type, currentBackdropLimit())
            ActionHistory.add(getApplication(), "➕ Dodano \"$title\" (${type.label}, poz. $position)")
            saveAutoBackup()
        }
    }

    fun removeAnime(type: ListType, id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            // Usuń z BackdropCache przed usunięciem z bazy
            dao.getById(id)?.let { item ->
                val cacheKey = item.localImagePath ?: item.backdropUrl
                if (cacheKey != null) BackdropCache.remove(cacheKey)
            }
            val title = repo.getTitle(id)
            repo.removeAnime(type, id)
            repo.fetchMissingBackdrops(type, currentBackdropLimit())
            ActionHistory.add(getApplication(), "🗑 Usunięto \"$title\" (${type.label})")
            saveAutoBackup()
        }
    }

    fun reorderList(type: ListType, reordered: List<AnimeItem>) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.reorderList(type, reordered)
            repo.fetchMissingBackdrops(type, currentBackdropLimit())
            saveAutoBackup()
        }
    }

    fun logMove(type: ListType, title: String, from: Int, to: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            ActionHistory.add(getApplication(), "↕ Przesunięto \"$title\" ($from → $to) [${type.label}]")
        }
    }

    fun importFromText(type: ListType, text: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.importFromText(type, text)
            repo.fetchMissingBackdrops(type, currentBackdropLimit())
            val count = text.lines().count { it.isNotBlank() }
            ActionHistory.add(getApplication(), "📥 Zaimportowano $count anime (${type.label})")
            saveAutoBackup()
        }
    }

    fun addToWatchlist(title: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.addToWatchlist(title)
            ActionHistory.add(getApplication(), "➕ Dodano do watchlisty \"$title\"")
            saveAutoBackup()
        }
    }

    /** Adds to GENERAL or ROMANCE list from a search result — pre-fills MAL ID + episode info. */
    fun addAnimeFromSearch(type: ListType, result: AnimeSearchResult, insertAt: Int? = null, onDone: (() -> Unit)? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.addAnimeFromSearch(type, result, currentBackdropLimit(), insertAt)
            val posStr = if (insertAt != null) " na poz. $insertAt" else ""
            ActionHistory.add(getApplication(), "➕ Dodano \"${result.titleEn}\" (${type.label}$posStr)")
            saveAutoBackup()
            withContext(Dispatchers.Main) { onDone?.invoke() }
        }
    }

    /** Adds to watchlist from a Jikan search result — pre-fills MAL ID, titles, episode info. */
    fun addToWatchlistFromSearch(result: AnimeSearchResult, onDone: (() -> Unit)? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.addToWatchlistFromSearch(result)
            ActionHistory.add(getApplication(), "➕ Dodano do watchlisty \"${result.titleEn}\"")
            saveAutoBackup()
            withContext(Dispatchers.Main) { onDone?.invoke() }
        }
    }

    fun removeFromWatchlist(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            val title = repo.getTitle(id)
            repo.removeFromWatchlist(id)
            ActionHistory.add(getApplication(), "🗑 Usunięto z watchlisty \"$title\"")
            saveAutoBackup()
        }
    }

    fun updateMalId(item: AnimeItem, malId: Int?) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.updateMalId(item, malId, currentBackdropLimit())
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
            val label = tierLabel ?: "brak"
            ActionHistory.add(getApplication(), "🏷 Tier \"${item.title}\" → $label")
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

    /**
     * Refreshes airing status + episode counts for all watchlist items.
     * Reports per-item progress via [onProgress]; calls [onDone] when finished.
     */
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

    /** Fetches and saves MAL scores for all watchlist items with a MAL ID. */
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

    /**
     * Full refresh: follows sequel chains to get total time across all seasons.
     * Heavier — multiple API calls per item.
     */
    fun refreshWatchlistTotalTime(onDone: (() -> Unit)? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.refreshWatchlistTotalTime()
            withContext(Dispatchers.Main) { onDone?.invoke() }
        }
    }

    /**
     * Calculates total watch time from cached episode data.
     * Returns Pair(hours, minutes).
     */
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

    /** Searches Jikan for anime — calls back on main thread. Null = network error. */
    fun searchAnime(query: String, onResult: (List<AnimeSearchResult>?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val results = JikanService.searchAnime(query)
            withContext(Dispatchers.Main) { onResult(results) }
        }
    }

    /**
     * Calculates total watch time from cached episode data for GENERAL + ROMANCE lists.
     * Returns Pair(hours, minutes).
     */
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

    /**
     * Fetches full episode data (via sequel chains) for all GENERAL + ROMANCE items,
     * so that total watch time can be calculated. Heavier operation — run on demand.
     */
    fun refreshAllListsTotalTime(
        onProgress: ((current: Int, total: Int) -> Unit)? = null,
        onDone: (() -> Unit)? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.refreshAllListsTotalTime { cur, tot ->
                viewModelScope.launch(Dispatchers.Main) { onProgress?.invoke(cur, tot) }
            }
            withContext(Dispatchers.Main) { onDone?.invoke() }
        }
    }

    // ── Backup / Restore ──────────────────────────────────────────────────────

    private suspend fun serializeAll(): JSONArray {
        val all = ListType.values().flatMap { dao.getByType(it.name) }
        val arr = JSONArray()
        all.forEach { item ->
            arr.put(JSONObject().apply {
                put("id",             item.id)
                put("title",          item.title)
                put("position",       item.position)
                put("listType",       item.listType.name)
                put("backdropUrl",    item.backdropUrl ?: JSONObject.NULL)
                put("malId",          item.malId ?: JSONObject.NULL)
                put("imageOffsetX",   item.imageOffsetX)
                put("imageOffsetY",   item.imageOffsetY)
                put("localImagePath", item.localImagePath ?: JSONObject.NULL)
                put("isOngoing",      item.isOngoing ?: JSONObject.NULL)
                put("titleEn",        item.titleEn ?: JSONObject.NULL)
                put("titleJp",        item.titleJp ?: JSONObject.NULL)
                put("episodesAired",  item.episodesAired ?: JSONObject.NULL)
                put("totalEpisodes",  item.totalEpisodes ?: JSONObject.NULL)
                put("episodeDuration",item.episodeDuration ?: JSONObject.NULL)
                put("tierLabel",      item.tierLabel ?: JSONObject.NULL)
                put("isSeparator",    item.isSeparator)
            })
        }
        return arr
    }

    private suspend fun saveAutoBackup() {
        try {
            val dir = getApplication<Application>().getExternalFilesDir("backups") ?: return
            dir.mkdirs()
            dir.resolve("animelist_autosave.json").writeText(serializeAll().toString(2))
        } catch (_: Exception) {}
    }

    fun exportBackupToUri(uri: android.net.Uri, onResult: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val success = try {
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    val json = serializeAll().toString(2)
                    out.write(json.toByteArray())
                }
                true
            } catch (e: Exception) { false }
            withContext(Dispatchers.Main) { onResult(success) }
        }
    }

    fun exportBackup(onResult: (String?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val path = try {
                val dir = getApplication<Application>().getExternalFilesDir("backups") ?: run {
                    withContext(Dispatchers.Main) { onResult(null) }; return@launch
                }
                dir.mkdirs()
                val stamp = STAMP_FMT.get()!!.format(Date())
                val file  = dir.resolve("animelist_backup_$stamp.json")
                file.writeText(serializeAll().toString(2))
                file.absolutePath
            } catch (e: Exception) { null }
            withContext(Dispatchers.Main) { onResult(path) }
        }
    }

    fun importBackup(filePath: String, onResult: (Int) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val count = try {
                doImport(JSONArray(java.io.File(filePath).readText()))
            } catch (e: Exception) { -1 }
            withContext(Dispatchers.Main) { onResult(count) }
        }
    }

    fun importBackupFromUri(uri: android.net.Uri, onResult: (Int) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val count = try {
                val text = getApplication<Application>()
                    .contentResolver.openInputStream(uri)!!
                    .bufferedReader().use { it.readText() }
                doImport(JSONArray(text))
            } catch (e: Exception) { -1 }
            withContext(Dispatchers.Main) { onResult(count) }
        }
    }

    private suspend fun doImport(arr: JSONArray): Int {
        val items = (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            AnimeItem(
                id             = 0,
                title          = o.getString("title"),
                position       = o.getInt("position"),
                listType       = ListType.valueOf(o.getString("listType")),
                backdropUrl    = o.optString("backdropUrl").takeIf { it.isNotEmpty() && it != "null" },
                malId          = if (o.isNull("malId")) null else o.optInt("malId"),
                imageOffsetX   = o.optDouble("imageOffsetX", 0.5).toFloat(),
                imageOffsetY   = o.optDouble("imageOffsetY", 0.5).toFloat(),
                localImagePath = null,
                isOngoing      = if (o.isNull("isOngoing")) null else o.optBoolean("isOngoing"),
                titleEn        = o.optString("titleEn").takeIf { it.isNotEmpty() && it != "null" },
                titleJp        = o.optString("titleJp").takeIf { it.isNotEmpty() && it != "null" },
                episodesAired  = if (o.isNull("episodesAired")) null else o.optInt("episodesAired"),
                totalEpisodes  = if (o.isNull("totalEpisodes")) null else o.optInt("totalEpisodes"),
                episodeDuration= if (o.isNull("episodeDuration")) null else o.optInt("episodeDuration"),
                tierLabel      = o.optString("tierLabel").takeIf { it.isNotEmpty() && it != "null" },
                isSeparator    = o.optBoolean("isSeparator", false)
            )
        }
        dao.replaceAll(items)
        return items.size
    }


    // ── Clear list (single transaction + single backup) ──────────────────────

    fun clearList(type: ListType) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.deleteByType(type.name)
            ActionHistory.add(getApplication(), "🗑 Wyczyszczono listę ${type.label}")
            saveAutoBackup()
        }
    }

    private fun fetchMissingBackdrops(type: ListType) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.fetchMissingBackdrops(type, currentBackdropLimit())
        }
    }

    fun fetchBackdropsUpTo(limit: Int, type: ListType) {
        cachedBackdropLimit = limit
        viewModelScope.launch(Dispatchers.IO) {
            repo.fetchMissingBackdrops(type, limit)
        }
    }

    fun fetchCoversForAnime(malId: Int, onResult: (List<String>) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val urls = JikanService.fetchAllCoversWithMain(malId)
            withContext(Dispatchers.Main) { onResult(urls) }
        }
    }

    fun applySelectedCover(item: AnimeItem, url: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val ctx      = getApplication<Application>().applicationContext
            val fileName = "backdrop_${item.id}_${System.currentTimeMillis()}.jpg"
            val destFile = java.io.File(ctx.filesDir, fileName)
            val ok       = JikanService.downloadImageToFile(url, destFile)
            if (ok) {
                // Usuń stary wpis z BackdropCache — nowa okładka wymaga świeżego załadowania
                val oldKey = item.localImagePath ?: item.backdropUrl
                if (oldKey != null) BackdropCache.remove(oldKey)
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
            val allItems = (dao.getByType(ListType.GENERAL.name) + dao.getByType(ListType.ROMANCE.name))
                .filter { it.malId == null }
                .distinctBy { it.id }
            val total = allItems.size
            if (total == 0) {
                withContext(Dispatchers.Main) { onResult(0) }
                return@launch
            }
            var assigned = 0
            allItems.forEachIndexed { idx, item ->
                // Batch UI updates — switch to Main only every 5 items (or last) to reduce context-switch overhead
                if (idx % 5 == 0 || idx == total - 1) {
                    withContext(Dispatchers.Main) { onProgress(idx + 1, total) }
                }
                val malId = JikanService.fetchMalIdByTitle(item.title)
                if (malId != null) {
                    repo.updateMalId(item, malId, currentBackdropLimit())
                    assigned++
                }
                kotlinx.coroutines.delay(400)
            }
            withContext(Dispatchers.Main) { onResult(assigned) }
        }
    }
}
