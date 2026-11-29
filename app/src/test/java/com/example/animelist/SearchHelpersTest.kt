package com.example.animelist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHelpersTest {

    @Test
    fun `polish plural forms`() {
        assertEquals("1 wynik", PolishPlural.format(1, "wynik", "wyniki", "wyników"))
        assertEquals("3 wyniki", PolishPlural.format(3, "wynik", "wyniki", "wyników"))
        assertEquals("5 wyników", PolishPlural.format(5, "wynik", "wyniki", "wyników"))
        assertEquals("12 wyników", PolishPlural.format(12, "wynik", "wyniki", "wyników"))
        assertEquals("22 wyniki", PolishPlural.format(22, "wynik", "wyniki", "wyników"))
        assertEquals("0 mang", PolishPlural.format(0, "manga", "mangi", "mang"))
    }

    @Test
    fun `find matches any of the stored titles case-insensitively`() {
        val item = AnimeItem(
            title = "Attack on Titan", position = 1, listType = ListType.GENERAL,
            titleEn = "Attack on Titan", titleJp = "Shingeki no Kyojin",
        )
        assertTrue(item.matchesQuery("titan"))
        assertTrue(item.matchesQuery("shingeki"))
        assertFalse(item.matchesQuery("naruto"))
    }
}
