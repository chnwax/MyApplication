package com.example.animelist

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class AnimeDatabaseMigrationTest {

    private val testDbName = "migration-test"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AnimeDatabase::class.java
    )

    @Test
    @Throws(IOException::class)
    fun migrate1To2() {
        helper.createDatabase(testDbName, 1).apply {
            execSQL("INSERT INTO anime_items (title, position, listType) VALUES ('Test', 1, 'GENERAL')")
            close()
        }
        helper.runMigrationsAndValidate(testDbName, 2, true, *allMigrations())
    }

    @Test
    @Throws(IOException::class)
    fun migrate2To3() {
        helper.createDatabase(testDbName, 2).apply {
            execSQL("INSERT INTO anime_items (title, position, listType) VALUES ('Test', 1, 'GENERAL')")
            close()
        }
        helper.runMigrationsAndValidate(testDbName, 3, true, *allMigrations())
    }

    @Test
    @Throws(IOException::class)
    fun migrate3To4() {
        helper.createDatabase(testDbName, 3).apply {
            execSQL("INSERT INTO anime_items (title, position, listType, imageOffsetX, imageOffsetY) VALUES ('Test', 1, 'GENERAL', 0.0, 0.0)")
            close()
        }
        helper.runMigrationsAndValidate(testDbName, 4, true, *allMigrations())
    }

    @Test
    @Throws(IOException::class)
    fun migrate4To5() {
        helper.createDatabase(testDbName, 4).apply {
            execSQL("INSERT INTO anime_items (title, position, listType, imageOffsetX, imageOffsetY) VALUES ('Test', 1, 'GENERAL', 0.5, 0.5)")
            close()
        }
        helper.runMigrationsAndValidate(testDbName, 5, true, *allMigrations())
    }

    @Test
    @Throws(IOException::class)
    fun migrate5To6() {
        helper.createDatabase(testDbName, 5).apply {
            execSQL("INSERT INTO anime_items (title, position, listType, imageOffsetX, imageOffsetY) VALUES ('Test', 1, 'GENERAL', 0.5, 0.5)")
            close()
        }
        helper.runMigrationsAndValidate(testDbName, 6, true, *allMigrations())
    }

    @Test
    @Throws(IOException::class)
    fun migrate6To7() {
        helper.createDatabase(testDbName, 6).apply {
            execSQL("INSERT INTO anime_items (title, position, listType, imageOffsetX, imageOffsetY, isOngoing) VALUES ('Test', 1, 'GENERAL', 0.5, 0.5, NULL)")
            close()
        }
        helper.runMigrationsAndValidate(testDbName, 7, true, *allMigrations())
    }

    @Test
    @Throws(IOException::class)
    fun migrate7To8() {
        helper.createDatabase(testDbName, 7).apply {
            execSQL("INSERT INTO anime_items (title, position, listType, imageOffsetX, imageOffsetY) VALUES ('Test', 1, 'GENERAL', 0.5, 0.5)")
            close()
        }
        helper.runMigrationsAndValidate(testDbName, 8, true, *allMigrations())
    }

    @Test
    @Throws(IOException::class)
    fun migrate8To9() {
        helper.createDatabase(testDbName, 8).apply {
            execSQL("INSERT INTO anime_items (title, position, listType, imageOffsetX, imageOffsetY) VALUES ('Test', 1, 'GENERAL', 0.5, 0.5)")
            close()
        }
        helper.runMigrationsAndValidate(testDbName, 9, true, *allMigrations())
    }

    @Test
    @Throws(IOException::class)
    fun migrate9To10() {
        helper.createDatabase(testDbName, 9).apply {
            execSQL("INSERT INTO anime_items (title, position, listType, imageOffsetX, imageOffsetY, malScore) VALUES ('Test', 1, 'GENERAL', 0.5, 0.5, 7.5)")
            close()
        }
        helper.runMigrationsAndValidate(testDbName, 10, true, *allMigrations())
    }

    @Test
    @Throws(IOException::class)
    fun migrate10To11() {
        helper.createDatabase(testDbName, 10).apply {
            // Insert real anime
            execSQL("INSERT INTO anime_items (title, position, listType, imageOffsetX, imageOffsetY, isSeparator) VALUES ('Anime1', 1, 'GENERAL', 0.5, 0.5, 0)")
            // Insert separator
            execSQL("INSERT INTO anime_items (title, position, listType, imageOffsetX, imageOffsetY, isSeparator) VALUES ('SepA', 2, 'GENERAL', 0.5, 0.5, 1)")
            execSQL("INSERT INTO anime_items (title, position, listType, imageOffsetX, imageOffsetY, isSeparator) VALUES ('Anime2', 3, 'GENERAL', 0.5, 0.5, 0)")
            close()
        }
        val db = helper.runMigrationsAndValidate(testDbName, 11, true, *allMigrations())
        // Verify anime is preserved in anime_items
        val cursor = db.query("SELECT COUNT(*) FROM anime_items")
        cursor.moveToFirst()
        assert(cursor.getInt(0) == 2) { "Expected 2 anime items, got ${cursor.getInt(0)}" }
        cursor.close()
        // Verify separator was moved to tier_separators
        val sepCursor = db.query("SELECT COUNT(*) FROM tier_separators")
        sepCursor.moveToFirst()
        assert(sepCursor.getInt(0) == 1) { "Expected 1 separator, got ${sepCursor.getInt(0)}" }
        sepCursor.close()
    }

    @Test
    @Throws(IOException::class)
    fun migrate11To12PreservesRowsAsVisibleToAi() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "migration-11-12"
        context.deleteDatabase(dbName)
        val dbFile = context.getDatabasePath(dbName).also { it.parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL("""
                CREATE TABLE anime_items (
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
                CREATE TABLE tier_separators (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    listType TEXT NOT NULL,
                    position INTEGER NOT NULL,
                    label TEXT NOT NULL
                )
            """.trimIndent())
            db.execSQL(
                "INSERT INTO anime_items " +
                    "(title, position, listType, imageOffsetX, imageOffsetY) " +
                    "VALUES ('Test', 1, 'WATCHLIST', 0.5, 0.5)"
            )
            db.version = 11
        }
        val migrated = Room.databaseBuilder(context, AnimeDatabase::class.java, dbName)
            .addMigrations(*AnimeDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val cursor = migrated.openHelper.writableDatabase.query(
                "SELECT isVisibleToAi FROM anime_items WHERE title = 'Test'"
            )
            cursor.use {
                it.moveToFirst()
                assert(it.getInt(0) == 1) { "Existing rows must remain visible to AI" }
            }
        } finally {
            migrated.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    @Throws(IOException::class)
    fun migrate12To13PreservesRowsWithoutInventingRating() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "migration-12-13"
        context.deleteDatabase(dbName)
        val dbFile = context.getDatabasePath(dbName).also { it.parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL("""
                CREATE TABLE anime_items (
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
                    malScore REAL,
                    isVisibleToAi INTEGER NOT NULL DEFAULT 1
                )
            """.trimIndent())
            db.execSQL("""
                CREATE TABLE tier_separators (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    listType TEXT NOT NULL,
                    position INTEGER NOT NULL,
                    label TEXT NOT NULL
                )
            """.trimIndent())
            db.execSQL(
                "INSERT INTO anime_items " +
                    "(title, position, listType, imageOffsetX, imageOffsetY, isVisibleToAi) " +
                    "VALUES ('Existing', 1, 'MANGA', 0.5, 0.5, 1)"
            )
            db.version = 12
        }
        val migrated = Room.databaseBuilder(context, AnimeDatabase::class.java, dbName)
            .addMigrations(*AnimeDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val cursor = migrated.openHelper.writableDatabase.query(
                "SELECT title, enjoymentRating FROM anime_items WHERE title = 'Existing'"
            )
            cursor.use {
                assert(it.moveToFirst()) { "Existing row must survive migration" }
                assert(it.getString(0) == "Existing")
                assert(it.isNull(1)) { "Migration must not invent a personal rating" }
            }
        } finally {
            migrated.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    @Throws(IOException::class)
    fun migrate13To14SeedsOnlyExactTitleAndListMatches() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "migration-13-14"
        context.deleteDatabase(dbName)
        val dbFile = context.getDatabasePath(dbName).also { it.parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL("""
                CREATE TABLE anime_items (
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
                    malScore REAL,
                    isVisibleToAi INTEGER NOT NULL DEFAULT 1,
                    enjoymentRating INTEGER
                )
            """.trimIndent())
            db.execSQL("""
                CREATE TABLE tier_separators (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    listType TEXT NOT NULL,
                    position INTEGER NOT NULL,
                    label TEXT NOT NULL
                )
            """.trimIndent())
            db.execSQL(
                "INSERT INTO anime_items " +
                    "(title, position, listType, imageOffsetX, imageOffsetY) VALUES " +
                    "(' death note ', 1, 'GENERAL', 0.5, 0.5), " +
                    "('Death Note', 2, 'ROMANCE', 0.5, 0.5), " +
                    "('Inny tytuł', 3, 'GENERAL', 0.5, 0.5)"
            )
            db.version = 13
        }
        val migrated = Room.databaseBuilder(context, AnimeDatabase::class.java, dbName)
            .addMigrations(*AnimeDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val cursor = migrated.openHelper.writableDatabase.query(
                "SELECT title, listType, opinionNote FROM anime_items ORDER BY position"
            )
            cursor.use {
                assert(it.moveToFirst())
                assert(it.getString(2).startsWith("Anime oglądało mi się bardzo dobrze")) {
                    "General Death Note should receive the supplied explanation"
                }
                assert(it.moveToNext())
                assert(it.isNull(2)) { "The General explanation must not leak into Romance" }
                assert(it.moveToNext())
                assert(it.isNull(2)) { "Unmatched titles must stay empty" }
            }
        } finally {
            migrated.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    @Throws(IOException::class)
    fun migrate14To15ImportsRatingsAndMissingOpinionAliasesWithoutTouchingQueues() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "migration-14-15"
        context.deleteDatabase(dbName)
        val dbFile = context.getDatabasePath(dbName).also { it.parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL("""
                CREATE TABLE anime_items (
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
                    malScore REAL,
                    isVisibleToAi INTEGER NOT NULL DEFAULT 1,
                    enjoymentRating INTEGER,
                    opinionNote TEXT
                )
            """.trimIndent())
            db.execSQL("""
                CREATE TABLE tier_separators (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    listType TEXT NOT NULL,
                    position INTEGER NOT NULL,
                    label TEXT NOT NULL
                )
            """.trimIndent())
            db.execSQL(
                "INSERT INTO anime_items " +
                    "(title, position, listType, imageOffsetX, imageOffsetY, enjoymentRating, opinionNote) VALUES " +
                    "('Attack on titan', 1, 'GENERAL', 0.5, 0.5, NULL, NULL), " +
                    "('alya hides her feelings in russian', 1, 'ROMANCE', 0.5, 0.5, NULL, NULL), " +
                    "('My dress up darling', 2, 'ROMANCE', 0.5, 0.5, NULL, 'Mój własny opis'), " +
                    "('The fragrant flower Blooms', 3, 'ROMANCE', 0.5, 0.5, 7, NULL), " +
                    "('Attack on titan', 1, 'WATCHLIST', 0.5, 0.5, NULL, NULL)"
            )
            db.version = 14
        }
        val migrated = Room.databaseBuilder(context, AnimeDatabase::class.java, dbName)
            .addMigrations(*AnimeDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val cursor = migrated.openHelper.writableDatabase.query(
                "SELECT title, listType, enjoymentRating, opinionNote FROM anime_items ORDER BY id"
            )
            cursor.use {
                assert(it.moveToFirst())
                assert(it.getInt(2) == 10)
                assert(it.isNull(3))

                assert(it.moveToNext())
                assert(it.getInt(2) == 10)
                assert(it.getString(3).contains("brak rozwoju fabuły"))

                assert(it.moveToNext())
                assert(it.getInt(2) == 10)
                assert(it.getString(3) == "Mój własny opis") {
                    "Migration must preserve an explanation the user already edited"
                }

                assert(it.moveToNext())
                assert(it.getInt(2) == 7) {
                    "An omitted rating must not erase an existing value"
                }

                assert(it.moveToNext())
                assert(it.isNull(2)) { "Watchlist must not receive tier-list ratings" }
                assert(it.isNull(3)) { "Watchlist must not receive tier-list explanations" }
            }
        } finally {
            migrated.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    @Throws(IOException::class)
    fun migrateAllFromV1ToLatest() {
        helper.createDatabase(testDbName, 1).apply {
            execSQL("INSERT INTO anime_items (title, position, listType) VALUES ('Test', 1, 'GENERAL')")
            close()
        }
        helper.runMigrationsAndValidate(testDbName, AnimeDatabase.CURRENT_VERSION, true, *allMigrations())
    }

    private fun allMigrations() = AnimeDatabase.ALL_MIGRATIONS
}
