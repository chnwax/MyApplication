package com.example.animelist

import androidx.room.TypeConverter

/**
 * Converts [ListType] ↔ String so Room can store the enum in SQLite.
 * Registered on the database via @TypeConverters(ListTypeConverter::class).
 */
class ListTypeConverter {
    @TypeConverter
    fun fromListType(value: ListType): String = value.name

    @TypeConverter
    fun toListType(value: String): ListType = ListType.valueOf(value)
}
