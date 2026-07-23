package com.example.animelist

import android.os.Parcelable
import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.parcelize.Parcelize

@Parcelize
@Entity(tableName = "tier_separators")
data class TierSeparator(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val listType: ListType,
    val position: Int,
    val label: String
) : Parcelable
