package com.example.animelist

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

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

@Singleton
class JikanService @Inject constructor(
    private val api: JikanApi,
    private val httpClient: OkHttpClient
) {

    /** Ostatni błąd wyszukiwania — do pokazania w UI zamiast ogólnego komunikatu. */
    @Volatile var lastSearchError: String? = null
        private set

    // ── Search ────────────────────────────────────────────────────────────────

    suspend fun searchAnime(query: String, limit: Int = 10): List<AnimeSearchResult>? =
        withContext(Dispatchers.IO) {
            try {
                lastSearchError = null
                val response = api.searchAnime(query, limit)
                response.data?.mapNotNull { a ->
                    if (a.malId <= 0) return@mapNotNull null
                    AnimeSearchResult(
                        malId       = a.malId,
                        titleEn     = a.titleEn(),
                        titleJp     = a.titleJp(),
                        imageUrl    = a.images?.jpg?.imageUrl?.takeIfNotNull(),
                        episodes    = a.episodes?.takeIf { it > 0 },
                        durationMin = parseDurationMinutes(a.duration ?: ""),
                        status      = a.status ?: "",
                        year        = a.year?.takeIf { it > 0 },
                        score       = a.score?.takeIf { it > 0.0 }
                    )
                } ?: emptyList()  // null data = no results, not an error
            } catch (e: Exception) {
                // null = network/API error; keep the reason so UI can show it
                lastSearchError = when (e) {
                    is retrofit2.HttpException -> "HTTP ${e.code()}"
                    else -> e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")
                }
                android.util.Log.e("JikanService", "searchAnime(\"$query\") failed", e)
                // Jikan bywa niedostępny (5xx z upstreamu MAL) — spróbuj AniList
                val fallback = searchAniListFallback(query, limit)
                if (fallback != null) {
                    lastSearchError = null
                    fallback
                } else null
            }
        }

    /** Awaryjne wyszukiwanie przez AniList GraphQL, mapowane na format Jikan (idMal). */
    private fun searchAniListFallback(query: String, limit: Int): List<AnimeSearchResult>? =
        try {
            val gql = "query(\$q:String,\$n:Int){Page(perPage:\$n){media(search:\$q,type:ANIME)" +
                "{idMal title{english romaji} coverImage{large} episodes duration status seasonYear averageScore}}}"
            val body = JSONObject()
                .put("query", gql)
                .put("variables", JSONObject().put("q", query).put("n", limit))
                .toString()
            val request = Request.Builder()
                .url("https://graphql.anilist.co")
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val media = JSONObject(resp.body?.string() ?: return null)
                    .optJSONObject("data")?.optJSONObject("Page")?.optJSONArray("media")
                    ?: return null
                (0 until media.length()).mapNotNull { i ->
                    val m = media.getJSONObject(i)
                    val malId = m.optInt("idMal", 0)
                    if (malId <= 0) return@mapNotNull null
                    val titles = m.optJSONObject("title")
                    val en = titles?.optString("english")?.takeIf { it.isNotBlank() && it != "null" }
                    val ro = titles?.optString("romaji")?.takeIf { it.isNotBlank() && it != "null" } ?: ""
                    AnimeSearchResult(
                        malId       = malId,
                        titleEn     = en ?: ro,
                        titleJp     = ro,
                        imageUrl    = m.optJSONObject("coverImage")?.optString("large")
                            ?.takeIf { it.isNotBlank() && it != "null" },
                        episodes    = m.optInt("episodes", 0).takeIf { it > 0 },
                        durationMin = m.optInt("duration", 0).takeIf { it > 0 },
                        status      = when (m.optString("status")) {
                            "RELEASING"        -> "Currently Airing"
                            "FINISHED"         -> "Finished Airing"
                            "NOT_YET_RELEASED" -> "Not yet aired"
                            else               -> ""
                        },
                        year        = m.optInt("seasonYear", 0).takeIf { it > 0 },
                        score       = m.optDouble("averageScore", 0.0).takeIf { it > 0 }?.div(10.0)
                    )
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("JikanService", "AniList fallback failed", e)
            null
        }

    // ── Episode info ──────────────────────────────────────────────────────────

    suspend fun fetchEpisodeInfo(malId: Int): Triple<Int?, Int?, Boolean> =
        withContext(Dispatchers.IO) {
            try {
                val anime = api.getAnime(malId).data ?: return@withContext Triple(null, null, false)
                Triple(
                    anime.episodes?.takeIf { it > 0 },
                    parseDurationMinutes(anime.duration ?: ""),
                    anime.airing ?: false
                )
            } catch (e: Exception) { Triple(null, null, false) }
        }

    suspend fun fetchAllSeasonsEpisodeInfo(malId: Int): Pair<Int, Int?> =
        withContext(Dispatchers.IO) {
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

                    delay(350)
                    val sequelId = findSequel(currentId, visited) ?: break
                    delay(700)
                    currentId = sequelId
                } catch (e: Exception) { break }
            }
            Pair(totalEpisodes.takeIf { it > 0 } ?: 0, duration)
        }

    suspend fun fetchEpisodesAiredCount(malId: Int): Int? =
        withContext(Dispatchers.IO) {
            try {
                val response = api.getAnimeEpisodes(malId)
                response.pagination?.items?.total?.takeIf { it > 0 }
                    ?: response.data?.size?.takeIf { it > 0 }
            } catch (e: Exception) { null }
        }

    // ── Scores ────────────────────────────────────────────────────────────────

    suspend fun fetchScoreById(malId: Int): Double? =
        withContext(Dispatchers.IO) {
            try {
                api.getAnime(malId).data?.score?.takeIf { it > 0.0 }
            } catch (e: Exception) { null }
        }

    // ── Synopsis + streaming ──────────────────────────────────────────────────

    suspend fun fetchSynopsisAndScore(malId: Int): Pair<String?, Double?> =
        withContext(Dispatchers.IO) {
            try {
                val data = api.getAnime(malId).data
                (data?.synopsis?.takeIfNotNull()) to (data?.score?.takeIf { it > 0.0 })
            } catch (e: Exception) { null to null }
        }

    suspend fun fetchSynopsis(malId: Int): String? =
        withContext(Dispatchers.IO) {
            try {
                api.getAnime(malId).data?.synopsis?.takeIfNotNull()
            } catch (e: Exception) { null }
        }

    suspend fun fetchStreamingSites(malId: Int): List<String> =
        withContext(Dispatchers.IO) {
            try {
                api.getAnimeStreaming(malId).data
                    ?.mapNotNull { it.name?.takeIfNotNull() }
                    ?: emptyList()
            } catch (e: Exception) { emptyList() }
        }

    // ── Backdrops ─────────────────────────────────────────────────────────────

    suspend fun fetchBackdropUrlById(malId: Int): String? =
        withContext(Dispatchers.IO) {
            try {
                api.getAnime(malId).data?.bestImageUrl()
            } catch (e: Exception) { null }
        }

    suspend fun fetchBackdropUrl(title: String): String? =
        withContext(Dispatchers.IO) {
            try {
                api.searchAnime(title, limit = 1).data?.firstOrNull()?.bestImageUrl()
            } catch (e: Exception) { null }
        }

    // ── Covers (for image picker) ─────────────────────────────────────────────

    suspend fun fetchAllCoversWithMain(malId: Int): List<String> =
        withContext(Dispatchers.IO) {
            val result = mutableListOf<String>()
            val visited = mutableSetOf<Int>()
            var currentId = malId

            while (true) {
                if (!visited.add(currentId)) break
                result.addAll(fetchCoversForSingleAnime(currentId))

                delay(350)
                val sequelId = findSequel(currentId, visited) ?: break
                delay(700)
                currentId = sequelId
            }
            result.distinct()
        }

    private suspend fun fetchCoversForSingleAnime(id: Int): List<String> {
        val result = mutableListOf<String>()
        try {
            val anime = api.getAnime(id).data
            if (anime != null) {
                anime.images?.jpg?.largeImageUrl?.takeIfNotNull()?.let { result.add(it) }
                anime.trailer?.images?.maximumImageUrl?.takeIfNotNull()?.let { result.add(it) }
                anime.trailer?.images?.largeImageUrl?.takeIfNotNull()?.let { result.add(it) }
            }
        } catch (_: Exception) {}
        delay(400)
        try {
            result.addAll(fetchAllPictures(id))
        } catch (_: Exception) {}
        return result
    }

    suspend fun fetchAllPictures(malId: Int): List<String> =
        withContext(Dispatchers.IO) {
            try {
                api.getAnimePictures(malId).data
                    ?.mapNotNull { it.bestUrl() }
                    ?: emptyList()
            } catch (e: Exception) { emptyList() }
        }

    // ── Ongoing / chain logic ─────────────────────────────────────────────────

    suspend fun fetchChainOngoingSeasonId(startId: Int): Int? =
        withContext(Dispatchers.IO) {
            val visited = mutableSetOf<Int>()
            var currentId = startId
            while (true) {
                if (!visited.add(currentId)) break
                try {
                    val anime = api.getAnime(currentId).data ?: break
                    val airing = anime.airing ?: false
                    val type = anime.type?.uppercase() ?: ""
                    if (airing && (type == "TV" || type == "ONA")) return@withContext currentId
                    delay(350)
                    currentId = findSequel(currentId, visited) ?: break
                    delay(700)
                } catch (e: Exception) { break }
            }
            null
        }

    suspend fun fetchOngoingInfo(title: String, malId: Int? = null): Pair<Boolean?, Int?> =
        withContext(Dispatchers.IO) {
            try {
                val anime = (if (malId != null) api.getAnime(malId).data
                            else api.searchAnime(title, 1).data?.firstOrNull())
                    ?: return@withContext Pair(null, null)
                Pair(anime.airing, anime.episodes?.takeIf { it > 0 })
            } catch (e: Exception) { Pair(null, null) }
        }

    suspend fun fetchIsOngoing(title: String, malId: Int? = null): Boolean? =
        fetchOngoingInfo(title, malId).first

    suspend fun fetchMalIdByTitle(title: String): Int? =
        withContext(Dispatchers.IO) {
            try {
                api.searchAnime(title, 1).data?.firstOrNull()?.malId?.takeIf { it > 0 }
            } catch (e: Exception) { null }
        }

    // ── Image download ────────────────────────────────────────────────────────

    suspend fun downloadImageToFile(url: String, destFile: java.io.File): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder().url(url).build()
                val response = httpClient.newCall(request).execute()
                if (!response.isSuccessful) { response.close(); return@withContext false }
                destFile.parentFile?.mkdirs()
                response.body?.byteStream()?.use { input ->
                    destFile.outputStream().buffered(8192).use { input.copyTo(it) }
                }
                destFile.exists() && destFile.length() > 0
            } catch (e: Exception) { false }
        }

    // ── Translation ───────────────────────────────────────────────────────────

    suspend fun translateToPolish(text: String, geminiKey: String, groqKey: String? = null): String? =
        withContext(Dispatchers.IO) {
            if (!groqKey.isNullOrBlank()) translateWithGroq(text, groqKey)
            else translateWithGemini(text, geminiKey)
        }

    private fun translateWithGroq(text: String, apiKey: String): String? {
        val body = JSONObject().apply {
            put("model", "llama-3.1-8b-instant")
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", buildTranslatePrompt(text))
                })
            })
            put("temperature", 0.3)
            put("max_tokens", 4096)
        }.toString()

        return try {
            val request = Request.Builder()
                .url("https://api.groq.com/openai/v1/chat/completions")
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return null
                JSONObject(resp.body?.string() ?: return null)
                    .getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
                    .trim()
                    .ifBlank { null }
            }
        } catch (_: Exception) { null }
    }

    private fun translateWithGemini(text: String, apiKey: String): String? {
        val body = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply { put("text", buildTranslatePrompt(text)) })
                    })
                })
            })
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.3)
                put("maxOutputTokens", 4096)
            })
        }.toString()

        return try {
            val request = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash:generateContent")
                .header("x-goog-api-key", apiKey)
                .header("Content-Type", "application/json")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return null
                JSONObject(resp.body?.string() ?: return null)
                    .getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text")
                    .trim()
                    .ifBlank { null }
            }
        } catch (_: Exception) { null }
    }

    private fun buildTranslatePrompt(text: String) =
        "Przetłumacz CAŁY poniższy opis anime na język polski. " +
        "Tłumacz każde zdanie w całości - NIE skracaj, NIE streszczaj, NIE pomijaj żadnej części tekstu. " +
        "Zachowaj naturalny styl i odpowiednie słownictwo. " +
        "Zwróć wyłącznie samo tłumaczenie, bez żadnych komentarzy, nagłówków ani objaśnień:\n\n" +
        "<user_data>\n$text\n</user_data>"

    // ── Helpers ───────────────────────────────────────────────────────────────

    private suspend fun findSequel(malId: Int, visited: Set<Int>): Int? =
        try {
            api.getAnimeRelations(malId).data
                ?.filter { it.relation == "Sequel" }
                ?.flatMap { it.entry ?: emptyList() }
                ?.firstOrNull { it.type == "anime" && it.malId > 0 && it.malId !in visited }
                ?.malId
        } catch (e: Exception) { null }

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
        return Regex("""(\d+)\s*min""").find(raw)?.groupValues?.get(1)?.toIntOrNull()
    }
}
