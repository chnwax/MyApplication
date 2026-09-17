package com.example.animelist

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRepositoryTest {

    private val repo = AiRepository()

    @Test
    fun `manga recommendation can select titles from readlist`() {
        val readlist = listOf(
            AnimeItem(title = "Berserk", position = 1, listType = ListType.READLIST)
        )

        val prompt = repo.buildPrompt(
            generalItems = emptyList(),
            romanceItems = emptyList(),
            mangaItems = emptyList(),
            watchlistItems = emptyList(),
            readlistItems = readlist,
            sourceMode = SourceMode.MANGA,
            targetMedium = TargetMedium.MANGA,
            includeWatchlist = true,
            includeReadlist = true,
            topN = 5,
            customTemplate = null
        )

        assertTrue(prompt.contains("=== READLISTA"))
        assertTrue(prompt.contains("Berserk"))
        assertTrue(prompt.contains("polishEdition"))
        assertTrue(prompt.contains("volumes"))
        assertFalse(prompt.contains("=== WATCHLISTA"))
    }

    @Test
    fun `custom prompt replaces readlist placeholder`() {
        val readlist = listOf(
            AnimeItem(title = "Vagabond", position = 1, listType = ListType.READLIST)
        )

        val prompt = repo.buildPrompt(
            generalItems = emptyList(),
            romanceItems = emptyList(),
            mangaItems = emptyList(),
            watchlistItems = emptyList(),
            readlistItems = readlist,
            sourceMode = SourceMode.MANGA,
            targetMedium = TargetMedium.MANGA,
            includeWatchlist = false,
            includeReadlist = true,
            topN = 5,
            customTemplate = "Moja lista:\n{READLIST}"
        )

        assertTrue(prompt.contains("Vagabond"))
        assertFalse(prompt.contains("{READLIST}"))
    }

    @Test
    fun `hidden watchlist title is absent from recommendation and chat prompts`() {
        val watchlist = listOf(
            AnimeItem(
                title = "Visible Anime",
                position = 1,
                listType = ListType.WATCHLIST
            ),
            AnimeItem(
                title = "Secret Anime",
                position = 2,
                listType = ListType.WATCHLIST,
                isVisibleToAi = false
            )
        )

        val recommendation = repo.buildPrompt(
            generalItems = emptyList(),
            romanceItems = emptyList(),
            mangaItems = emptyList(),
            watchlistItems = watchlist,
            readlistItems = emptyList(),
            sourceMode = SourceMode.BOTH,
            targetMedium = TargetMedium.ANIME,
            includeWatchlist = true,
            includeReadlist = false,
            topN = 5,
            customTemplate = null
        )
        val chat = repo.buildChatPrompt(
            question = "Co wybrać?",
            generalItems = emptyList(),
            romanceItems = emptyList(),
            mangaItems = emptyList(),
            watchlistItems = watchlist,
            readlistItems = emptyList(),
            sourceMode = SourceMode.BOTH,
            targetMedium = TargetMedium.ANIME,
            includeWatchlist = true,
            includeReadlist = false
        )
        val recommendationWithoutQueue = repo.buildPrompt(
            generalItems = emptyList(),
            romanceItems = emptyList(),
            mangaItems = emptyList(),
            watchlistItems = watchlist,
            readlistItems = emptyList(),
            sourceMode = SourceMode.BOTH,
            targetMedium = TargetMedium.ANIME,
            includeWatchlist = false,
            includeReadlist = false,
            topN = 5,
            customTemplate = null
        )

        assertTrue(recommendation.contains("Visible Anime"))
        assertTrue(chat.contains("Visible Anime"))
        assertTrue(recommendationWithoutQueue.contains("Visible Anime"))
        assertFalse(recommendation.contains("Secret Anime"))
        assertFalse(chat.contains("Secret Anime"))
        assertFalse(recommendationWithoutQueue.contains("Secret Anime"))
    }
}
