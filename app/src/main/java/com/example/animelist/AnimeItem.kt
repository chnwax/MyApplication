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
    val malScore: Double? = null
) : Parcelable

enum class ListType {
    GENERAL, ROMANCE, WATCHLIST;
    val label get() = when (this) {
        GENERAL   -> "Ogólna"
        ROMANCE   -> "Romans"
        WATCHLIST -> "Watchlista"
    }
}
