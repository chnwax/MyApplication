package com.example.animelist

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities    = [AnimeItem::class],
    version     = 10,
    exportSchema = false
)
@TypeConverters(ListTypeConverter::class)
abstract class AnimeDatabase : RoomDatabase() {

    abstract fun animeDao(): AnimeDao

    companion object {
        @Volatile
        private var INSTANCE: AnimeDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE anime_items ADD COLUMN backdropUrl TEXT DEFAULT NULL")
            }
        }
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE anime_items ADD COLUMN malId INTEGER DEFAULT NULL")
                database.execSQL("ALTER TABLE anime_items ADD COLUMN imageOffsetX REAL NOT NULL DEFAULT 0.0")
                database.execSQL("ALTER TABLE anime_items ADD COLUMN imageOffsetY REAL NOT NULL DEFAULT 0.0")
            }
        }
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("UPDATE anime_items SET imageOffsetX = 0.5, imageOffsetY = 0.5")
            }
        }
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE anime_items ADD COLUMN localImagePath TEXT DEFAULT NULL")
            }
        }
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE anime_items ADD COLUMN isOngoing INTEGER DEFAULT NULL")
            }
        }
        /** Migration 6 → 7: adds episode info + title fields. */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE anime_items ADD COLUMN titleEn TEXT DEFAULT NULL")
                database.execSQL("ALTER TABLE anime_items ADD COLUMN titleJp TEXT DEFAULT NULL")
                database.execSQL("ALTER TABLE anime_items ADD COLUMN episodesAired INTEGER DEFAULT NULL")
                database.execSQL("ALTER TABLE anime_items ADD COLUMN totalEpisodes INTEGER DEFAULT NULL")
                database.execSQL("ALTER TABLE anime_items ADD COLUMN episodeDuration INTEGER DEFAULT NULL")
            }
        }

        /** Migration 7 → 8: adds tier label field. */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE anime_items ADD COLUMN tierLabel TEXT DEFAULT NULL")
            }
        }

        /** Migration 8 → 9: adds MAL score field. */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE anime_items ADD COLUMN malScore REAL DEFAULT NULL")
            }
        }

        /** Migration 9 → 10: adds isSeparator flag for user-placed tier dividers. */
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE anime_items ADD COLUMN isSeparator INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): AnimeDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AnimeDatabase::class.java,
                    "anime_db"
                )
                .addMigrations(
                    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4,
                    MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9,
                    MIGRATION_9_10
                )
                .build()
                .also { INSTANCE = it }
            }
        }
    }
}
