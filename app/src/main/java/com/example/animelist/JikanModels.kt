package com.example.animelist

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class JikanListResponse<T>(
    @Json(name = "data") val data: List<T>? = null,
    @Json(name = "pagination") val pagination: JikanPagination? = null
)

@JsonClass(generateAdapter = true)
data class JikanSingleResponse<T>(
    @Json(name = "data") val data: T? = null
)

@JsonClass(generateAdapter = true)
data class JikanPagination(
    @Json(name = "items") val items: JikanPaginationItems? = null
)

@JsonClass(generateAdapter = true)
data class JikanPaginationItems(
    @Json(name = "total") val total: Int? = null
)

@JsonClass(generateAdapter = true)
data class JikanAnime(
    @Json(name = "mal_id") val malId: Int = 0,
    @Json(name = "titles") val titles: List<JikanTitle>? = null,
    @Json(name = "title") val title: String? = null,
    @Json(name = "images") val images: JikanImages? = null,
    @Json(name = "trailer") val trailer: JikanTrailer? = null,
    @Json(name = "episodes") val episodes: Int? = null,
    @Json(name = "duration") val duration: String? = null,
    @Json(name = "status") val status: String? = null,
    @Json(name = "year") val year: Int? = null,
    @Json(name = "score") val score: Double? = null,
    @Json(name = "synopsis") val synopsis: String? = null,
    @Json(name = "airing") val airing: Boolean? = null,
    @Json(name = "type") val type: String? = null
) {
    fun titleEn(): String {
        val fromTitles = titles?.firstOrNull { it.type == "English" }?.title
            ?: titles?.firstOrNull { it.type == "Default" }?.title
        return fromTitles ?: title ?: ""
    }

    fun titleJp(): String = titles?.firstOrNull { it.type == "Japanese" }?.title ?: ""

    fun bestImageUrl(): String? {
        val trailer = trailer?.images
        return trailer?.maximumImageUrl?.takeIfNotNull()
            ?: trailer?.largeImageUrl?.takeIfNotNull()
            ?: images?.jpg?.largeImageUrl?.takeIfNotNull()
            ?: images?.jpg?.imageUrl?.takeIfNotNull()
    }
}

@JsonClass(generateAdapter = true)
data class JikanManga(
    @Json(name = "mal_id") val malId: Int = 0,
    @Json(name = "titles") val titles: List<JikanTitle>? = null,
    @Json(name = "title") val title: String? = null,
    @Json(name = "images") val images: JikanImages? = null,
    @Json(name = "chapters") val chapters: Int? = null,
    @Json(name = "volumes") val volumes: Int? = null,
    @Json(name = "status") val status: String? = null,
    @Json(name = "publishing") val publishing: Boolean? = null,
    @Json(name = "published") val published: JikanPublished? = null,
    @Json(name = "score") val score: Double? = null,
    @Json(name = "synopsis") val synopsis: String? = null,
    @Json(name = "type") val type: String? = null
) {
    fun titleEn(): String {
        val fromTitles = titles?.firstOrNull { it.type == "English" }?.title
            ?: titles?.firstOrNull { it.type == "Default" }?.title
        return fromTitles ?: title ?: ""
    }

    fun titleJp(): String = titles?.firstOrNull { it.type == "Japanese" }?.title ?: ""
}

@JsonClass(generateAdapter = true)
data class JikanPublished(
    @Json(name = "prop") val prop: JikanPublishedProp? = null
)

@JsonClass(generateAdapter = true)
data class JikanPublishedProp(
    @Json(name = "from") val from: JikanDateProp? = null
)

@JsonClass(generateAdapter = true)
data class JikanDateProp(
    @Json(name = "year") val year: Int? = null
)

@JsonClass(generateAdapter = true)
data class JikanTitle(
    @Json(name = "type") val type: String = "",
    @Json(name = "title") val title: String = ""
)

@JsonClass(generateAdapter = true)
data class JikanImages(
    @Json(name = "jpg") val jpg: JikanImageUrls? = null,
    @Json(name = "webp") val webp: JikanImageUrls? = null
)

@JsonClass(generateAdapter = true)
data class JikanImageUrls(
    @Json(name = "image_url") val imageUrl: String? = null,
    @Json(name = "large_image_url") val largeImageUrl: String? = null
)

@JsonClass(generateAdapter = true)
data class JikanTrailer(
    @Json(name = "images") val images: JikanTrailerImages? = null
)

@JsonClass(generateAdapter = true)
data class JikanTrailerImages(
    @Json(name = "maximum_image_url") val maximumImageUrl: String? = null,
    @Json(name = "large_image_url") val largeImageUrl: String? = null
)

@JsonClass(generateAdapter = true)
data class JikanRelation(
    @Json(name = "relation") val relation: String = "",
    @Json(name = "entry") val entry: List<JikanRelationEntry>? = null
)

@JsonClass(generateAdapter = true)
data class JikanRelationEntry(
    @Json(name = "mal_id") val malId: Int = 0,
    @Json(name = "type") val type: String = ""
)

@JsonClass(generateAdapter = true)
data class JikanPicture(
    @Json(name = "jpg") val jpg: JikanImageUrls? = null,
    @Json(name = "webp") val webp: JikanImageUrls? = null
) {
    fun bestUrl(): String? =
        jpg?.largeImageUrl?.takeIfNotNull()
            ?: jpg?.imageUrl?.takeIfNotNull()
            ?: webp?.largeImageUrl?.takeIfNotNull()
            ?: webp?.imageUrl?.takeIfNotNull()
}

@JsonClass(generateAdapter = true)
data class JikanStreamingSite(
    @Json(name = "name") val name: String? = null,
    @Json(name = "url") val url: String? = null
)

@JsonClass(generateAdapter = true)
data class JikanEpisodeListItem(
    @Json(name = "mal_id") val malId: Int? = null
)

fun String?.takeIfNotNull(): String? = this?.takeIf { it.isNotEmpty() && it != "null" }
