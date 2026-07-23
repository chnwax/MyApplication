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
}
