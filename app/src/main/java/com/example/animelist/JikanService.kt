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

// Tenrai throttles at ~5 req/s (429 + `Retry-After: 1`). Sequential calls spaced
// 200 ms measured 0% 429 with margin for mobile jitter — the tightest safe spacing.
// Shared by every Tenrai-gated loop (JikanService chains, AnimeRepository bulk
// refreshes, AnimeViewModel auto-assign). Concurrent-pair sites use a multiple.
internal const val TENRAI_REQUEST_SPACING_MS = 200L

// Related manga entries walked when collecting cover art. Each one costs two spaced requests, so
// this is the cap that keeps the picker under a couple of seconds on a long-running series.
private const val MANGA_RELATION_LIMIT = 4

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
    suspend fun fetchMangaSynopsisAndScore(malId: Int): Pair<String?, Double?> =
        withContext(Dispatchers.IO) {
            try {
                val m = api.getManga(malId).data
                if (m != null && m.malId > 0) {
                    val syn = m.synopsis?.takeIfNotNull()
                    if (syn != null) return@withContext syn to m.score?.takeIf { it > 0.0 }
                }
            } catch (_: Exception) {}
            try {
                val q = "query(\$id:Int){Media(idMal:\$id,type:MANGA)" +
                        "{description(asHtml:false) averageScore}}"
                val media = aniPost(q, JSONObject().put("id", malId))
                    ?.optJSONObject("data")?.optJSONObject("Media")
                    ?: return@withContext null to null
                stripHtml(media.optString("description")) to
                    media.optDouble("averageScore", 0.0).takeIf { it > 0 }?.div(10.0)
            } catch (e: Exception) { null to null }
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
    suspend fun fetchMangaCovers(malId: Int): List<String> =
        withContext(Dispatchers.IO) {
            val tenrai = fetchMangaCoversFromTenrai(malId)
            if (tenrai.isNotEmpty()) return@withContext tenrai
            fetchMangaCoversFromAniList(malId)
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
        return out.distinct()
    }

    private fun JikanImages.urls(): List<String> = listOfNotNull(
        jpg?.largeImageUrl.takeIfNotNull(),
        jpg?.imageUrl.takeIfNotNull(),
        webp?.largeImageUrl.takeIfNotNull()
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
                out.distinct()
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
