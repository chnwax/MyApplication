package com.example.animelist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Zip-slip guard: only `images/<id>.jpg` may ever be extracted from a restore archive. */
class BackupEntryNameTest {

    @Test
    fun `plain image entry maps to its row id`() {
        assertEquals(42L, BackupRepository.imageEntryId("images/42.jpg"))
    }

    @Test
    fun `traversal and unexpected names are rejected`() {
        listOf(
            "images/../databases/anime_db",
            "images/../../shared_prefs/theme_prefs.xml",
            "images/../42.jpg",
            "/data/data/com.example.animelist/files/x.jpg",
            "images/sub/42.jpg",
            "images/42.jpg/../../x",
            "images\\..\\42.jpg",
            "images/42.png",
            "images/backdrop_42_1700000000.jpg",
            "images/",
            "animelist_backup.json",
        ).forEach { name -> assertNull(name, BackupRepository.imageEntryId(name)) }
    }
}
