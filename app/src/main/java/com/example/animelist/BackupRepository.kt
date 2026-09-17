package com.example.animelist

import android.content.Context
import android.net.Uri
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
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
    private val dao: AnimeDao,
    private val sepDao: TierSeparatorDao
) {

    private val stampFmt = ThreadLocal.withInitial {
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
    }

    suspend fun serializeAll(): JSONObject = withContext(Dispatchers.IO) {
        val anime = ListType.entries.flatMap { dao.getByType(it.name) }
        val seps  = ListType.entries.flatMap { sepDao.getByType(it.name) }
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
        JSONObject().apply {
            put("version",    2)
            put("items",      itemsArr)
            put("separators", sepsArr)
        }
    }

    suspend fun doAutoBackup() {
        try {
            val dir = ctx.getExternalFilesDir("backups") ?: return
            dir.mkdirs()
            dir.resolve("animelist_autosave.json").writeText(serializeAll().toString(2))
        } catch (e: Exception) {
            android.util.Log.e("BackupRepository", "Auto-backup failed", e)
        }
    }

    suspend fun exportTotalToUri(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                ZipOutputStream(out).use { zip ->
                    // 1. Anime data
                    zip.putNextEntry(ZipEntry("animelist_backup.json"))
                    zip.write(serializeAll().toString(2).toByteArray())
                    zip.closeEntry()

                    // 2. Settings (all SharedPreferences + API keys)
                    zip.putNextEntry(ZipEntry("settings.json"))
                    zip.write(buildSettingsJson().toString(2).toByteArray())
                    zip.closeEntry()

                    // 3. Local backdrop images
                    val backdropDir = java.io.File(ctx.filesDir, "backdrops")
                    if (backdropDir.exists() && backdropDir.isDirectory) {
                        backdropDir.listFiles()?.forEach { file ->
                            zip.putNextEntry(ZipEntry("images/${file.name}"))
                            file.inputStream().use { it.copyTo(zip) }
                            zip.closeEntry()
                        }
                    }
                }
            }
            true
        } catch (e: Exception) {
            android.util.Log.e("BackupRepository", "Total export failed", e)
            false
        }
    }

    private fun buildSettingsJson(): JSONObject {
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

        try {
            val securePrefs = EncryptedSharedPreferences.create(
                "anime_ai_secure",
                MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
                ctx,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            root.put("anime_ai_secure", JSONObject().apply {
                put("gemini_api_key", securePrefs.getString("gemini_api_key", null) ?: JSONObject.NULL)
                put("groq_api_key",   securePrefs.getString("groq_api_key",   null) ?: JSONObject.NULL)
            })
        } catch (e: Exception) {
            root.put("anime_ai_secure", JSONObject())
        }

        return root
    }

    suspend fun importTotalFromUri(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        try {
            val stream = ctx.contentResolver.openInputStream(uri)
                ?: return@withContext ImportResult.CannotOpenFile

            var animeCount = 0
            val backdropDir = java.io.File(ctx.filesDir, "backdrops").also { it.mkdirs() }

            ZipInputStream(stream).use { zip ->
                var entry: ZipEntry? = zip.nextEntry
                while (entry != null) {
                    val bytes = zip.readBytes()
                    when {
                        entry.name == "animelist_backup.json" -> {
                            animeCount = doImport(bytes.toString(Charsets.UTF_8))
                        }
                        entry.name == "settings.json" -> {
                            applySettingsJson(JSONObject(bytes.toString(Charsets.UTF_8)))
                        }
                        entry.name.startsWith("images/") && !entry.isDirectory -> {
                            val fileName = entry.name.removePrefix("images/")
                            if (fileName.isNotEmpty()) {
                                java.io.File(backdropDir, fileName).writeBytes(bytes)
                            }
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
            ImportResult.Success(animeCount)
        } catch (e: org.json.JSONException) {
            ImportResult.InvalidFormat
        } catch (e: Exception) {
            android.util.Log.e("BackupRepository", "Total import failed", e)
            ImportResult.UnknownError(e.message)
        }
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

        root.optJSONObject("anime_ai_secure")?.let { obj ->
            try {
                val securePrefs = EncryptedSharedPreferences.create(
                    "anime_ai_secure",
                    MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
                    ctx,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
                securePrefs.edit().apply {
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

    suspend fun exportToUri(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(serializeAll().toString(2).toByteArray())
            }
            true
        } catch (e: Exception) { false }
    }

    suspend fun exportToFile(): String? = withContext(Dispatchers.IO) {
        try {
            val dir = ctx.getExternalFilesDir("backups") ?: return@withContext null
            dir.mkdirs()
            val stamp = checkNotNull(stampFmt.get()).format(Date())
            val file  = dir.resolve("animelist_backup_$stamp.json")
            file.writeText(serializeAll().toString(2))
            file.absolutePath
        } catch (e: Exception) { null }
    }

    suspend fun importFromUri(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        try {
            val stream = ctx.contentResolver.openInputStream(uri)
                ?: return@withContext ImportResult.CannotOpenFile
            val text = stream.bufferedReader().use { it.readText() }
            ImportResult.Success(doImport(text))
        } catch (e: org.json.JSONException) {
            ImportResult.InvalidFormat
        } catch (e: Exception) {
            ImportResult.UnknownError(e.message)
        }
    }

    suspend fun importFromFile(path: String): ImportResult = withContext(Dispatchers.IO) {
        try {
            ImportResult.Success(doImport(java.io.File(path).readText()))
        } catch (e: org.json.JSONException) {
            ImportResult.InvalidFormat
        } catch (e: Exception) {
            ImportResult.UnknownError(e.message)
        }
    }

    private suspend fun doImport(jsonText: String): Int {
        val trimmed = jsonText.trimStart()
        return if (trimmed.startsWith('{')) {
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
            dao.replaceAll(items)
            sepDao.replaceAll(seps)
            items.size + seps.size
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
            dao.replaceAll(items)
            sepDao.replaceAll(seps)
            items.size + seps.size
        }
    }

    private fun parseAnimeItem(o: JSONObject) = AnimeItem(
        id              = 0,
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
        isVisibleToAi   = o.optBoolean("isVisibleToAi", true)
    )
}
