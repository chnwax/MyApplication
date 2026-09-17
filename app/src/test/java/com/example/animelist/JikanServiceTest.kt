package com.example.animelist

import io.mockk.mockk
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class JikanServiceTest {

    private lateinit var service: JikanService

    @Before
    fun setup() {
        val api = mockk<JikanApi>(relaxed = true)
        val client = mockk<OkHttpClient>(relaxed = true)
        service = JikanService(api, client)
    }

    @Test
    fun `parseDurationMinutes - standard format`() {
        assertEquals(24, service.parseDurationMinutes("24 min per ep"))
    }

    @Test
    fun `parseDurationMinutes - hours and minutes`() {
        assertEquals(90, service.parseDurationMinutes("1 hr 30 min per ep"))
    }

    @Test
    fun `parseDurationMinutes - hours only`() {
        assertEquals(120, service.parseDurationMinutes("2 hr"))
    }

    @Test
    fun `parseDurationMinutes - minutes only`() {
        assertEquals(105, service.parseDurationMinutes("105 min"))
    }

    @Test
    fun `parseDurationMinutes - unknown`() {
        assertNull(service.parseDurationMinutes("Unknown"))
    }

    @Test
    fun `parseDurationMinutes - blank`() {
        assertNull(service.parseDurationMinutes(""))
    }

    @Test
    fun `parseDurationMinutes - zero result returns 0`() {
        assertEquals(0, service.parseDurationMinutes("0 min"))
    }

    @Test
    fun `parseTanukiPolishEdition - detects Polish release`() {
        val html = """<div class="sitem">Wydanie oryginalne: 1989-</div>
            <div class="sitem">Wydanie polskie: 2014-</div>"""

        assertEquals(PolishEditionStatus.AVAILABLE, service.parseTanukiPolishEdition(html))
    }

    @Test
    fun `parseTanukiPolishEdition - known title without Polish release`() {
        val html = """<div class="sitem">Wydanie oryginalne: 2015-2018</div>
            <div class="sitem">Liczba tomów: 2</div>"""

        assertEquals(PolishEditionStatus.UNAVAILABLE, service.parseTanukiPolishEdition(html))
    }

    @Test
    fun `parseTanukiPolishEdition - unrelated page stays unknown`() {
        assertEquals(
            PolishEditionStatus.UNKNOWN,
            service.parseTanukiPolishEdition("<html><title>404</title></html>")
        )
    }

    @Test
    fun `findTanukiMangaPath - prefers exact title`() {
        val html = """
            <table class="animelist strippedlist"><tbody>
              <tr><td><a href="/strony/manga/201-berserk">Berserk</a></td></tr>
              <tr><td><a href="/strony/manga/5577-berserk-prototype">Berserk Prototype</a></td></tr>
            </tbody></table>
        """.trimIndent()

        assertEquals("/strony/manga/201-berserk", service.findTanukiMangaPath(html, "Berserk"))
    }
}
