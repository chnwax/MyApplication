package com.example.animelist

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import javax.inject.Inject
import javax.inject.Singleton

// Tenrai throttles at ~5 req/s (429 + `Retry-After: 1`). Sequential calls spaced
// 200 ms measured 0% 429 with margin for mobile jitter — the tightest safe spacing.
// Shared by every Tenrai-gated loop (JikanService chains, AnimeRepository bulk
// refreshes, AnimeViewModel auto-assign). Concurrent-pair sites use a multiple.
internal const val TENRAI_REQUEST_SPACING_MS = 200L

// Related manga entries walked when collecting cover art. Each one costs two spaced requests, so
// this is the cap that keeps the picker under a couple of seconds on a long-running series.
private const val MANGA_RELATION_LIMIT = 4

// Anime adaptations walked for landscape art. Berserk alone has seven, and they cost the same two
// spaced requests each, so only the first few are worth the wait.
private const val MANGA_ADAPTATION_LIMIT = 4

// Covers taken from MangaDex. It publishes every volume of every localised edition — 118 of them
// for Berserk — so this caps what the picker renders in one row, not what is available.
private const val MANGADEX_COVER_LIMIT = 24

// Backdrops are a few hundred KB; anything near this is not artwork the app should keep on disk.
private const val MAX_IMAGE_BYTES = 15L * 1024 * 1024
private val NON_IMAGE_SUBTYPES = setOf("json", "html", "xhtml+xml", "xml", "javascript")

// MAL appends a size letter before the extension: `157897l.jpg` is 422x600, `157897.jpg` is the
// same art at 225x320. Stripping it is what lets the two fold into one entry.
private val MAL_SIZE_SUFFIX = Regex("(?<=\\d)[tlv]$")

/**
 * The piece of art a URL points at, ignoring which size or format of it was requested.
 *
 * Both hosts serve one cover under several URLs: MAL as `157897l.jpg` / `157897.jpg` /
 * `157897l.webp`, AniList as the same filename under `cover/large/` and `cover/medium/`. The
 * filename minus size suffix and extension is the part that actually identifies the image.
 */
private fun String.artKey(): String {
    val file = substringBefore('?').substringAfterLast('/')
    return file.substringBeforeLast('.', file).replace(MAL_SIZE_SUFFIX, "")
}

/**
 * [distinct] by artwork rather than by URL. Keeps the first URL seen for each image, so callers
 * control which size survives by emitting the largest one first.
 */
private fun List<String>.distinctArt(): List<String> {
    val seen = HashSet<String>()
    return filter { seen.add(it.artKey()) }
}

private val TANUKI_DETAIL_PATH = Regex("/strony/manga/\\d+-[^/]+/?")
private val TANUKI_RESULTS_TABLE = Regex(
    "<table class=\\\"animelist strippedlist\\\"[\\s\\S]*?</table>"
)
private val TANUKI_RESULT_LINK = Regex(
    "<a\\s+href=\\\"(/strony/manga/\\d+-[^\\\"]+)\\\"[^>]*>\\s*([^<]+?)\\s*</a>"
)

private fun decodeBasicHtml(value: String): String = value
    .replace("&amp;", "&")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("&apos;", "'")

private fun normalizeTitle(value: String): String = Normalizer
    .normalize(value, Normalizer.Form.NFD)
    .replace("\\p{Mn}+".toRegex(), "")
    .lowercase()
    .replace("[^\\p{L}\\p{N}]".toRegex(), "")

data class AnimeSearchResult(
    val malId: Int,
    val titleEn: String,
    val titleJp: String,
    val imageUrl: String?,
    val episodes: Int?,
    val durationMin: Int?,
    val status: String,
    val year: Int?,
    val score: Double?,
    /** Manga hit — `episodes` holds the chapter count and there is no duration. */
    val isManga: Boolean = false
)

data class MangaDetails(
    val synopsis: String?,
    val score: Double?,
    val volumes: Int?
)

enum class PolishEditionStatus { AVAILABLE, UNAVAILABLE, UNKNOWN }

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
                searchMedia(query, limit).map { m ->
                    AnimeSearchResult(
                        malId       = m.malId,
                        titleEn     = m.titleEn,
                        titleJp     = m.titleJp,
                        imageUrl    = m.imageUrl,
                        episodes    = m.episodes,
                        durationMin = m.durationMin,
                        status      = m.status,
                        year        = m.year,
                        score       = m.score
                    )
                }
            } catch (e: Exception) {
                lastSearchError = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")
                android.util.Log.e("JikanService", "searchAnime(\"$query\") failed", e)
                null
            }
        }

    /** Manga search — Tenrai `/manga` primary, AniList `type:MANGA` fallback. */
    suspend fun searchManga(query: String, limit: Int = 10): List<AnimeSearchResult>? =
        withContext(Dispatchers.IO) {
            try {
                lastSearchError = null
                val tenrai = try { api.searchManga(query, limit).data } catch (_: Exception) { null }
                if (!tenrai.isNullOrEmpty()) {
                    tenrai.filter { it.malId > 0 }.map { m ->
                        AnimeSearchResult(
                            malId    = m.malId,
                            titleEn  = m.titleEn(),
                            titleJp  = m.titleJp(),
                            imageUrl = m.images?.jpg?.largeImageUrl?.takeIfNotNull()
                                ?: m.images?.jpg?.imageUrl?.takeIfNotNull(),
                            episodes    = m.chapters?.takeIf { it > 0 },
                            durationMin = null,
                            status      = if (m.publishing == true) "Currently Airing" else (m.status ?: ""),
                            year        = m.published?.prop?.from?.year?.takeIf { it > 0 },
                            score       = m.score?.takeIf { it > 0.0 },
                            isManga     = true
                        )
                    }
                } else aniSearchManga(query, limit)
            } catch (e: Exception) {
                lastSearchError = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")
                android.util.Log.e("JikanService", "searchManga(\"$query\") failed", e)
                null
            }
        }

    private fun aniSearchManga(query: String, limit: Int): List<AnimeSearchResult> {
        val fields = "idMal title{english romaji} coverImage{extraLarge large} " +
                     "chapters status averageScore startDate{year}"
        val q = "query(\$q:String,\$n:Int){Page(perPage:\$n){media(search:\$q,type:MANGA){$fields}}}"
        val data = aniPost(q, JSONObject().put("q", query).put("n", limit)) ?: return emptyList()
        val arr = data.optJSONObject("data")?.optJSONObject("Page")?.optJSONArray("media")
            ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val m = arr.getJSONObject(i)
            val malId = m.optInt("idMal", 0)
            if (malId <= 0) return@mapNotNull null
            val titles = m.optJSONObject("title")
            val en = titles?.optString("english").takeIfNotNull()
            val ro = titles?.optString("romaji").takeIfNotNull() ?: ""
            val cover = m.optJSONObject("coverImage")
            AnimeSearchResult(
                malId    = malId,
                titleEn  = en ?: ro,
                titleJp  = ro,
                imageUrl = cover?.optString("extraLarge").takeIfNotNull()
                    ?: cover?.optString("large").takeIfNotNull(),
                episodes    = m.optInt("chapters", 0).takeIf { it > 0 },
                durationMin = null,
                status      = if (m.optString("status") == "RELEASING") "Currently Airing" else "",
                year        = m.optJSONObject("startDate")?.optInt("year", 0)?.takeIf { it > 0 },
                score       = m.optDouble("averageScore", 0.0).takeIf { it > 0 }?.div(10.0),
                isManga     = true
            )
        }
    }

    /**
     * Wide banner for a manga, falling back to its cover art.
     *
     * Only AniList carries banners, but AniList also serves this app a 403 from time to time, and a
     * null here leaves the row with no artwork at all — which on the flat lists means the ambient
     * backdrop never comes up and the screen reads as a broken solid colour. So when AniList gives
     * nothing, take Tenrai's cover: not a banner, but the blur behind the list makes that moot.
     */
    suspend fun fetchMangaBackdropUrlById(malId: Int): String? = withContext(Dispatchers.IO) {
        try {
            val q = "query(\$id:Int){Media(idMal:\$id,type:MANGA)" +
                    "{bannerImage coverImage{extraLarge large}}}"
            val media = aniPost(q, JSONObject().put("id", malId))
                ?.optJSONObject("data")?.optJSONObject("Media")
            val fromAniList = media?.optString("bannerImage").takeIfNotNull()
                ?: media?.optJSONObject("coverImage")?.optString("extraLarge").takeIfNotNull()
                ?: media?.optJSONObject("coverImage")?.optString("large").takeIfNotNull()
            if (fromAniList != null) return@withContext fromAniList
        } catch (_: Exception) {}
        try {
            api.getManga(malId).data?.images?.urls()?.firstOrNull()
        } catch (e: Exception) { null }
    }

    /**
     * Title-only manga lookup for rows imported as plain text (no MAL id yet). Goes through the
     * manga search so a manga row never borrows an anime's artwork for the same title.
     */
    suspend fun fetchMangaBackdropUrl(title: String): String? = withContext(Dispatchers.IO) {
        val hit = searchManga(title, 1)?.firstOrNull() ?: return@withContext null
        delay(TENRAI_REQUEST_SPACING_MS)
        fetchMangaBackdropUrlById(hit.malId) ?: hit.imageUrl
    }

    // ── AniList data source (replaces Jikan public API, discontinued 2026-10-01) ─
    // All metadata now comes from AniList GraphQL (free, no key, exposes idMal so
    // the app's MAL-id keying is preserved). Media is queried by idMal; search
    // returns a Page. One query pulls every field the app needs — including
    // relations (for the sequel chain) and streaming links.

    private data class AniMedia(
        val malId: Int,
        val titleEn: String,
        val titleJp: String,
        val imageUrl: String?,
        val bannerImage: String?,
        val episodes: Int?,
        val durationMin: Int?,
        val status: String,
        val airing: Boolean,
        val year: Int?,
        val score: Double?,
        val synopsis: String?,
        val format: String,
        val airedEpisodes: Int?,
        val streaming: List<String>,
        val sequelMalId: Int?,
        val pictures: List<String>
    )

    private val aniFields =
        "idMal title{english romaji} coverImage{extraLarge large} bannerImage " +
        "episodes duration status averageScore description(asHtml:false) " +
        "seasonYear startDate{year} format nextAiringEpisode{episode} " +
        "externalLinks{site type} " +
        "relations{edges{relationType node{idMal type format}}}"

    private fun aniPost(query: String, variables: JSONObject): JSONObject? {
        val body = JSONObject().put("query", query).put("variables", variables).toString()
        val request = Request.Builder()
            .url("https://graphql.anilist.co")
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        httpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) {
                // Silent nulls here are indistinguishable from "no such title", which is how an
                // AniList-wide 403 went unnoticed until the manga cover picker came up empty.
                android.util.Log.w("JikanService", "AniList HTTP ${resp.code} — falling back")
                return null
            }
            return JSONObject(resp.body?.string() ?: return null)
        }
    }

    private fun stripHtml(s: String?): String? =
        s?.replace(Regex("<[^>]+>"), "")?.replace("&mdash;", "—")?.trim()
            ?.takeIf { it.isNotBlank() && it != "null" }

    private fun parseAniMedia(m: JSONObject): AniMedia? {
        val malId = m.optInt("idMal", 0)
        if (malId <= 0) return null
        val titles = m.optJSONObject("title")
        val en = titles?.optString("english")?.takeIf { it.isNotBlank() && it != "null" }
        val ro = titles?.optString("romaji")?.takeIf { it.isNotBlank() && it != "null" } ?: ""
        val cover = m.optJSONObject("coverImage")
        val img = cover?.optString("extraLarge")?.takeIf { it.isNotBlank() && it != "null" }
            ?: cover?.optString("large")?.takeIf { it.isNotBlank() && it != "null" }
        val banner = m.optString("bannerImage").takeIf { it.isNotBlank() && it != "null" }
        val statusRaw = m.optString("status")
        val status = when (statusRaw) {
            "RELEASING"        -> "Currently Airing"
            "FINISHED"         -> "Finished Airing"
            "NOT_YET_RELEASED" -> "Not yet aired"
            else               -> ""
        }
        val eps = m.optInt("episodes", 0).takeIf { it > 0 }
        val nextEp = m.optJSONObject("nextAiringEpisode")?.optInt("episode", 0)?.takeIf { it > 0 }
        val aired = when {
            nextEp != null          -> nextEp - 1
            statusRaw == "FINISHED" -> eps
            else                    -> null
        }
        val year = m.optInt("seasonYear", 0).takeIf { it > 0 }
            ?: m.optJSONObject("startDate")?.optInt("year", 0)?.takeIf { it > 0 }
        val streaming = m.optJSONArray("externalLinks")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val l = arr.getJSONObject(i)
                if (l.optString("type") == "STREAMING")
                    l.optString("site").takeIf { it.isNotBlank() && it != "null" } else null
            }
        } ?: emptyList()
        val sequel = m.optJSONObject("relations")?.optJSONArray("edges")?.let { edges ->
            (0 until edges.length()).mapNotNull { i ->
                val e = edges.getJSONObject(i)
                if (e.optString("relationType") == "SEQUEL") {
                    val node = e.optJSONObject("node")
                    if (node?.optString("type") == "ANIME")
                        node.optInt("idMal", 0).takeIf { it > 0 } else null
                } else null
            }.firstOrNull()
        }
        return AniMedia(
            malId = malId, titleEn = en ?: ro, titleJp = ro,
            imageUrl = img, bannerImage = banner,
            episodes = eps, durationMin = m.optInt("duration", 0).takeIf { it > 0 },
            status = status, airing = statusRaw == "RELEASING", year = year,
            score = m.optDouble("averageScore", 0.0).takeIf { it > 0 }?.div(10.0),
            synopsis = stripHtml(m.optString("description")),
            format = m.optString("format").takeIf { it.isNotBlank() && it != "null" }?.uppercase() ?: "",
            airedEpisodes = aired, streaming = streaming, sequelMalId = sequel,
            pictures = listOfNotNull(img, banner).distinct()
        )
    }

    private fun aniMediaByMalId(malId: Int): AniMedia? {
        val q = "query(\$id:Int){Media(idMal:\$id,type:ANIME){$aniFields}}"
        val data = aniPost(q, JSONObject().put("id", malId)) ?: return null
        val media = data.optJSONObject("data")?.optJSONObject("Media") ?: return null
        return parseAniMedia(media)
    }

    private fun aniSearchMedia(query: String, limit: Int): List<AniMedia> {
        val q = "query(\$q:String,\$n:Int){Page(perPage:\$n){media(search:\$q,type:ANIME){$aniFields}}}"
        val data = aniPost(q, JSONObject().put("q", query).put("n", limit)) ?: return emptyList()
        val arr = data.optJSONObject("data")?.optJSONObject("Page")?.optJSONArray("media")
            ?: return emptyList()
        return (0 until arr.length()).mapNotNull { parseAniMedia(arr.getJSONObject(it)) }
    }

    // ── Unified source: Tenrai (native MAL, Jikan v4 schema) primary, AniList
    //    fallback. Tenrai comes through the `api` Retrofit client (base URL now
    //    points at api.tenrai.org/v1). If it errors, we drop to AniList so the
    //    app keeps working if Tenrai — like Jikan before it — goes down.

    private fun JikanAnime.toAniMedia(sequelMalId: Int?): AniMedia = AniMedia(
        malId       = malId,
        titleEn     = titleEn(),
        titleJp     = titleJp(),
        imageUrl    = images?.jpg?.imageUrl?.takeIfNotNull(),
        bannerImage = null,                       // Jikan/Tenrai has no banner image
        episodes    = episodes?.takeIf { it > 0 },
        durationMin = parseDurationMinutes(duration ?: ""),
        status      = status ?: "",
        airing      = airing ?: false,
        year        = year?.takeIf { it > 0 },
        score       = score?.takeIf { it > 0.0 },
        synopsis    = synopsis?.takeIfNotNull(),
        format      = type?.uppercase() ?: "",
        airedEpisodes = null,                     // filled by fetchEpisodesAiredCount
        streaming   = emptyList(),                // filled by fetchStreamingSites
        sequelMalId = sequelMalId,
        pictures    = listOfNotNull(
            images?.jpg?.largeImageUrl?.takeIfNotNull(),
            trailer?.images?.maximumImageUrl?.takeIfNotNull()
        )
    )

    private suspend fun tenraiSequel(malId: Int): Int? =
        try {
            api.getAnimeRelations(malId).data
                ?.filter { it.relation == "Sequel" }
                ?.flatMap { it.entry ?: emptyList() }
                ?.firstOrNull { it.type == "anime" && it.malId > 0 }
                ?.malId
        } catch (e: Exception) { null }

    /** Media by MAL id: Tenrai primary, AniList fallback. */
    private suspend fun mediaByMalId(malId: Int, withSequel: Boolean = false): AniMedia? {
        try {
            val a = api.getAnime(malId).data
            if (a != null && a.malId > 0) {
                val sequel = if (withSequel) tenraiSequel(malId) else null
                return a.toAniMedia(sequel)
            }
        } catch (_: Exception) {}
        return aniMediaByMalId(malId)
    }

    /** Search: Tenrai primary, AniList fallback. */
    private suspend fun searchMedia(query: String, limit: Int): List<AniMedia> {
        try {
            val list = api.searchAnime(query, limit).data
            if (!list.isNullOrEmpty())
                return list.mapNotNull { if (it.malId > 0) it.toAniMedia(null) else null }
        } catch (_: Exception) {}
        return aniSearchMedia(query, limit)
    }

    // ── Episode info ──────────────────────────────────────────────────────────

    suspend fun fetchEpisodeInfo(malId: Int): Triple<Int?, Int?, Boolean> =
        withContext(Dispatchers.IO) {
            try {
                val m = mediaByMalId(malId) ?: return@withContext Triple(null, null, false)
                Triple(m.episodes, m.durationMin, m.airing)
            } catch (e: Exception) { Triple(null, null, false) }
        }

    suspend fun fetchAllSeasonsEpisodeInfo(malId: Int): Pair<Int, Int?> =
        withContext(Dispatchers.IO) {
            val visited = mutableSetOf<Int>()
            var totalEpisodes = 0
            var duration: Int? = null
            var currentId: Int? = malId

            while (currentId != null) {
                if (!visited.add(currentId)) break
                val m = try { mediaByMalId(currentId, withSequel = true) } catch (e: Exception) { null } ?: break
                totalEpisodes += m.episodes ?: 0
                if (duration == null) duration = m.durationMin
                delay(TENRAI_REQUEST_SPACING_MS)
                currentId = m.sequelMalId?.takeIf { it !in visited }
            }
            Pair(totalEpisodes, duration)
        }

    suspend fun fetchEpisodesAiredCount(malId: Int): Int? =
        withContext(Dispatchers.IO) {
            // Tenrai: episodes endpoint gives an exact aired count (pagination total).
            try {
                val n = api.getAnimeEpisodes(malId)
                val c = n.pagination?.items?.total?.takeIf { it > 0 } ?: n.data?.size?.takeIf { it > 0 }
                if (c != null) return@withContext c
            } catch (_: Exception) {}
            // AniList: nextAiringEpisode - 1 (or total episodes if finished).
            try { aniMediaByMalId(malId)?.airedEpisodes?.takeIf { it > 0 } } catch (e: Exception) { null }
        }

    // ── Scores ────────────────────────────────────────────────────────────────

    suspend fun fetchScoreById(malId: Int): Double? =
        withContext(Dispatchers.IO) {
            try {
                mediaByMalId(malId)?.score?.takeIf { it > 0.0 }
            } catch (e: Exception) { null }
        }

    // ── Synopsis + streaming ──────────────────────────────────────────────────

    suspend fun fetchSynopsisAndScore(malId: Int): Pair<String?, Double?> =
        withContext(Dispatchers.IO) {
            try {
                val m = mediaByMalId(malId)
                (m?.synopsis) to (m?.score?.takeIf { it > 0.0 })
            } catch (e: Exception) { null to null }
        }

    /**
     * Manga counterpart of [fetchSynopsisAndScore]. Manga ids live in their own namespace, so
     * feeding one to the anime endpoint either 404s or — worse — returns an unrelated show. Tenrai
     * `/manga/{id}` is primary; AniList `Media(type:MANGA)` is the fallback, same shape as the
     * anime path.
     */
    suspend fun fetchMangaDetails(malId: Int): MangaDetails =
        withContext(Dispatchers.IO) {
            try {
                val m = api.getManga(malId).data
                if (m != null && m.malId > 0) {
                    return@withContext MangaDetails(
                        synopsis = m.synopsis?.takeIfNotNull(),
                        score    = m.score?.takeIf { it > 0.0 },
                        volumes  = m.volumes?.takeIf { it > 0 }
                    )
                }
            } catch (_: Exception) {}
            try {
                val q = "query(\$id:Int){Media(idMal:\$id,type:MANGA)" +
                        "{description(asHtml:false) averageScore volumes}}"
                val media = aniPost(q, JSONObject().put("id", malId))
                    ?.optJSONObject("data")?.optJSONObject("Media")
                    ?: return@withContext MangaDetails(null, null, null)
                MangaDetails(
                    synopsis = stripHtml(media.optString("description")),
                    score    = media.optDouble("averageScore", 0.0)
                        .takeIf { it > 0 }?.div(10.0),
                    volumes  = media.optInt("volumes", 0).takeIf { it > 0 }
                )
            } catch (e: Exception) { MangaDetails(null, null, null) }
        }

    suspend fun fetchMangaSynopsisAndScore(malId: Int): Pair<String?, Double?> {
        val details = fetchMangaDetails(malId)
        return details.synopsis to details.score
    }

    /**
     * Tanuki tracks Polish print releases separately from the original publication. It has no
     * public JSON API, so read only the two factual fields from its public manga page. A missing
     * Tanuki entry is UNKNOWN, never a guessed "no".
     */
    suspend fun fetchPolishEditionStatus(title: String): PolishEditionStatus =
        withContext(Dispatchers.IO) {
            val beforeColon = title.substringBefore(':').trim()
            val variants = (if (beforeColon.length >= 4 && beforeColon != title) {
                listOf(beforeColon, title)
            } else {
                listOf(title, beforeColon)
            } + title.substringBefore(" - ").trim()).filter { it.isNotBlank() }.distinct()
            for (variant in variants) {
                val status = fetchPolishEditionStatusOnce(variant)
                if (status != PolishEditionStatus.UNKNOWN) return@withContext status
            }
            PolishEditionStatus.UNKNOWN
        }

    private fun fetchPolishEditionStatusOnce(title: String): PolishEditionStatus = try {
        val searchUrl = "https://manga.tanuki.pl/strony/manga/lista/".toHttpUrl()
            .newBuilder()
            .addQueryParameter("title", title)
            .build()
        val searchRequest = Request.Builder()
            .url(searchUrl)
            .header("User-Agent", "AnimeApp/1.0 (manga metadata lookup)")
            .build()
        httpClient.newCall(searchRequest).execute().use { response ->
            if (!response.isSuccessful) return PolishEditionStatus.UNKNOWN
            val searchBody = response.body?.string() ?: return PolishEditionStatus.UNKNOWN
            val finalPath = response.request.url.encodedPath
            if (TANUKI_DETAIL_PATH.matches(finalPath)) {
                return parseTanukiPolishEdition(searchBody)
            }

            val path = findTanukiMangaPath(searchBody, title)
                ?: return PolishEditionStatus.UNKNOWN
            val detailRequest = Request.Builder()
                .url("https://manga.tanuki.pl$path")
                .header("User-Agent", "AnimeApp/1.0 (manga metadata lookup)")
                .build()
            httpClient.newCall(detailRequest).execute().use { detailResponse ->
                if (!detailResponse.isSuccessful) return PolishEditionStatus.UNKNOWN
                parseTanukiPolishEdition(
                    detailResponse.body?.string() ?: return PolishEditionStatus.UNKNOWN
                )
            }
        }
    } catch (_: Exception) {
        PolishEditionStatus.UNKNOWN
    }

    internal fun parseTanukiPolishEdition(html: String): PolishEditionStatus {
        if (!html.contains("<div class=\"sitem\">")) return PolishEditionStatus.UNKNOWN
        return if (html.contains("Wydanie polskie:")) {
            PolishEditionStatus.AVAILABLE
        } else {
            PolishEditionStatus.UNAVAILABLE
        }
    }

    internal fun findTanukiMangaPath(html: String, title: String): String? {
        val table = TANUKI_RESULTS_TABLE.find(html)?.value ?: return null
        val candidates = TANUKI_RESULT_LINK.findAll(table).map { match ->
            match.groupValues[1] to decodeBasicHtml(match.groupValues[2].trim())
        }.distinctBy { it.first }.toList()
        val normalizedTitle = normalizeTitle(title)
        return candidates.firstOrNull { normalizeTitle(it.second) == normalizedTitle }?.first
            ?: candidates.singleOrNull()?.first
    }

    suspend fun fetchSynopsis(malId: Int): String? =
        withContext(Dispatchers.IO) {
            try {
                mediaByMalId(malId)?.synopsis
            } catch (e: Exception) { null }
        }

    suspend fun fetchStreamingSites(malId: Int): List<String> =
        withContext(Dispatchers.IO) {
            try {
                val s = api.getAnimeStreaming(malId).data?.mapNotNull { it.name?.takeIfNotNull() }
                if (!s.isNullOrEmpty()) return@withContext s
            } catch (_: Exception) {}
            try { aniMediaByMalId(malId)?.streaming ?: emptyList() } catch (e: Exception) { emptyList() }
        }

    // ── Backdrops ─────────────────────────────────────────────────────────────

    suspend fun fetchBackdropUrlById(malId: Int): String? =
        withContext(Dispatchers.IO) {
            // Wide banner exists only on AniList; Tenrai has none. Try AniList
            // banner first, fall back to poster from Tenrai/AniList.
            try {
                aniMediaByMalId(malId)?.bannerImage?.let { return@withContext it }
            } catch (_: Exception) {}
            try {
                mediaByMalId(malId)?.let { it.bannerImage ?: it.imageUrl }
            } catch (e: Exception) { null }
        }

    suspend fun fetchBackdropUrl(title: String): String? =
        withContext(Dispatchers.IO) {
            try {
                aniSearchMedia(title, 1).firstOrNull()?.bannerImage?.let { return@withContext it }
            } catch (_: Exception) {}
            try {
                searchMedia(title, 1).firstOrNull()?.let { it.bannerImage ?: it.imageUrl }
            } catch (e: Exception) { null }
        }

    // ── Covers (for image picker) ─────────────────────────────────────────────
    // Walk the sequel chain; per season collect the base/trailer images plus
    // Tenrai's multi-picture endpoint (AniList cover+banner when Tenrai is down).

    suspend fun fetchAllCoversWithMain(malId: Int): List<String> =
        withContext(Dispatchers.IO) {
            val result = mutableListOf<String>()
            val visited = mutableSetOf<Int>()
            var currentId: Int? = malId

            while (currentId != null) {
                if (!visited.add(currentId)) break
                val m = try { mediaByMalId(currentId, withSequel = true) } catch (e: Exception) { null } ?: break
                result.addAll(m.pictures)
                delay(TENRAI_REQUEST_SPACING_MS)
                result.addAll(fetchAllPictures(currentId))
                delay(TENRAI_REQUEST_SPACING_MS)
                // AniList banner is absent from Tenrai data — pull it explicitly
                // so the picker always offers a wide banner option.
                val aniId = currentId
                runCatching { aniMediaByMalId(aniId)?.let { result.addAll(it.pictures) } }
                delay(TENRAI_REQUEST_SPACING_MS)
                currentId = m.sequelMalId?.takeIf { it !in visited }
            }
            result.distinct()
        }

    /**
     * Cover art for a manga and the manga it is related to.
     *
     * Tenrai first, AniList as the fallback — the same order the anime path uses. This used to be
     * AniList-only on the assumption that Tenrai had no manga pictures route; it does
     * (`/manga/{id}/pictures`), and it returns far more art than AniList's single cover + banner.
     * AniList also answers 403 often enough that an AniList-only path meant the manga picker was
     * usually empty while the anime one, carried by Tenrai, looked fine.
     */
    suspend fun fetchMangaCovers(malId: Int, title: String = ""): List<String> =
        withContext(Dispatchers.IO) {
            // All three sources every time. Tenrai carries the volume art — 20 pictures on a long
            // series — but never above MAL's 422x600, while AniList adds a 460x657 `extraLarge`
            // and the wide banner. Returning early on a non-empty Tenrai result hid those
            // whenever Tenrai answered at all, which is nearly always.
            //
            // Landscape art leads. Everything a manga entry publishes is a book cover, and a
            // portrait cover centre-cropped into a wide backdrop slot shows a strip of the middle
            // of the artwork — which is what made the picker's output look wrong rather than
            // merely sparse. Banners and adaptation stills are the only wide art a manga has, so
            // they go first and the covers stay on as the alternative.
            val wide     = fetchMangaWideArt(malId, title)
            val mangaDex = if (title.isBlank()) emptyList() else fetchMangaCoversFromMangaDex(title)
            val tenrai   = fetchMangaCoversFromTenrai(malId)
            val aniList  = fetchMangaCoversFromAniList(malId)
            (wide + mangaDex + tenrai + aniList).distinctArt()
        }

    /**
     * Landscape artwork for a manga: its own AniList banner plus the stills its anime adaptations
     * carry.
     *
     * A manga has no wide art of its own beyond the banner, but an adaptation's trailer thumbnail
     * is 1280x720 and an AniList banner is 1900x400 — both the shape a backdrop slot wants. This
     * is the same art the anime picker already offers, reached through the `Adaptation` relation.
     */
    private suspend fun fetchMangaWideArt(malId: Int, title: String): List<String> {
        val out = mutableListOf<String>()

        runCatching { aniBannerImage(malId, "MANGA") }.getOrNull()?.let(out::add)
        if (title.isNotBlank()) out.addAll(fetchMangaWideArtFromKitsu(title))

        for (id in mangaAdaptationIds(malId, title)) {
            runCatching {
                val trailer = api.getAnime(id).data?.trailer?.images
                // `maximumImageUrl` is YouTube's maxresdefault, which 404s on older uploads; the
                // 640x480 large is the one that always exists, so both are offered.
                trailer?.maximumImageUrl?.takeIfNotNull()?.let(out::add)
                trailer?.largeImageUrl?.takeIfNotNull()?.let(out::add)
            }
            delay(TENRAI_REQUEST_SPACING_MS)
            runCatching { aniBannerImage(id, "ANIME") }.getOrNull()?.let(out::add)
            delay(TENRAI_REQUEST_SPACING_MS)
        }
        return out.distinctArt()
    }

    /**
     * Kitsu's `coverImage` — landscape key art drawn for the manga itself.
     *
     * This is the piece the other sources have no equivalent of. MAL, Tenrai and MangaDex publish
     * volume covers and nothing else, and AniList gives one banner; Kitsu keeps a separate wide
     * illustration per entry, so a title with no anime adaptation still gets artwork that fits a
     * backdrop. Measured 3360x800 for Chainsaw Man, 1297x444 for Ajin, 1280x1005 for Fire Punch.
     *
     * `large` leads `original` because Kitsu's derivative is both wider and a fraction of the
     * weight — 109 KB against 380 KB on Chainsaw Man — and the picker loads a whole row at once.
     */
    private fun fetchMangaWideArtFromKitsu(title: String): List<String> = try {
        val url = "https://kitsu.io/api/edge/manga".toHttpUrl().newBuilder()
            .addQueryParameter("filter[text]", title)
            .addQueryParameter("page[limit]", "3")
            .build()
        val data = jsonGet(url, "Kitsu", "application/vnd.api+json")?.optJSONArray("data")
        val wanted = normalizeTitle(title)
        val out = mutableListOf<String>()
        if (data != null) for (i in 0 until data.length()) {
            val attrs = data.optJSONObject(i)?.optJSONObject("attributes") ?: continue
            if (!matchesMangaTitle(wanted, *kitsuTitles(attrs).toTypedArray())) continue
            val cover = attrs.optJSONObject("coverImage") ?: continue
            cover.optString("large").takeIfNotNull()?.let { out += it }
            cover.optString("original").takeIfNotNull()?.let { out += it }
        }
        out
    } catch (e: Exception) {
        android.util.Log.w("JikanService", "Kitsu wide art for \"$title\" failed", e)
        emptyList()
    }

    /** Canonical plus every localised title Kitsu lists, for the [matchesMangaTitle] check. */
    private fun kitsuTitles(attrs: JSONObject): List<String> {
        val out = mutableListOf<String>()
        attrs.optString("canonicalTitle").takeIfNotNull()?.let { out += it }
        attrs.optJSONObject("titles")?.let { t ->
            for (key in t.keys()) t.optString(key).takeIfNotNull()?.let { out += it }
        }
        return out
    }

    /** AniList's banner for an entry — the one wide image neither Tenrai nor MAL carries. */
    private fun aniBannerImage(malId: Int, type: String): String? {
        val q = "query(\$id:Int){Media(idMal:\$id,type:$type){bannerImage}}"
        val media = aniPost(q, JSONObject().put("id", malId))
            ?.optJSONObject("data")?.optJSONObject("Media") ?: return null
        return media.optString("bannerImage").takeIfNotNull()
    }

    /**
     * Volume art from MangaDex.
     *
     * The only source that clears MAL's ceiling: the `.512.jpg` derivative renders 512x728 against
     * MAL's 422x600 and AniList's 460x657, and a long series carries every volume of every
     * localised edition instead of a single cover. The derivative is deliberate rather than the
     * original upload — originals run to several megabytes each and the picker loads a whole row
     * of them at once.
     *
     * Matched on title because MangaDex's index carries no MAL id. The match is exact after
     * normalisation; a looser one answers a Berserk lookup with "Berserk Gaiden" art.
     */
    private fun fetchMangaCoversFromMangaDex(title: String): List<String> = try {
        val mangaId = findMangaDexId(title)
        if (mangaId == null) emptyList() else {
            val url = "https://api.mangadex.org/cover".toHttpUrl().newBuilder()
                .addQueryParameter("manga[]", mangaId)
                .addQueryParameter("limit", "100")
                .addQueryParameter("order[volume]", "asc")
                .build()
            val data = mangaDexGet(url)?.optJSONArray("data")
            val japanese = mutableListOf<String>()
            val other    = mutableListOf<String>()
            if (data != null) for (i in 0 until data.length()) {
                val attrs = data.optJSONObject(i)?.optJSONObject("attributes") ?: continue
                val file  = attrs.optString("fileName").takeIfNotNull() ?: continue
                // Japanese first — those are the original volume covers, and the rest are
                // translated editions and reprints of the same art.
                val bucket = if (attrs.optString("locale") == "ja") japanese else other
                bucket += "https://uploads.mangadex.org/covers/$mangaId/$file.512.jpg"
            }
            (japanese + other).take(MANGADEX_COVER_LIMIT)
        }
    } catch (e: Exception) {
        android.util.Log.w("JikanService", "MangaDex covers for \"$title\" failed", e)
        emptyList()
    }

    private fun findMangaDexId(title: String): String? {
        val url = "https://api.mangadex.org/manga".toHttpUrl().newBuilder()
            .addQueryParameter("title", title)
            .addQueryParameter("limit", "5")
            .build()
        val data = mangaDexGet(url)?.optJSONArray("data") ?: return null
        val wanted = normalizeTitle(title)
        for (i in 0 until data.length()) {
            val entry = data.optJSONObject(i) ?: continue
            val attrs = entry.optJSONObject("attributes") ?: continue
            if (mangaDexTitles(attrs).any { normalizeTitle(it) == wanted }) {
                return entry.optString("id").takeIfNotNull()
            }
        }
        return null
    }

    /** Every language variant MangaDex lists for an entry, main titles and alternates alike. */
    private fun mangaDexTitles(attrs: JSONObject): List<String> {
        val out = mutableListOf<String>()
        fun harvest(obj: JSONObject?) {
            obj ?: return
            for (key in obj.keys()) obj.optString(key).takeIfNotNull()?.let { out += it }
        }
        harvest(attrs.optJSONObject("title"))
        val alternates = attrs.optJSONArray("altTitles")
        if (alternates != null) for (i in 0 until alternates.length()) harvest(alternates.optJSONObject(i))
        return out
    }

    private fun mangaDexGet(url: HttpUrl): JSONObject? = jsonGet(url, "MangaDex")

    private fun jsonGet(url: HttpUrl, source: String, accept: String = "application/json"): JSONObject? {
        val request = Request.Builder()
            .url(url)
            .header("Accept", accept)
            .header("User-Agent", "AnimeApp/1.0 (manga metadata lookup)")
            .build()
        httpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) {
                android.util.Log.w("JikanService", "$source HTTP ${resp.code} for $url")
                return null
            }
            return JSONObject(resp.body?.string() ?: return null)
        }
    }

    /**
     * MAL ids of the anime made from a manga.
     *
     * The `Adaptation` relation is the reliable route where it is populated — Berserk lists seven
     * — but it frequently is not: Ajin's manga entry lists no anime at all while three Ajin anime
     * exist. So an empty relation falls back to searching the anime namespace for the same title.
     * The match is exact after normalisation, which is what stops a "Fire Punch" lookup from
     * coming back with "Punch Line" and hanging unrelated art off the entry.
     */
    private suspend fun mangaAdaptationIds(malId: Int, title: String): List<Int> {
        val related = runCatching {
            api.getMangaRelations(malId).data
                ?.flatMap { it.entry ?: emptyList() }
                ?.filter { it.type == "anime" && it.malId > 0 }
                ?.map { it.malId }
                ?.distinct()
        }.getOrNull().orEmpty()
        if (related.isNotEmpty()) return related.take(MANGA_ADAPTATION_LIMIT)
        if (title.isBlank()) return emptyList()

        delay(TENRAI_REQUEST_SPACING_MS)
        val wanted = normalizeTitle(title)
        return runCatching {
            api.searchAnime(title, 5).data
                ?.filter { it.malId > 0 && matchesMangaTitle(wanted, it.titleEn(), it.titleJp()) }
                ?.map { it.malId }
                ?.distinct()
        }.getOrNull().orEmpty().take(MANGA_ADAPTATION_LIMIT)
    }

    /**
     * True when an anime title names the same work as [wanted].
     *
     * Seasons are separate MAL entries titled "Ajin Part 2" and the like, so a prefix counts — but
     * only for titles long enough that the prefix means something. Below that a three-letter manga
     * would swallow every anime that happens to start with the same letters.
     */
    private fun matchesMangaTitle(wanted: String, vararg candidates: String?): Boolean =
        candidates.filterNotNull().map { normalizeTitle(it) }.any { candidate ->
            candidate == wanted || (wanted.length >= 4 && candidate.startsWith(wanted))
        }

    private suspend fun fetchMangaCoversFromTenrai(malId: Int): List<String> {
        val out = mutableListOf<String>()

        suspend fun collect(id: Int) {
            runCatching { api.getManga(id).data?.images?.let { out.addAll(it.urls()) } }
            delay(TENRAI_REQUEST_SPACING_MS)
            runCatching { api.getMangaPictures(id).data?.forEach { p -> p.bestUrl()?.let(out::add) } }
            delay(TENRAI_REQUEST_SPACING_MS)
        }

        collect(malId)

        // Sequels, side stories and alternate versions are separate MAL entries with their own art,
        // and the user often wants a volume cover from one of them. Capped so the picker stays
        // responsive — a long-running series can relate to a dozen entries.
        val related = runCatching {
            api.getMangaRelations(malId).data
                ?.flatMap { it.entry ?: emptyList() }
                ?.filter { it.type == "manga" && it.malId > 0 && it.malId != malId }
                ?.map { it.malId }
                ?.distinct()
                ?.take(MANGA_RELATION_LIMIT)
        }.getOrNull() ?: emptyList()

        for (id in related) collect(id)
        return out.distinctArt()
    }

    /**
     * Every distinct still the entry carries, largest first.
     *
     * `image_url` is `large_image_url` at 225x320 and the webp is the same picture again, so all
     * three used to take a slot in the picker and one of them looked visibly soft. [distinctArt]
     * folds them; listing the large jpg first is what makes the survivor the 422x600 copy. The
     * smaller ones stay in the list as a fallback for entries that only publish those.
     */
    private fun JikanImages.urls(): List<String> = listOfNotNull(
        jpg?.largeImageUrl.takeIfNotNull(),
        webp?.largeImageUrl.takeIfNotNull(),
        jpg?.imageUrl.takeIfNotNull()
    )

    private suspend fun fetchMangaCoversFromAniList(malId: Int): List<String> =
        withContext(Dispatchers.IO) {
            try {
                val art = "coverImage{extraLarge large} bannerImage"
                val q = "query(\$id:Int){Media(idMal:\$id,type:MANGA){$art relations{nodes{type $art}}}}"
                val media = aniPost(q, JSONObject().put("id", malId))
                    ?.optJSONObject("data")?.optJSONObject("Media") ?: return@withContext emptyList()

                val out = mutableListOf<String>()
                fun collect(node: JSONObject?) {
                    if (node == null) return
                    node.optString("bannerImage").takeIfNotNull()?.let { out += it }
                    node.optJSONObject("coverImage")?.let { c ->
                        c.optString("extraLarge").takeIfNotNull()?.let { out += it }
                        c.optString("large").takeIfNotNull()?.let { out += it }
                    }
                }
                collect(media)
                val related = media.optJSONObject("relations")?.optJSONArray("nodes")
                if (related != null) for (i in 0 until related.length()) {
                    val node = related.optJSONObject(i) ?: continue
                    if (node.optString("type") == "MANGA") collect(node)
                }
                out.distinctArt()
            } catch (e: Exception) {
                android.util.Log.e("JikanService", "fetchMangaCovers($malId) failed", e)
                emptyList()
            }
        }

    suspend fun fetchAllPictures(malId: Int): List<String> =
        withContext(Dispatchers.IO) {
            try {
                val p = api.getAnimePictures(malId).data?.mapNotNull { it.bestUrl() }
                if (!p.isNullOrEmpty()) return@withContext p
            } catch (_: Exception) {}
            try { aniMediaByMalId(malId)?.pictures ?: emptyList() } catch (e: Exception) { emptyList() }
        }

    // ── Ongoing / chain logic ─────────────────────────────────────────────────

    suspend fun fetchChainOngoingSeasonId(startId: Int): Int? =
        withContext(Dispatchers.IO) {
            val visited = mutableSetOf<Int>()
            var currentId: Int? = startId
            while (currentId != null) {
                if (!visited.add(currentId)) break
                val m = try { mediaByMalId(currentId, withSequel = true) } catch (e: Exception) { null } ?: break
                if (m.airing && (m.format == "TV" || m.format == "ONA")) return@withContext currentId
                delay(TENRAI_REQUEST_SPACING_MS)
                currentId = m.sequelMalId?.takeIf { it !in visited }
            }
            null
        }

    suspend fun fetchOngoingInfo(title: String, malId: Int? = null): Pair<Boolean?, Int?> =
        withContext(Dispatchers.IO) {
            try {
                val m = (if (malId != null) mediaByMalId(malId)
                         else searchMedia(title, 1).firstOrNull())
                    ?: return@withContext Pair(null, null)
                Pair(m.airing, m.episodes)
            } catch (e: Exception) { Pair(null, null) }
        }

    suspend fun fetchIsOngoing(title: String, malId: Int? = null): Boolean? =
        fetchOngoingInfo(title, malId).first

    suspend fun fetchMalIdByTitle(title: String): Int? =
        withContext(Dispatchers.IO) {
            try {
                searchMedia(title, 1).firstOrNull()?.malId?.takeIf { it > 0 }
            } catch (e: Exception) { null }
        }

    suspend fun fetchMangaMalIdByTitle(title: String): Int? =
        withContext(Dispatchers.IO) {
            searchManga(title, 1)?.firstOrNull()?.malId?.takeIf { it > 0 }
        }

    // ── Image download ────────────────────────────────────────────────────────

    /**
     * Downloads to a temporary sibling and renames it into place only once the whole body arrived.
     * Writing straight into [destFile] left a truncated JPEG behind whenever the connection dropped
     * mid-transfer — and a previously good image was already overwritten by then. Non-image
     * responses (an HTML error page served with 200) are rejected instead of saved as `.jpg`.
     */
    suspend fun downloadImageToFile(url: String, destFile: java.io.File): Boolean =
        withContext(Dispatchers.IO) {
            val tmp = java.io.File(destFile.parentFile, destFile.name + ".part")
            try {
                val request = Request.Builder().url(url).build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext false
                    val body = response.body ?: return@withContext false
                    // Only reject what is clearly not a picture; some CDNs label JPEGs as
                    // application/octet-stream.
                    val type = body.contentType()
                    if (type != null && (type.type == "text" || type.subtype in NON_IMAGE_SUBTYPES)) {
                        return@withContext false
                    }
                    if (body.contentLength() > MAX_IMAGE_BYTES) return@withContext false
                    destFile.parentFile?.mkdirs()
                    var copied = 0L
                    body.byteStream().use { input ->
                        tmp.outputStream().buffered(8192).use { out ->
                            val buf = ByteArray(8192)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                copied += n
                                if (copied > MAX_IMAGE_BYTES) return@withContext false
                                out.write(buf, 0, n)
                            }
                        }
                    }
                    if (copied == 0L) return@withContext false
                    if (!tmp.renameTo(destFile)) {
                        // renameTo does not replace on every filesystem; fall back to copy.
                        tmp.copyTo(destFile, overwrite = true)
                    }
                    destFile.exists() && destFile.length() > 0
                }
            } catch (e: Exception) {
                false
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        }

    // ── Helpers ───────────────────────────────────────────────────────────────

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
