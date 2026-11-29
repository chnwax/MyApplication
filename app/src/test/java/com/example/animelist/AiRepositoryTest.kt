package com.example.animelist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AiRepositoryTest {

    private val repo = AiRepository()

    @Test
    fun `current free models and transient failures are configured for fallback`() {
        assertEquals("gemini-3.8-flash", AiRepository.GEMINI_MODEL)
        assertEquals("openai/gpt-oss-120b", AiRepository.GROQ_MODEL)
        assertTrue(AiApiException(429, "rate limit").isTransientAiFailure())
        assertTrue(AiApiException(503, "overloaded").isTransientAiFailure())
        assertTrue(IOException("network").isTransientAiFailure())
        assertFalse(AiApiException(401, "bad key").isTransientAiFailure())
        assertFalse(IllegalArgumentException("bad response").isTransientAiFailure())
    }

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
        assertTrue(prompt.contains("{\"recommendations\":["))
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
                listType = ListType.WATCHLIST,
                enjoymentRating = 10,
                opinionNote = "Tego opisu nie wolno wysłać z kolejki.",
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
        assertFalse(recommendation.contains("Ocena przyjemności: 10/10"))
        assertFalse(chat.contains("Ocena przyjemności: 10/10"))
        assertFalse(recommendation.contains("Tego opisu nie wolno wysłać"))
        assertFalse(chat.contains("Tego opisu nie wolno wysłać"))
    }

    @Test
    fun `personal enjoyment rating and its meaning are included in AI context`() {
        val rated = AnimeItem(
            title = "Frieren",
            position = 1,
            listType = ListType.GENERAL,
            enjoymentRating = 9,
            opinionNote = "Spokojne tempo działa tutaj na korzyść historii.",
        )

        val recommendation = repo.buildPrompt(
            generalItems = listOf(rated),
            romanceItems = emptyList(),
            mangaItems = emptyList(),
            watchlistItems = emptyList(),
            readlistItems = emptyList(),
            sourceMode = SourceMode.GENERAL,
            targetMedium = TargetMedium.ANIME,
            includeWatchlist = false,
            includeReadlist = false,
            topN = 5,
            customTemplate = null,
        )
        val chat = repo.buildChatPrompt(
            question = "Co polecasz?",
            generalItems = listOf(rated),
            romanceItems = emptyList(),
            mangaItems = emptyList(),
            watchlistItems = emptyList(),
            readlistItems = emptyList(),
            sourceMode = SourceMode.GENERAL,
            targetMedium = TargetMedium.ANIME,
            includeWatchlist = false,
            includeReadlist = false,
        )

        listOf(recommendation, chat).forEach { prompt ->
            assertTrue(prompt.contains("Frieren  [Ocena przyjemności: 9/10]"))
            assertTrue(prompt.contains("1 = wcale mi się nie podobało"))
            assertTrue(prompt.contains("nie obiektywna ocena ani ocena MAL"))
            assertTrue(prompt.contains("Wyjaśnienia opinii użytkownika"))
            assertTrue(prompt.contains("Wyjaśnienie opinii użytkownika: Spokojne tempo działa tutaj na korzyść historii."))
        }
    }
}
