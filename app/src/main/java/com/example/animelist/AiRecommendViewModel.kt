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
    var aiProvider       = AiProvider.GROQ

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
            val raw = when {
                !groqKey.isNullOrBlank()   -> repo.callGroq(groqKey, prompt)
                !geminiKey.isNullOrBlank() -> repo.callGemini(geminiKey, prompt)
                else -> Result.failure(Exception("No API key"))
            }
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
            val raw = when {
                !groqKey.isNullOrBlank()   -> repo.callGroq(groqKey, prompt)
                !geminiKey.isNullOrBlank() -> repo.callGemini(geminiKey, prompt)
                else -> Result.failure(Exception("Brak klucza API"))
            }
            isChatLoading.value = false
            chatResult.value = raw
        }
    }
}
