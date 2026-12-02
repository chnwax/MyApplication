package com.example.animelist

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

sealed class ImportResult {
    data class Success(val count: Int) : ImportResult()
    object CannotOpenFile : ImportResult()
    object InvalidFormat  : ImportResult()
    data class UnknownError(val message: String?) : ImportResult()
}

@Singleton
class BackupRepository @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val db: AnimeDatabase,
    private val dao: AnimeDao,
    private val sepDao: TierSeparatorDao
) {

    companion object {
        private const val ENTRY_BACKUP   = "animelist_backup.json"
        private const val ENTRY_SETTINGS = "settings.json"
        internal const val MAX_JSON_BYTES  = 32L * 1024 * 1024
        internal const val MAX_IMAGE_BYTES = 15L * 1024 * 1024

        /**
         * The only image entry shape the app ever writes: `images/<itemId>.jpg`. Matching it
         * strictly is what keeps a crafted archive (`images/../databases/anime_db`, absolute
         * paths, nested folders) from writing anywhere but the staging directory.
         */
        private val IMAGE_ENTRY = Regex("""images/(\d{1,18})\.jpg""")

        /** Item id an image entry belongs to, or null for any other or unsafe entry name. */
        internal fun imageEntryId(entryName: String): Long? =
            IMAGE_ENTRY.matchEntire(entryName)?.groupValues?.get(1)?.toLongOrNull()
    }

    private val stampFmt = ThreadLocal.withInitial {
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
    }

    private val backdropsDir: File get() = File(ctx.filesDir, "backdrops").also { it.mkdirs() }

    private data class ParsedBackup(val items: List<AnimeItem>, val separators: List<TierSeparator>)

    // ── Serialisation ─────────────────────────────────────────────────────────

    suspend fun serializeAll(): JSONObject = withContext(Dispatchers.IO) {
        serialize(
            ListType.entries.flatMap { dao.getByType(it.name) },
            ListType.entries.flatMap { sepDao.getByType(it.name) },
        )
    }

    private fun serialize(anime: List<AnimeItem>, seps: List<TierSeparator>): JSONObject {
        val itemsArr = JSONArray()
        anime.forEach { item ->
            itemsArr.put(JSONObject().apply {
                put("id",              item.id)
                put("title",           item.title)
                put("position",        item.position)
                put("listType",        item.listType.name)
                put("backdropUrl",     item.backdropUrl ?: JSONObject.NULL)
                put("malId",           item.malId ?: JSONObject.NULL)
                put("imageOffsetX",    item.imageOffsetX)
                put("imageOffsetY",    item.imageOffsetY)
                put("localImagePath",  item.localImagePath ?: JSONObject.NULL)
                put("isOngoing",       item.isOngoing ?: JSONObject.NULL)
                put("titleEn",         item.titleEn ?: JSONObject.NULL)
                put("titleJp",         item.titleJp ?: JSONObject.NULL)
                put("episodesAired",   item.episodesAired ?: JSONObject.NULL)
                put("totalEpisodes",   item.totalEpisodes ?: JSONObject.NULL)
                put("episodeDuration", item.episodeDuration ?: JSONObject.NULL)
                put("tierLabel",       item.tierLabel ?: JSONObject.NULL)
                put("isVisibleToAi",   item.isVisibleToAi)
                put("enjoymentRating", item.enjoymentRating ?: JSONObject.NULL)
                put("opinionNote",     item.opinionNote ?: JSONObject.NULL)
            })
        }
        val sepsArr = JSONArray()
        seps.forEach { sep ->
            sepsArr.put(JSONObject().apply {
                put("id",       sep.id)
                put("listType", sep.listType.name)
                put("position", sep.position)
                put("label",    sep.label)
            })
        }
        return JSONObject().apply {
            put("version",    2)
            put("items",      itemsArr)
            put("separators", sepsArr)
        }
    }

    /**
     * Written to a temporary file and renamed into place, so a crash or full disk mid-write can no
     * longer leave a truncated autosave as the only copy.
     */
    suspend fun doAutoBackup() {
        try {
            val json = serializeAll().toString(2)
            ctx.getExternalFilesDir("backups")?.let { dir ->
                dir.mkdirs()
                writeAtomically(dir.resolve("animelist_autosave.json"), json)
            }
            // Same snapshot to the PC program, when the user switched that on (no-op otherwise).
            withContext(Dispatchers.IO) { PcSync.push(ctx, json) }
        } catch (e: Exception) {
            android.util.Log.e("BackupRepository", "Auto-backup failed", e)
        }
    }

    /** "Wyślij teraz" from settings: one push regardless of pending list changes. */
    suspend fun pushToPcNow(): PcSync.Result = withContext(Dispatchers.IO) {
        PcSync.push(ctx, serializeAll().toString(2))
    }

    private fun writeAtomically(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    // ── Total export (ZIP: data + settings + artwork) ─────────────────────────

    /**
     * @param includeApiKeys the Gemini/Groq keys are written in plain text when true. Off by
     *   default: the file usually ends up in Downloads or a cloud drive, and the keys are
     *   deliberately excluded from Android's own backups (see backup_rules.xml).
     */
    suspend fun exportTotalToUri(uri: Uri, includeApiKeys: Boolean = false): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val anime = ListType.entries.flatMap { dao.getByType(it.name) }
                val seps  = ListType.entries.flatMap { sepDao.getByType(it.name) }
                val out = ctx.contentResolver.openOutputStream(uri) ?: return@withContext false
                out.use {
                    ZipOutputStream(it.buffered()).use { zip ->
                        zip.putNextEntry(ZipEntry(ENTRY_BACKUP))
                        zip.write(serialize(anime, seps).toString(2).toByteArray())
                        zip.closeEntry()

                        zip.putNextEntry(ZipEntry(ENTRY_SETTINGS))
                        zip.write(buildSettingsJson(includeApiKeys).toString(2).toByteArray())
                        zip.closeEntry()

                        // The image each row actually shows, keyed by row id. This used to copy
                        // the backdrops/ folder verbatim, which skipped every hand-picked cover
                        // (stored as filesDir/backdrop_<id>_<ts>.jpg) and packed orphans.
                        anime.forEach { item ->
                            val file = item.localImagePath?.let(::File)?.takeIf { f -> f.isFile }
                                ?: return@forEach
                            zip.putNextEntry(ZipEntry("images/${item.id}.jpg"))
                            file.inputStream().use { input -> input.copyTo(zip) }
                            zip.closeEntry()
                        }
                    }
                }
                true
            } catch (e: Exception) {
                android.util.Log.e("BackupRepository", "Total export failed", e)
                false
            }
        }

    private fun buildSettingsJson(includeApiKeys: Boolean): JSONObject {
        val root = JSONObject()

        val animelistPrefs = ctx.getSharedPreferences("animelist_settings", Context.MODE_PRIVATE)
        root.put("animelist_settings", JSONObject().apply {
            put("backdrop_limit", animelistPrefs.getInt("backdrop_limit", 10))
        })

        val themePrefs = ctx.getSharedPreferences("theme_prefs", Context.MODE_PRIVATE)
        root.put("theme_prefs", JSONObject().apply {
            put("selected_theme",   themePrefs.getString("selected_theme",   null) ?: JSONObject.NULL)
            put("romance_theme",    themePrefs.getString("romance_theme",    null) ?: JSONObject.NULL)
            put("watchlist_theme",  themePrefs.getString("watchlist_theme",  null) ?: JSONObject.NULL)
            put("manga_theme",      themePrefs.getString("manga_theme",      null) ?: JSONObject.NULL)
            put("readlist_theme",   themePrefs.getString("readlist_theme",   null) ?: JSONObject.NULL)
        })

        val aiPrefs = ctx.getSharedPreferences("anime_ai_prefs", Context.MODE_PRIVATE)
        root.put("anime_ai_prefs", JSONObject().apply {
            put("preferred_provider", aiPrefs.getString("preferred_provider", null) ?: JSONObject.NULL)
            put("custom_prompts",     aiPrefs.getString("custom_prompts",     null) ?: JSONObject.NULL)
        })

        val historyPrefs = ctx.getSharedPreferences("action_history", Context.MODE_PRIVATE)
        root.put("action_history", JSONObject().apply {
            put("history", historyPrefs.getString("history", null) ?: JSONObject.NULL)
        })

        if (includeApiKeys) {
            try {
                val securePrefs = securePrefs()
                root.put("anime_ai_secure", JSONObject().apply {
                    put("gemini_api_key", securePrefs.getString("gemini_api_key", null) ?: JSONObject.NULL)
                    put("groq_api_key",   securePrefs.getString("groq_api_key",   null) ?: JSONObject.NULL)
                })
            } catch (e: Exception) {
                android.util.Log.w("BackupRepository", "Could not read secure prefs for export", e)
            }
        }

        return root
    }

    private fun securePrefs() = EncryptedSharedPreferences.create(
        "anime_ai_secure",
        MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
        ctx,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    // ── Total import ──────────────────────────────────────────────────────────

    /**
     * Reads the whole archive first and changes nothing until it parsed: images go to a staging
     * folder, JSON is held in memory. Only then the database is replaced (one transaction), the
     * artwork is swapped in and the settings are applied. Previously each entry was applied as it
     * was read, image names were trusted (zip-slip), and rows got fresh ids so restored images no
     * longer matched their rows.
     */
    suspend fun importTotalFromUri(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        val staging = File(ctx.cacheDir, "restore_staging")
        try {
            staging.deleteRecursively()
            staging.mkdirs()
            var backupJson: String? = null
            var settingsJson: String? = null
            val stagedImages = HashMap<Long, File>()

            val stream = ctx.contentResolver.openInputStream(uri)
                ?: return@withContext ImportResult.CannotOpenFile
            ZipInputStream(stream.buffered()).use { zip ->
                var entry: ZipEntry? = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        when (entry.name) {
                            ENTRY_BACKUP   -> backupJson = zip.readLimited(MAX_JSON_BYTES).toString(Charsets.UTF_8)
                            ENTRY_SETTINGS -> settingsJson = zip.readLimited(MAX_JSON_BYTES).toString(Charsets.UTF_8)
                            else -> imageEntryId(entry.name)?.let { id ->
                                val dest = File(staging, "$id.jpg")
                                if (zip.copyLimited(dest, MAX_IMAGE_BYTES)) stagedImages[id] = dest
                                else dest.delete()
                            }
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }

            val parsed   = parseBackup(backupJson ?: return@withContext ImportResult.InvalidFormat, keepIds = true)
            val settings = settingsJson?.let { JSONObject(it) }

            val items = parsed.items.map { item ->
                if (item.id != 0L && stagedImages.containsKey(item.id)) {
                    item.copy(localImagePath = File(backdropsDir, "${item.id}.jpg").absolutePath)
                } else item
            }
            db.withTransaction {
                dao.replaceAll(items)
                sepDao.replaceAll(parsed.separators)
            }
            replaceArtwork(stagedImages.filterKeys { id -> items.any { it.id == id } })
            settings?.let { applySettingsJson(it) }
            ImportResult.Success(items.size)
        } catch (e: org.json.JSONException) {
            ImportResult.InvalidFormat
        } catch (e: IllegalArgumentException) {
            // Unknown list type or similar — a file from a different app or a newer schema.
            ImportResult.InvalidFormat
        } catch (e: Exception) {
            android.util.Log.e("BackupRepository", "Total import failed", e)
            ImportResult.UnknownError(e.message)
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * The previous rows are gone, so is their artwork: the restored ids may coincide with old
     * ones, and an old `<id>.jpg` would otherwise surface on an unrelated title.
     */
    private fun replaceArtwork(staged: Map<Long, File>) {
        val dir = backdropsDir
        dir.listFiles()?.forEach { it.delete() }
        ctx.filesDir.listFiles { f -> f.isFile && f.name.startsWith("backdrop_") && f.name.endsWith(".jpg") }
            ?.forEach { it.delete() }
        staged.forEach { (id, file) ->
            val dest = File(dir, "$id.jpg")
            if (!file.renameTo(dest)) file.copyTo(dest, overwrite = true)
        }
    }

    private fun InputStream.readLimited(max: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = read(buf)
            if (n < 0) break
            total += n
            if (total > max) throw IOException("Backup entry larger than ${max / (1024 * 1024)} MB")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** False when the entry exceeds [max]; the partial file is the caller's to delete. */
    private fun InputStream.copyLimited(dest: File, max: Long): Boolean {
        val buf = ByteArray(8192)
        var total = 0L
        dest.outputStream().buffered().use { out ->
            while (true) {
                val n = read(buf)
                if (n < 0) break
                total += n
                if (total > max) return false
                out.write(buf, 0, n)
            }
        }
        return total > 0
    }

    private fun applySettingsJson(root: JSONObject) {
        root.optJSONObject("animelist_settings")?.let { obj ->
            ctx.getSharedPreferences("animelist_settings", Context.MODE_PRIVATE).edit().apply {
                if (!obj.isNull("backdrop_limit")) putInt("backdrop_limit", obj.getInt("backdrop_limit"))
                apply()
            }
        }

        root.optJSONObject("theme_prefs")?.let { obj ->
            ctx.getSharedPreferences("theme_prefs", Context.MODE_PRIVATE).edit().apply {
                obj.optString("selected_theme").takeIf { it.isNotEmpty() && it != "null" }
                    ?.let { putString("selected_theme", it) }
                obj.optString("romance_theme").takeIf { it.isNotEmpty() && it != "null" }
                    ?.let { putString("romance_theme", it) }
                obj.optString("watchlist_theme").takeIf { it.isNotEmpty() && it != "null" }
                    ?.let { putString("watchlist_theme", it) }
                obj.optString("manga_theme").takeIf { it.isNotEmpty() && it != "null" }
                    ?.let { putString("manga_theme", it) }
                obj.optString("readlist_theme").takeIf { it.isNotEmpty() && it != "null" }
                    ?.let { putString("readlist_theme", it) }
                apply()
            }
        }

        root.optJSONObject("anime_ai_prefs")?.let { obj ->
            ctx.getSharedPreferences("anime_ai_prefs", Context.MODE_PRIVATE).edit().apply {
                obj.optString("preferred_provider").takeIf { it.isNotEmpty() && it != "null" }
                    ?.let { putString("preferred_provider", it) }
                obj.optString("custom_prompts").takeIf { it.isNotEmpty() && it != "null" }
                    ?.let { putString("custom_prompts", it) }
                apply()
            }
        }

        root.optJSONObject("action_history")?.let { obj ->
            ctx.getSharedPreferences("action_history", Context.MODE_PRIVATE).edit().apply {
                obj.optString("history").takeIf { it.isNotEmpty() && it != "null" }
                    ?.let { putString("history", it) }
                apply()
            }
        }

        // Present only in exports made with "include API keys" (and in older exports).
        root.optJSONObject("anime_ai_secure")?.let { obj ->
            try {
                securePrefs().edit().apply {
                    obj.optString("gemini_api_key").takeIf { it.isNotEmpty() && it != "null" }
                        ?.let { putString("gemini_api_key", it) }
                    obj.optString("groq_api_key").takeIf { it.isNotEmpty() && it != "null" }
                        ?.let { putString("groq_api_key", it) }
                    apply()
                }
            } catch (e: Exception) {
                android.util.Log.w("BackupRepository", "Could not restore secure prefs", e)
            }
        }
    }

    // ── JSON-only backup ──────────────────────────────────────────────────────

    suspend fun exportToUri(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val out = ctx.contentResolver.openOutputStream(uri) ?: return@withContext false
            out.use { it.write(serializeAll().toString(2).toByteArray()) }
            true
        } catch (e: Exception) {
            android.util.Log.e("BackupRepository", "Export failed", e)
            false
        }
    }

    suspend fun exportToFile(): String? = withContext(Dispatchers.IO) {
        try {
            val dir = ctx.getExternalFilesDir("backups") ?: return@withContext null
            dir.mkdirs()
            val stamp = checkNotNull(stampFmt.get()).format(Date())
            val file  = dir.resolve("animelist_backup_$stamp.json")
            writeAtomically(file, serializeAll().toString(2))
            file.absolutePath
        } catch (e: Exception) { null }
    }

    suspend fun importFromUri(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        try {
            val stream = ctx.contentResolver.openInputStream(uri)
                ?: return@withContext ImportResult.CannotOpenFile
            val text = stream.use { it.readLimited(MAX_JSON_BYTES) }.toString(Charsets.UTF_8)
            ImportResult.Success(doImport(text))
        } catch (e: org.json.JSONException) {
            ImportResult.InvalidFormat
        } catch (e: IllegalArgumentException) {
            ImportResult.InvalidFormat
        } catch (e: Exception) {
            ImportResult.UnknownError(e.message)
        }
    }

    suspend fun importFromFile(path: String): ImportResult = withContext(Dispatchers.IO) {
        try {
            ImportResult.Success(doImport(File(path).readText()))
        } catch (e: org.json.JSONException) {
            ImportResult.InvalidFormat
        } catch (e: IllegalArgumentException) {
            ImportResult.InvalidFormat
        } catch (e: Exception) {
            ImportResult.UnknownError(e.message)
        }
    }

    /**
     * JSON-only restore: no artwork travels with it, so rows get fresh ids (old `<id>.jpg` files
     * can never be mistaken for theirs) and their images are fetched again. Returns the anime count.
     */
    private suspend fun doImport(jsonText: String): Int {
        val parsed = parseBackup(jsonText, keepIds = false)
        db.withTransaction {
            dao.replaceAll(parsed.items)
            sepDao.replaceAll(parsed.separators)
        }
        return parsed.items.size
    }

    /** Pure parse — throws on malformed input and touches nothing. */
    private fun parseBackup(jsonText: String, keepIds: Boolean): ParsedBackup {
        val trimmed = jsonText.trimStart()
        val (items, seps) = if (trimmed.startsWith('{')) {
            // v2 backup: root is a JSONObject with "items" and "separators" arrays
            val root = JSONObject(jsonText)
            val itemsArr = root.optJSONArray("items") ?: JSONArray()
            val sepsArr  = root.optJSONArray("separators") ?: JSONArray()
            val items = (0 until itemsArr.length()).map { parseAnimeItem(itemsArr.getJSONObject(it)) }
            val seps  = (0 until sepsArr.length()).map { i ->
                val o = sepsArr.getJSONObject(i)
                TierSeparator(
                    id = 0,
                    listType = ListType.valueOf(o.getString("listType")),
                    position = o.getInt("position"),
                    label    = o.getString("label")
                )
            }
            items to seps
        } else {
            // v1 backup: root is a JSONArray, may contain isSeparator items
            val arr   = JSONArray(jsonText)
            val items = mutableListOf<AnimeItem>()
            val seps  = mutableListOf<TierSeparator>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.optBoolean("isSeparator", false)) {
                    seps.add(TierSeparator(
                        id = 0,
                        listType = ListType.valueOf(o.getString("listType")),
                        position = o.getInt("position"),
                        label    = o.getString("title")
                    ))
                } else {
                    items.add(parseAnimeItem(o))
                }
            }
            items to seps
        }
        // Ids are kept only when every one is usable; a single gap or duplicate would abort the
        // insert, so such files fall back to fresh ids (and lose only the image mapping).
        val ids = items.map { it.id }
        val idsUsable = keepIds && ids.all { it > 0 } && ids.toSet().size == ids.size
        return ParsedBackup(if (idsUsable) items else items.map { it.copy(id = 0) }, seps)
    }

    private fun parseAnimeItem(o: JSONObject) = AnimeItem(
        id              = o.optLong("id", 0L),
        title           = o.getString("title"),
        position        = o.getInt("position"),
        listType        = ListType.valueOf(o.getString("listType")),
        backdropUrl     = o.optString("backdropUrl").takeIf { it.isNotEmpty() && it != "null" },
        malId           = if (o.isNull("malId")) null else o.optInt("malId"),
        imageOffsetX    = o.optDouble("imageOffsetX", 0.5).toFloat(),
        imageOffsetY    = o.optDouble("imageOffsetY", 0.5).toFloat(),
        localImagePath  = null,
        isOngoing       = if (o.isNull("isOngoing")) null else o.optBoolean("isOngoing"),
        titleEn         = o.optString("titleEn").takeIf { it.isNotEmpty() && it != "null" },
        titleJp         = o.optString("titleJp").takeIf { it.isNotEmpty() && it != "null" },
        episodesAired   = if (o.isNull("episodesAired")) null else o.optInt("episodesAired"),
        totalEpisodes   = if (o.isNull("totalEpisodes")) null else o.optInt("totalEpisodes"),
        episodeDuration = if (o.isNull("episodeDuration")) null else o.optInt("episodeDuration"),
        tierLabel       = o.optString("tierLabel").takeIf { it.isNotEmpty() && it != "null" },
        isVisibleToAi   = o.optBoolean("isVisibleToAi", true),
        enjoymentRating = if (o.has("enjoymentRating")) {
            o.optInt("enjoymentRating", 0)
                .takeIf { it in EnjoymentRating.MIN..EnjoymentRating.MAX }
        } else {
            PersonalRatings.find(
                ListType.valueOf(o.getString("listType")),
                o.getString("title"),
            )
        },
        opinionNote     = if (o.has("opinionNote")) {
            o.optString("opinionNote").takeIf { it.isNotEmpty() && it != "null" }
        } else {
            OpinionNotes.find(
                ListType.valueOf(o.getString("listType")),
                o.getString("title"),
            )
        },
    )
}
