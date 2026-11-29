package com.example.animelist

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities    = [AnimeItem::class, TierSeparator::class],
    version     = 15,
    exportSchema = false
)
@TypeConverters(ListTypeConverter::class)
abstract class AnimeDatabase : RoomDatabase() {

    abstract fun animeDao(): AnimeDao
    abstract fun tierSeparatorDao(): TierSeparatorDao

    companion object {
        const val CURRENT_VERSION = 15

        @Volatile
        private var INSTANCE: AnimeDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE anime_items ADD COLUMN backdropUrl TEXT DEFAULT NULL")
            }
        }
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE anime_items ADD COLUMN malId INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE anime_items ADD COLUMN imageOffsetX REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE anime_items ADD COLUMN imageOffsetY REAL NOT NULL DEFAULT 0.0")
            }
        }
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE anime_items SET imageOffsetX = 0.5, imageOffsetY = 0.5")
            }
        }
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE anime_items ADD COLUMN localImagePath TEXT DEFAULT NULL")
            }
        }
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE anime_items ADD COLUMN isOngoing INTEGER DEFAULT NULL")
            }
        }
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE anime_items ADD COLUMN titleEn TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE anime_items ADD COLUMN titleJp TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE anime_items ADD COLUMN episodesAired INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE anime_items ADD COLUMN totalEpisodes INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE anime_items ADD COLUMN episodeDuration INTEGER DEFAULT NULL")
            }
        }
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE anime_items ADD COLUMN tierLabel TEXT DEFAULT NULL")
            }
        }
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE anime_items ADD COLUMN malScore REAL DEFAULT NULL")
            }
        }
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE anime_items ADD COLUMN isSeparator INTEGER NOT NULL DEFAULT 0")
            }
        }
        /** Migration 10 → 11: separators move to dedicated tier_separators table. */
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Create new tier_separators table
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS tier_separators (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        listType TEXT NOT NULL,
                        position INTEGER NOT NULL,
                        label TEXT NOT NULL
                    )
                """.trimIndent())
                // Copy separator rows (title = label)
                db.execSQL("""
                    INSERT INTO tier_separators (id, listType, position, label)
                    SELECT id, listType, position, title
                    FROM anime_items WHERE isSeparator = 1
                """.trimIndent())
                // Recreate anime_items without isSeparator column
                db.execSQL("""
                    CREATE TABLE anime_items_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        title TEXT NOT NULL,
                        position INTEGER NOT NULL,
                        listType TEXT NOT NULL,
                        backdropUrl TEXT,
                        malId INTEGER,
                        imageOffsetX REAL NOT NULL DEFAULT 0.5,
                        imageOffsetY REAL NOT NULL DEFAULT 0.5,
                        localImagePath TEXT,
                        isOngoing INTEGER,
                        titleEn TEXT,
                        titleJp TEXT,
                        episodesAired INTEGER,
                        totalEpisodes INTEGER,
                        episodeDuration INTEGER,
                        tierLabel TEXT,
                        malScore REAL
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO anime_items_new
                    SELECT id, title, position, listType, backdropUrl, malId,
                           imageOffsetX, imageOffsetY, localImagePath, isOngoing,
                           titleEn, titleJp, episodesAired, totalEpisodes,
                           episodeDuration, tierLabel, malScore
                    FROM anime_items WHERE isSeparator = 0
                """.trimIndent())
                db.execSQL("DROP TABLE anime_items")
                db.execSQL("ALTER TABLE anime_items_new RENAME TO anime_items")
            }
        }
        /** Existing entries stay visible; users explicitly opt individual watchlist rows out. */
        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE anime_items " +
                        "ADD COLUMN isVisibleToAi INTEGER NOT NULL DEFAULT 1"
                )
            }
        }
        /** Optional column: existing rows keep an honest "not rated" value. */
        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE anime_items ADD COLUMN enjoymentRating INTEGER")
            }
        }
        /** Adds private tier explanations and seeds the exact notes supplied by the user. */
        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE anime_items ADD COLUMN opinionNote TEXT")
                applyOpinionNotes(db)
            }
        }
        /** Imports the complete private rating list and fills previously unmatched note aliases. */
        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                PersonalRatings.ENTRIES.forEach { entry ->
                    db.execSQL(
                        """
                            UPDATE anime_items
                            SET enjoymentRating = ?
                            WHERE listType = ?
                              AND TRIM(title) = ? COLLATE NOCASE
                        """.trimIndent(),
                        arrayOf(entry.rating, entry.listType.name, entry.title),
                    )
                }
                applyOpinionNotes(db)
            }
        }

        private fun applyOpinionNotes(db: SupportSQLiteDatabase) {
            OpinionNotes.SEEDS.forEach { seed ->
                seed.allTitles.forEach { title ->
                    db.execSQL(
                        """
                            UPDATE anime_items
                            SET opinionNote = ?
                            WHERE listType = ?
                              AND TRIM(title) = ? COLLATE NOCASE
                              AND opinionNote IS NULL
                        """.trimIndent(),
                        arrayOf(seed.text, seed.listType.name, title),
                    )
                }
            }
        }

        val ALL_MIGRATIONS: Array<Migration> = arrayOf(
            MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4,
            MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9,
            MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13,
            MIGRATION_13_14, MIGRATION_14_15
        )

        fun getInstance(context: Context): AnimeDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AnimeDatabase::class.java,
                    "anime_db"
                )
                .addMigrations(*ALL_MIGRATIONS)
                .build()
                .also { INSTANCE = it }
            }
        }
    }
}
