package com.example.animelist

import android.os.Parcelable
import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.parcelize.Parcelize

@Parcelize
@Entity(tableName = "anime_items")
data class AnimeItem(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String,
    val position: Int,
    val listType: ListType,
    val backdropUrl: String? = null,
    val malId: Int? = null,
    val imageOffsetX: Float = 0.5f,
    val imageOffsetY: Float = 0.5f,
    val localImagePath: String? = null,
    val isOngoing: Boolean? = null,
    val titleEn: String? = null,
    val titleJp: String? = null,
    val episodesAired: Int? = null,
    val totalEpisodes: Int? = null,
    val episodeDuration: Int? = null,
    val tierLabel: String? = null,
    val malScore: Double? = null,
    /** False means recommendation prompts and AI chat must behave as if this item did not exist. */
    val isVisibleToAi: Boolean = true,
    /** Private 1–10 enjoyment signal; intentionally hidden from normal list rows. */
    val enjoymentRating: Int? = null,
    /** Private tier-placement explanation; shown only in copied text and AI context. */
    val opinionNote: String? = null,
) : Parcelable

enum class ListType {
    GENERAL, ROMANCE, WATCHLIST, MANGA, READLIST;
    val label get() = when (this) {
        GENERAL   -> "Ogólna"
        ROMANCE   -> "Romans"
        WATCHLIST -> "Watchlista"
        MANGA     -> "Manga"
        READLIST  -> "Readlista"
    }

    /**
     * Manga and anime live in separate MAL id namespaces and separate API endpoints, so anything
     * that talks to Jikan/Tenrai has to branch on this rather than on a single list constant.
     */
    val isMangaMedium get() = this == MANGA || this == READLIST
}
