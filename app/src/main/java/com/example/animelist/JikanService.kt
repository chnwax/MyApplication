package com.example.animelist

import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class AnimeSearchResult(
    val malId: Int,
    val titleEn: String,
    val titleJp: String,
    val imageUrl: String?,
    val episodes: Int?,
    val durationMin: Int?,
    val status: String,
    val year: Int?,
    val score: Double?
)

object JikanService {

    private const val UA = "AnimeListApp/1.0 (Android)"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    // Search

    suspend fun searchAnime(query: String, limit: Int = 10): List<AnimeSearchResult>? {
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        val url = "https://api.jikan.moe/v4/anime?q=$encoded&limit=$limit&sfw=true"
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", UA)
            .build()

        fun parseResults(body: String): List<AnimeSearchResult> {
            val root = JSONObject(body)
            val dataArr = root.optJSONArray("data") ?: return emptyList()
            return (0 until dataArr.length()).mapNotNull { i ->
                val a = dataArr.getJSONObject(i)
                val malId = a.optInt("mal_id", -1).takeIf { it > 0 } ?: return@mapNotNull null
                val titles = a.optJSONArray("titles")
                var titleEn = ""
                var titleJp = ""
                if (titles != null) {
                    for (t in 0 until titles.length()) {
                        val obj = titles.getJSONObject(t)
                        when (obj.optString("type")) {
                            "English"  -> titleEn = obj.optString("title", "")
                            "Japanese" -> titleJp = obj.optString("title", "")
                            "Default"  -> if (titleEn.isEmpty()) titleEn = obj.optString("title", "")
                        }
                    }
                }
                if (titleEn.isEmpty()) titleEn = a.optString("title", "")
                val imageUrl = a.optJSONObject("images")?.optJSONObject("jpg")
                    ?.optString("image_url")?.takeIf { it.isNotEmpty() && it != "null" }
                AnimeSearchResult(
                    malId       = malId,
                    titleEn     = titleEn,
                    titleJp     = titleJp,
                    imageUrl    = imageUrl,
                    episodes    = a.optInt("episodes", 0).takeIf { it > 0 },
                    durationMin = parseDurationMinutes(a.optString("duration", "")),
                    status      = a.optString("status", ""),
                    year        = a.optInt("year", 0).takeIf { it > 0 },
                    score       = a.optDouble("score", 0.0).takeIf { it > 0.0 }
                )
            }
        }

        return try {
            val resp1 = client.newCall(request).execute()
            val code1 = resp1.code
            val body1 = resp1.use { it.body?.string() }
            when {
                code1 == 200 && body1 != null -> parseResults(body1)
                code1 == 429 || code1 >= 500  -> {
                    delay(2500)
                    try {
                        client.newCall(request).execute().use { resp2 ->
                            if (!resp2.isSuccessful) null
                            else parseResults(resp2.body?.string() ?: return null)
                        }
                    } catch (e: Exception) { null }
                }
                else -> null
            }
        } catch (e: Exception) { null }
    }

    // Episode info

    suspend fun fetchEpisodeInfo(malId: Int): Triple<Int?, Int?, Boolean> {
        return try {
            val url = "https://api.jikan.moe/v4/anime/$malId"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .build()

            fun parseBody(body: String): Triple<Int?, Int?, Boolean> {
                val anime = JSONObject(body).optJSONObject("data")
                    ?: return Triple(null, null, false)
                val episodes = anime.optInt("episodes", 0).takeIf { it > 0 }
                val durationMin = parseDurationMinutes(anime.optString("duration", ""))
                val airing = anime.optBoolean("airing", false)
                return Triple(episodes, durationMin, airing)
            }

            val resp1 = client.newCall(request).execute()
            val code1 = resp1.code
            val body1 = resp1.use { it.body?.string() }

            when {
                code1 == 200 && body1 != null -> parseBody(body1)
                code1 == 429 || code1 >= 500  -> {
                    delay(2500)
                    client.newCall(request).execute().use { resp2 ->
                        if (!resp2.isSuccessful) Triple(null, null, false)
                        else parseBody(resp2.body?.string() ?: return Triple(null, null, false))
                    }
                }
                else -> Triple(null, null, false)
            }
        } catch (e: Exception) { Triple(null, null, false) }
    }

    suspend fun fetchAllSeasonsEpisodeInfo(malId: Int): Pair<Int, Int?> {
        val visited = mutableSetOf<Int>()
        var totalEpisodes = 0
        var duration: Int? = null
        var currentId = malId

        while (true) {
            if (!visited.add(currentId)) break
            try {
                val (eps, dur, _) = fetchEpisodeInfo(currentId)
                totalEpisodes += eps ?: 0
                if (duration == null && dur != null) duration = dur

                // Pause between episode-info call and relations call
                delay(350)

                val relUrl = "https://api.jikan.moe/v4/anime/$currentId/relations"
                val req = Request.Builder()
                    .url(relUrl)
                    .header("User-Agent", UA)
                    .build()

                fun parseRelations(body: String): Int? {
                    val arr = JSONObject(body).optJSONArray("data") ?: return null
                    var found: Int? = null
                    outer@ for (i in 0 until arr.length()) {
                        val rel = arr.getJSONObject(i)
                        if (rel.optString("relation") == "Sequel") {
                            val entries = rel.optJSONArray("entry") ?: continue
                            for (j in 0 until entries.length()) {
                                val e = entries.getJSONObject(j)
                                if (e.optString("type") == "anime") {
                                    found = e.optInt("mal_id", -1).takeIf { it > 0 && it !in visited }
                                    if (found != null) break@outer
                                }
                            }
                        }
                    }
                    return found
                }

                // Relations fetch with retry on 429/server errors
                val resp1 = client.newCall(req).execute()
                val code1 = resp1.code
                val body1 = resp1.use { it.body?.string() }

                val sequelId = when {
                    code1 == 200 && body1 != null -> parseRelations(body1)
                    code1 == 429 || code1 >= 500  -> {
                        delay(2500)
                        try {
                            client.newCall(req).execute().use { resp2 ->
                                if (!resp2.isSuccessful) null
                                else parseRelations(resp2.body?.string() ?: return@use null)
                            }
                        } catch (ex: Exception) { null }
                    }
                    else -> null
                } ?: break

                // Longer pause before next season to respect rate limit
                delay(700)
                currentId = sequelId
            } catch (e: Exception) { break }
        }
        return Pair(totalEpisodes.takeIf { it > 0 } ?: 0, duration)
    }

    /**
     * Fetches the number of episodes actually listed in Jikan for [malId].
     * For ongoing anime this = episodes aired (community-updated).
     * Uses pagination.items.total from the episodes list endpoint.
     */
    suspend fun fetchEpisodesAiredCount(malId: Int): Int? {
        return try {
            val url = "https://api.jikan.moe/v4/anime/$malId/episodes"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .build()

            fun parseCount(body: String): Int? {
                val pagination = JSONObject(body).optJSONObject("pagination") ?: return null
                val items = pagination.optJSONObject("items") ?: return null
                val total: Int = items.optInt("total", 0)
                return if (total > 0) total else null
            }

            val resp1 = client.newCall(req).execute()
            val code1 = resp1.code
            val body1 = resp1.use { it.body?.string() }

            when {
                code1 == 200 && body1 != null -> parseCount(body1)
                code1 == 429 || code1 >= 500  -> {
                    delay(2500)
                    client.newCall(req).execute().use { resp2 ->
                        if (!resp2.isSuccessful) null
                        else parseCount(resp2.body?.string() ?: return null)
                    }
                }
                else -> null
            }
        } catch (e: Exception) { null }
    }

    // Backdrop

    /** Fetches MAL score (0.0–10.0) for a given malId, or null on failure. */
    suspend fun fetchScoreById(malId: Int): Double? {
        return try {
            val url = "https://api.jikan.moe/v4/anime/$malId"
            val request = Request.Builder().url(url).header("User-Agent", UA).build()
            fun parse(body: String?): Double? {
                val data = JSONObject(body ?: return null).optJSONObject("data") ?: return null
                val score = data.optDouble("score", 0.0)
                return if (score > 0.0) score else null
            }
            val resp = client.newCall(request).execute()
            val code = resp.code; val body = resp.use { it.body?.string() }
            when {
                code == 200 -> parse(body)
                code == 429 || code >= 500 -> {
                    delay(2000)
                    client.newCall(request).execute().use { r ->
                        if (!r.isSuccessful) null else parse(r.body?.string())
                    }
                }
                else -> null
            }
        } catch (e: Exception) { null }
    }

    suspend fun fetchSynopsis(malId: Int): String? {
        return try {
            val url = "https://api.jikan.moe/v4/anime/$malId"
            val request = Request.Builder().url(url).header("User-Agent", UA).build()
            fun parse(body: String?): String? {
                val data = JSONObject(body ?: return null).optJSONObject("data") ?: return null
                return data.optString("synopsis", "").takeIf { it.isNotEmpty() && it != "null" }
            }
            val resp = client.newCall(request).execute()
            val code = resp.code; val body = resp.use { it.body?.string() }
            when {
                code == 200 -> parse(body)
                code == 429 || code >= 500 -> {
                    delay(2500)
                    client.newCall(request).execute().use { r ->
                        if (!r.isSuccessful) null else parse(r.body?.string())
                    }
                }
                else -> null
            }
        } catch (e: Exception) { null }
    }

    suspend fun fetchStreamingSites(malId: Int): List<String> {
        return try {
            val url = "https://api.jikan.moe/v4/anime/$malId/streaming"
            val request = Request.Builder().url(url).header("User-Agent", UA).build()
            fun parse(body: String?): List<String> {
                val arr = JSONObject(body ?: return emptyList()).optJSONArray("data") ?: return emptyList()
                return (0 until arr.length()).mapNotNull { i ->
                    arr.getJSONObject(i).optString("name", "").takeIf { it.isNotEmpty() && it != "null" }
                }
            }
            val resp = client.newCall(request).execute()
            val code = resp.code; val body = resp.use { it.body?.string() }
            when {
                code == 200 -> parse(body)
                code == 429 || code >= 500 -> {
                    delay(2500)
                    client.newCall(request).execute().use { r ->
                        if (!r.isSuccessful) emptyList() else parse(r.body?.string())
                    }
                }
                else -> emptyList()
            }
        } catch (e: Exception) { emptyList() }
    }

    suspend fun fetchBackdropUrlById(malId: Int): String? {
        return try {
            val url = "https://api.jikan.moe/v4/anime/$malId"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .build()

            fun tryParse(body: String?): String? {
                val root = JSONObject(body ?: return null)
                val anime = root.optJSONObject("data") ?: return null
                return extractBestImageUrl(anime)
            }

            val resp1 = client.newCall(request).execute()
            val code1 = resp1.code
            val body1 = resp1.use { it.body?.string() }

            when {
                code1 == 200 -> tryParse(body1)
                code1 == 429 || code1 >= 500 -> {
                    delay(2000)
                    client.newCall(request).execute().use { resp2 ->
                        if (!resp2.isSuccessful) null else tryParse(resp2.body?.string())
                    }
                }
                else -> null
            }
        } catch (e: Exception) { null }
    }

    fun fetchBackdropUrl(title: String): String? {
        return try {
            val encoded = java.net.URLEncoder.encode(title, "UTF-8")
            val url = "https://api.jikan.moe/v4/anime?q=$encoded&limit=1&sfw=true"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val root = JSONObject(body)
                val dataArr = root.optJSONArray("data") ?: return null
                if (dataArr.length() == 0) return null
                extractBestImageUrl(dataArr.getJSONObject(0))
            }
        } catch (e: Exception) { null }
    }

    private fun extractBestImageUrl(anime: JSONObject): String? {
        return try {
            val trailerImages = anime.optJSONObject("trailer")?.optJSONObject("images")
            val maxRes = trailerImages?.optString("maximum_image_url")?.takeIf { it.isNotEmpty() && it != "null" }
            if (maxRes != null) return maxRes
            val hq = trailerImages?.optString("large_image_url")?.takeIf { it.isNotEmpty() && it != "null" }
            if (hq != null) return hq
            anime.optJSONObject("images")?.optJSONObject("jpg")
                ?.optString("large_image_url")?.takeIf { it.isNotEmpty() && it != "null" }
        } catch (e: Exception) { null }
    }

    // Ongoing status

    fun fetchOngoingInfo(title: String, malId: Int? = null): Pair<Boolean?, Int?> {
        return try {
            val url = if (malId != null) {
                "https://api.jikan.moe/v4/anime/$malId"
            } else {
                val encoded = java.net.URLEncoder.encode(title, "UTF-8")
                "https://api.jikan.moe/v4/anime?q=$encoded&limit=1&sfw=true"
            }
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return Pair(null, null)
                val body = response.body?.string() ?: return Pair(null, null)
                val root = JSONObject(body)
                val anime = if (malId != null) {
                    root.optJSONObject("data")
                } else {
                    root.optJSONArray("data")?.optJSONObject(0)
                } ?: return Pair(null, null)
                val airing = anime.optBoolean("airing", false)
                val episodes = anime.optInt("episodes", 0).takeIf { it > 0 }
                Pair(airing, episodes)
            }
        } catch (e: Exception) { Pair(null, null) }
    }

    fun fetchIsOngoing(title: String, malId: Int? = null): Boolean? =
        fetchOngoingInfo(title, malId).first

    // Utilities

    suspend fun downloadImageToFile(url: String, destFile: java.io.File): Boolean {
        suspend fun doDownload(): Boolean? {
            return try {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", UA)
                    .build()
                val response = client.newCall(request).execute()
                val code = response.code
                if (code == 429 || code >= 500) { response.close(); return null }
                if (!response.isSuccessful) { response.close(); return false }
                destFile.parentFile?.mkdirs()
                response.body?.byteStream()?.use { input ->
                    destFile.outputStream().buffered(8192).use { output ->
                        input.copyTo(output)
                    }
                }
                destFile.exists() && destFile.length() > 0
            } catch (e: Exception) { false }
        }

        return try {
            doDownload() ?: run {
                delay(2000)
                doDownload() ?: false
            }
        } catch (e: Exception) { false }
    }

    fun fetchMalIdByTitle(title: String): Int? {
        return try {
            val encoded = java.net.URLEncoder.encode(title, "UTF-8")
            val url = "https://api.jikan.moe/v4/anime?q=$encoded&limit=1&sfw=true"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val root = JSONObject(body)
                val data = root.optJSONArray("data") ?: return null
                if (data.length() == 0) return null
                data.getJSONObject(0).optInt("mal_id", -1).takeIf { it > 0 }
            }
        } catch (e: Exception) { null }
    }

    suspend fun fetchAllPictures(malId: Int): List<String> {
        return try {
            val url = "https://api.jikan.moe/v4/anime/$malId/pictures"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .build()

            fun parseBody(body: String): List<String> {
                val root = JSONObject(body)
                val data = root.optJSONArray("data") ?: return emptyList()
                val urls = mutableListOf<String>()
                for (i in 0 until data.length()) {
                    val obj = data.getJSONObject(i)
                    val jpgObj = obj.optJSONObject("jpg")
                    val webpObj = obj.optJSONObject("webp")
                    val url2 = jpgObj?.optString("large_image_url")?.takeIf { it.isNotEmpty() && it != "null" }
                        ?: jpgObj?.optString("image_url")?.takeIf { it.isNotEmpty() && it != "null" }
                        ?: webpObj?.optString("large_image_url")?.takeIf { it.isNotEmpty() && it != "null" }
                        ?: webpObj?.optString("image_url")?.takeIf { it.isNotEmpty() && it != "null" }
                    if (url2 != null) urls.add(url2)
                }
                return urls
            }

            val resp1 = client.newCall(request).execute()
            val code1 = resp1.code
            val body1 = resp1.use { it.body?.string() }

            when {
                code1 == 200 && body1 != null -> parseBody(body1)
                code1 == 429 || code1 >= 500  -> {
                    delay(2000)
                    client.newCall(request).execute().use { resp2 ->
                        if (!resp2.isSuccessful) emptyList()
                        else parseBody(resp2.body?.string() ?: return emptyList())
                    }
                }
                else -> emptyList()
            }
        } catch (e: Exception) { emptyList() }
    }

    suspend fun fetchAllCoversWithMain(malId: Int): List<String> {
        val result = mutableListOf<String>()
        try {
            val url = "https://api.jikan.moe/v4/anime/$malId"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .build()
            client.newCall(req).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body?.string() ?: return@use
                    val root = JSONObject(body)
                    val anime = root.optJSONObject("data") ?: return@use
                    anime.optJSONObject("images")?.optJSONObject("jpg")?.let { jpg ->
                        jpg.optString("large_image_url").takeIf { it.isNotEmpty() && it != "null" }?.let { result.add(it) }
                    }
                    anime.optJSONObject("trailer")?.optJSONObject("images")?.let { imgs ->
                        imgs.optString("maximum_image_url").takeIf { it.isNotEmpty() && it != "null" }?.let { result.add(it) }
                        imgs.optString("large_image_url").takeIf { it.isNotEmpty() && it != "null" }?.let { result.add(it) }
                    }
                }
            }
        } catch (_: Exception) {}
        delay(400)
        result.addAll(fetchAllPictures(malId))
        return result.distinct()
    }

    // Helpers

    /**
     * Parses Jikan duration strings:
     *   "24 min per ep"       -> 24
     *   "1 hr 30 min per ep"  -> 90
     *   "2 hr"                -> 120
     *   "105 min"             -> 105
     */
    fun parseDurationMinutes(raw: String): Int? {
        if (raw.isBlank() || raw == "Unknown") return null
        val hrMin = Regex("""(\d+)\s*hr.*?(\d+)\s*min""").find(raw)
        if (hrMin != null) {
            val hrs  = hrMin.groupValues[1].toIntOrNull() ?: 0
            val mins = hrMin.groupValues[2].toIntOrNull() ?: 0
            return (hrs * 60 + mins).takeIf { it > 0 }
        }
        val hrOnly = Regex("""(\d+)\s*hr""").find(raw)
        if (hrOnly != null) {
            return ((hrOnly.groupValues[1].toIntOrNull() ?: 0) * 60).takeIf { it > 0 }
        }
        val minOnly = Regex("""(\d+)\s*min""").find(raw)
        return minOnly?.groupValues?.get(1)?.toIntOrNull()
    }
}
