package com.example.animelist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpinionNotesTest {

    @Test
    fun `all supplied explanations are stored and scoped to their list`() {
        assertEquals(22, OpinionNotes.SEEDS.size)
        assertEquals(22, OpinionNotes.SEEDS.distinctBy { it.listType to it.title }.size)
        assertTrue(OpinionNotes.find(ListType.GENERAL, " death note ")!!.startsWith("Anime oglądało"))
        assertTrue(OpinionNotes.find(ListType.ROMANCE, "Horimiya")!!.contains("slice of life"))
        assertTrue(OpinionNotes.find(ListType.MANGA, "Homunculus")!!.contains("przemoc seksualna"))
        assertTrue(OpinionNotes.find(ListType.ROMANCE, "My dress up darling")!!.startsWith("Najbardziej"))
        assertTrue(OpinionNotes.find(ListType.ROMANCE, "alya hides her feelings in russian")!!.contains("brak rozwoju"))
        assertTrue(OpinionNotes.find(ListType.ROMANCE, "5 centimeter per second")!!.contains("żadnego konkretnego celu"))
        assertNull(OpinionNotes.find(ListType.ROMANCE, "Death Note"))
        assertNull(OpinionNotes.find(ListType.WATCHLIST, "Death Note"))
    }

    @Test
    fun `copy helper includes a labeled note but no note for empty value`() {
        val withNote = AnimeItem(
            title = "Test",
            position = 1,
            listType = ListType.GENERAL,
            opinionNote = "  Moje uzasadnienie.  ",
        )
        val withoutNote = withNote.copy(opinionNote = "  ")
        val output = StringBuilder()

        OpinionNotes.appendForCopy(output, withNote)
        OpinionNotes.appendForCopy(output, withoutNote)

        assertEquals("   Wyjaśnienie opinii: Moje uzasadnienie.\n", output.toString())
        assertFalse(output.contains("  Moje"))
    }
}
