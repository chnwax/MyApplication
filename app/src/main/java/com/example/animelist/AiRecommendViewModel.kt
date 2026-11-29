package com.example.animelist

import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Which tier lists are read to work out what the user likes. */
enum class SourceMode { BOTH, GENERAL, ROMANCE, MANGA }

/**
 * What medium the answer should be in, which is a separate axis from [SourceMode]: taste read off
 * the anime tier lists translates to manga perfectly well, and that cross-medium pairing is the
 * whole point of the toggle.
 */
enum class TargetMedium { ANIME, MANGA }

enum class AiProvider { GROQ, GEMINI }

@HiltViewModel
class AiRecommendViewModel @Inject constructor(
    private val repo: AiRepository
) : ViewModel() {

    val isLoading    = MutableLiveData(false)
    val result       = MutableLiveData<Result<List<AiRecommendation>>?>(null)
    val isChatLoading = MutableLiveData(false)
    val chatResult   = MutableLiveData<Result<String>?>(null)

    var sourceMode       = SourceMode.BOTH
    var targetMedium     = TargetMedium.ANIME
    var includeWatchlist = true
    var includeReadlist  = true
    var aiProvider       = AiProvider.GEMINI

    fun recommend(
        groqKey: String?,
        geminiKey: String?,
        count: Int,
        generalItems: List<AnimeItem>,
        romanceItems: List<AnimeItem>,
        mangaItems: List<AnimeItem>,
        watchlistItems: List<AnimeItem>,
        readlistItems: List<AnimeItem>,
        customTemplate: String?
    ) {
        isLoading.value = true
        result.value = null
        viewModelScope.launch {
            val prompt = repo.buildPrompt(
                generalItems, romanceItems, mangaItems, watchlistItems, readlistItems,
                sourceMode, targetMedium, includeWatchlist, includeReadlist, count, customTemplate
            )
            val raw = callAiWithFallback(groqKey, geminiKey, prompt, targetMedium)
            isLoading.value = false
            result.value = raw.mapCatching { repo.parseResults(it) }
        }
    }

    fun askChat(
        groqKey: String?,
        geminiKey: String?,
        question: String,
        generalItems: List<AnimeItem>,
        romanceItems: List<AnimeItem>,
        mangaItems: List<AnimeItem>,
        watchlistItems: List<AnimeItem>,
        readlistItems: List<AnimeItem>
    ) {
        isChatLoading.value = true
        chatResult.value = null
        viewModelScope.launch {
            val prompt = repo.buildChatPrompt(
                question, generalItems, romanceItems, mangaItems, watchlistItems, readlistItems,
                sourceMode, targetMedium, includeWatchlist, includeReadlist
            )
            val raw = callAiWithFallback(groqKey, geminiKey, prompt, structuredFor = null)
            isChatLoading.value = false
            chatResult.value = raw
        }
    }

    private suspend fun callAiWithFallback(
        groqKey: String?,
        geminiKey: String?,
        prompt: String,
        structuredFor: TargetMedium?
    ): Result<String> {
        val order = if (aiProvider == AiProvider.GEMINI) {
            listOf(AiProvider.GEMINI, AiProvider.GROQ)
        } else {
            listOf(AiProvider.GROQ, AiProvider.GEMINI)
        }
        var lastFailure: Result<String>? = null

        for (provider in order) {
            val response = when (provider) {
                AiProvider.GROQ -> groqKey?.takeIf { it.isNotBlank() }
                    ?.let { repo.callGroq(it, prompt, structuredFor) }
                AiProvider.GEMINI -> geminiKey?.takeIf { it.isNotBlank() }
                    ?.let { repo.callGemini(it, prompt, structuredFor) }
            } ?: continue

            if (response.isSuccess) return response
            lastFailure = response
            if (response.exceptionOrNull()?.isTransientAiFailure() != true) return response
        }

        return lastFailure ?: Result.failure(Exception("Brak klucza API"))
    }
}
