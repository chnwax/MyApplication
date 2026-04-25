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
    /** English title from MAL (populated via search) */
    val titleEn: String? = null,
    /** Japanese title from MAL */
    val titleJp: String? = null,
    /** How many episodes have aired so far (ongoing shows) */
    val episodesAired: Int? = null,
    /** Total planned/completed episode count */
    val totalEpisodes: Int? = null,
    /** Duration in minutes per episode */
    val episodeDuration: Int? = null,
    /** Tier label (SSS, S, A, B, C, D, F) or null for unlabeled */
    val tierLabel: String? = null,
    /** MAL score (0.0–10.0) fetched from Jikan */
    val malScore: Double? = null,
    /** True for user-placed tier separator rows (not real anime) */
    val isSeparator: Boolean = false
) : Parcelable

enum class ListType {
    GENERAL, ROMANCE, WATCHLIST;
    val label get() = when (this) {
        GENERAL   -> "Ogólna"
        ROMANCE   -> "Romans"
        WATCHLIST -> "Watchlista"
    }
}
