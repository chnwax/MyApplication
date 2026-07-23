package com.example.animelist

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AiRepository @Inject constructor() {

    companion object {
        val BUILTIN_PROMPTS: List<Pair<String, String>> = listOf(
            "Akcja / animacje" to """
Jesteś ekspertem od anime.

{TIER_LISTS}

Na podstawie gustu użytkownika wynikającego z tier list, zaproponuj TOP {COUNT} anime akcji wyróżniających się wyjątkowo wysoką jakością animacji (sakuga, dynamiczne walki, fluid animation). Preferuj tytuły ze studiów znanych z dbałości o animację (ufotable, MAPPA, WIT Studio, Bones, KyoAni). Proponuj wyłącznie anime nieobecne na powyższych listach. Cała odpowiedź po polsku.
""".trim(),

            "Ecchi" to """
Jesteś ekspertem od anime.

{TIER_LISTS}

Na podstawie gustu użytkownika wynikającego z tier list, zaproponuj TOP {COUNT} anime z gatunku ecchi lub harem, które mogą mu się spodobać. Weź pod uwagę ogólny gust — klimat, styl narracji, preferencje co do humoru lub dramatyzmu. Proponuj wyłącznie anime nieobecne na powyższych listach. Cała odpowiedź po polsku.
""".trim(),

            "Mroczny klimat" to """
Jesteś ekspertem od anime.

{TIER_LISTS}

Na podstawie gustu użytkownika wynikającego z tier list, zaproponuj TOP {COUNT} anime o mrocznym klimacie — psychologiczne thrillery, dark fantasy, horror, dystopia lub anime z ciężkimi moralnymi dylematami. Proponuj wyłącznie anime nieobecne na powyższych listach. Cała odpowiedź po polsku.
""".trim(),

            "Isekai" to """
Jesteś ekspertem od anime.

{TIER_LISTS}

Na podstawie gustu użytkownika wynikającego z tier list, zaproponuj TOP {COUNT} anime z gatunku isekai (przeniesienie do innego świata), które mogą mu się spodobać. Uwzględnij styl narracji i preferencje — unikaj generycznych power fantasy jeśli gust wskazuje na bardziej wymagające tytuły. Proponuj wyłącznie anime nieobecne na powyższych listach. Cała odpowiedź po polsku.
""".trim(),

            "Komedia" to """
Jesteś ekspertem od anime.

{TIER_LISTS}

Na podstawie gustu użytkownika wynikającego z tier list, zaproponuj TOP {COUNT} anime komediowych, które mogą mu się spodobać. Weź pod uwagę ogólny gust — czy preferuje absurdyczny humor, slice of life, komedię romantyczną czy satyrę. Proponuj wyłącznie anime nieobecne na powyższych listach. Cała odpowiedź po polsku.
""".trim(),

            "Sportowe" to """
Jesteś ekspertem od anime.

{TIER_LISTS}

Na podstawie gustu użytkownika wynikającego z tier list, zaproponuj TOP {COUNT} anime sportowych (wszelkie dyscypliny), które mogą mu się spodobać. Uwzględnij intensywność emocjonalną, styl rywalizacji i klimat — lekki vs dramatyczny. Proponuj wyłącznie anime nieobecne na powyższych listach. Cała odpowiedź po polsku.
""".trim()
        )
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json".toMediaType()

    suspend fun callGroq(apiKey: String, prompt: String, model: String = "openai/gpt-oss-120b"): Result<String> =
        withContext(Dispatchers.IO) { runCatching { doGroq(apiKey, prompt, model) } }

    suspend fun callGemini(apiKey: String, prompt: String): Result<String> =
        withContext(Dispatchers.IO) { runCatching { doGemini(apiKey, prompt) } }

    private fun doGroq(apiKey: String, prompt: String, model: String): String {
        val body = JSONObject().apply {
            put("model", model)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", prompt)
            }))
            put("temperature", 0.7)
            put("max_tokens", 3500)
        }.toString()

        val request = Request.Builder()
            .url("https://api.groq.com/openai/v1/chat/completions")
            .addHeader("Authorization", "Bearer $apiKey")
            .post(body.toRequestBody(jsonType))
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val err = response.body?.string() ?: ""
                val msg = runCatching { JSONObject(err).getJSONObject("error").getString("message") }
                    .getOrElse { err.take(300) }
                throw Exception("Groq HTTP ${response.code}: $msg")
            }
            return JSONObject(response.body?.string() ?: throw Exception("Empty response body"))
                .getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")
                .stripMarkdown()
        }
    }

    private fun doGemini(apiKey: String, prompt: String): String {
        val body = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().apply { put("text", prompt) }))
            }))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.7)
                put("maxOutputTokens", 8192)
            })
        }.toString()

        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash:generateContent")
            .header("x-goog-api-key", apiKey)
            .post(body.toRequestBody(jsonType))
            .build()

        // Gemini commonly returns 503 (overloaded) / 429 (rate) transiently — retry with backoff.
        var lastErr = ""
        repeat(3) { attempt ->
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    return JSONObject(response.body?.string() ?: throw Exception("Empty response body"))
                        .getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
                        .getString("text")
                        .stripMarkdown()
                }
                val err = response.body?.string() ?: ""
                lastErr = runCatching { JSONObject(err).getJSONObject("error").getString("message") }
                    .getOrElse { err.take(300) }
                val retryable = response.code == 503 || response.code == 429 || response.code == 500
                if (!retryable) throw Exception("HTTP ${response.code}: $lastErr")
            }
            if (attempt < 2) Thread.sleep(1500L * (attempt + 1))  // 1.5s, 3s
        }
        throw Exception("Gemini przeciążony (503) — spróbuj ponownie za chwilę. $lastErr")
    }

    private fun String.stripMarkdown() =
        trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()

    fun buildPrompt(
        generalItems: List<AnimeItem>,
        romanceItems: List<AnimeItem>,
        watchlistItems: List<AnimeItem>,
        sourceMode: SourceMode,
        includeWatchlist: Boolean,
        topN: Int,
        customTemplate: String?
    ): String {
        val tierBlock      = buildTierBlock(generalItems, romanceItems, sourceMode)
        val watchlistBlock = if (includeWatchlist) buildWatchlistBlock(watchlistItems) else ""

        if (!customTemplate.isNullOrBlank()) {
            return buildString {
                append(customTemplate
                    .replace("{TIER_LISTS}", tierBlock)
                    .replace("{WATCHLIST}", watchlistBlock)
                    .replace("{COUNT}", topN.toString()))
                appendLine()
                appendLine()
                appendLine("Odpowiedz WYŁĄCZNIE w formacie JSON — bez żadnego tekstu przed ani po, bez markdown:")
                append("""[{"rank":1,"title":"Tytuł anime","reason":"Powód po polsku — 2-3 zdania dlaczego pasuje do gustu"},{"rank":2,"title":"...","reason":"..."}]""")
            }
        }

        return buildDefaultPrompt(topN, tierBlock, watchlistBlock, includeWatchlist)
    }

    private fun buildTierBlock(general: List<AnimeItem>, romance: List<AnimeItem>, sourceMode: SourceMode) = buildString {
        val canonicalOrder = listOf("SSS", "SS", "S", "A", "B", "C", "D", "E", "F")

        fun appendList(label: String, items: List<AnimeItem>) {
            appendLine("=== $label ===")
            var counter = 1
            val byTier = items.sortedBy { it.position }
                .groupBy { it.tierLabel?.uppercase() ?: "Bez tieru" }
            (canonicalOrder + byTier.keys.filter { it !in canonicalOrder }).distinct().forEach { tier ->
                val group = byTier[tier] ?: return@forEach
                if (group.isNotEmpty()) {
                    appendLine("[$tier]")
                    group.forEach { item -> appendLine("${counter++}. ${item.title}") }
                }
            }
            appendLine()
        }

        if (sourceMode == SourceMode.BOTH || sourceMode == SourceMode.GENERAL)
            appendList("TIER LISTA OGÓLNA (od najlepszego)", general)
        if (sourceMode == SourceMode.BOTH || sourceMode == SourceMode.ROMANCE)
            appendList("TIER LISTA ROMANS (od najlepszego)", romance)
    }

    private fun buildWatchlistBlock(items: List<AnimeItem>) = buildString {
        appendLine("=== WATCHLISTA (anime do obejrzenia) ===")
        items.forEach { appendLine("- ${it.title}") }
        appendLine()
    }

    private fun buildDefaultPrompt(topN: Int, tierBlock: String, watchlistBlock: String, includeWatchlist: Boolean) = buildString {
        appendLine("Jesteś ekspertem od anime.")
        appendLine()
        append(tierBlock)
        if (includeWatchlist) {
            append(watchlistBlock)
            appendLine("Na podstawie gustu użytkownika wynikającego z tier list, wybierz TOP $topN anime z watchlisty, które najprawdopodobniej najbardziej mu się spodobają.")
            appendLine("Weź pod uwagę: gatunki, klimat emocjonalny, styl narracji, mroczność vs lekkość, tempo akcji.")
            appendLine("Jeśli watchlista ma mniej niż $topN tytułów, oceń wszystkie dostępne.")
        } else {
            appendLine("Na podstawie gustu użytkownika wynikającego z tier list, zaproponuj TOP $topN nowych anime (nieobecnych w żadnej z powyższych list), które najprawdopodobniej najbardziej mu się spodobają.")
            appendLine("Weź pod uwagę: gatunki, klimat emocjonalny, styl narracji, mroczność vs lekkość, tempo akcji.")
        }
        appendLine()
        appendLine("Odpowiedz WYŁĄCZNIE w formacie JSON — bez żadnego tekstu przed ani po, bez markdown:")
        appendLine("""[{"rank":1,"title":"Tytuł anime","reason":"Powód po polsku — 2-3 zdania dlaczego pasuje do gustu"},{"rank":2,"title":"...","reason":"..."}]""")
        appendLine()
        append(
            if (includeWatchlist) "WAŻNE: tytuły muszą być DOKŁADNIE takie same jak na watchliście. Cała odpowiedź po polsku."
            else "WAŻNE: proponuj anime których NIE MA na żadnej liście powyżej. Cała odpowiedź po polsku."
        )
    }

    fun buildChatPrompt(
        question: String,
        generalItems: List<AnimeItem>,
        romanceItems: List<AnimeItem>,
        watchlistItems: List<AnimeItem>,
        sourceMode: SourceMode,
        includeWatchlist: Boolean
    ): String {
        val tierBlock      = buildTierBlock(generalItems, romanceItems, sourceMode)
        val watchlistBlock = if (includeWatchlist) buildWatchlistBlock(watchlistItems) else ""
        return buildString {
            appendLine("Jesteś ekspertem od anime. Masz dostęp do tier list użytkownika.")
            appendLine()
            append(tierBlock)
            if (includeWatchlist) append(watchlistBlock)
            appendLine("Pytanie: $question")
            appendLine()
            append("Odpowiedz po polsku, konkretnie i zwięźle.")
        }
    }

    fun parseResults(json: String): List<Pair<String, String>> {
        val arr = JSONArray(json)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            o.getString("title") to o.getString("reason")
        }
    }
}
