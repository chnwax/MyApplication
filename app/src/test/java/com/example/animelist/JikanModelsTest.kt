package com.example.animelist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JikanModelsTest {

    @Test
    fun `JikanAnime titleEn - from titles array`() {
        val anime = JikanAnime(
            malId = 1,
            titles = listOf(
                JikanTitle("Japanese", "進撃の巨人"),
                JikanTitle("English", "Attack on Titan")
            )
        )
        assertEquals("Attack on Titan", anime.titleEn())
    }

    @Test
    fun `JikanAnime titleEn - falls back to Default`() {
        val anime = JikanAnime(
            malId = 1,
            titles = listOf(JikanTitle("Default", "Shingeki no Kyojin"))
        )
        assertEquals("Shingeki no Kyojin", anime.titleEn())
    }

    @Test
    fun `JikanAnime titleEn - falls back to title field`() {
        val anime = JikanAnime(malId = 1, title = "Berserk")
        assertEquals("Berserk", anime.titleEn())
    }

    @Test
    fun `JikanAnime bestImageUrl - prefers trailer maximum`() {
        val anime = JikanAnime(
            malId = 1,
            trailer = JikanTrailer(
                images = JikanTrailerImages(
                    maximumImageUrl = "https://max.jpg",
                    largeImageUrl = "https://large.jpg"
                )
            )
        )
        assertEquals("https://max.jpg", anime.bestImageUrl())
    }

    @Test
    fun `JikanAnime bestImageUrl - falls back to jpg large`() {
        val anime = JikanAnime(
            malId = 1,
            images = JikanImages(jpg = JikanImageUrls(largeImageUrl = "https://img.jpg"))
        )
        assertEquals("https://img.jpg", anime.bestImageUrl())
    }

    @Test
    fun `JikanAnime bestImageUrl - null when no images`() {
        val anime = JikanAnime(malId = 1)
        assertNull(anime.bestImageUrl())
    }

    @Test
    fun `takeIfNotNull - returns null for null string literal`() {
        assertNull("null".takeIfNotNull())
    }

    @Test
    fun `takeIfNotNull - returns null for empty`() {
        assertNull("".takeIfNotNull())
    }

    @Test
    fun `takeIfNotNull - returns value for valid string`() {
        assertEquals("hello", "hello".takeIfNotNull())
    }
}
