package com.example.animelist

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class AiRecommendation(
    val title: String,
    val reason: String,
    /** Manga-only metadata supplied by the recommendation model. */
    val volumes: String? = null,
    val polishEdition: String? = null
)

internal class AiApiException(
    val statusCode: Int,
    message: String
) : Exception(message)

internal fun Throwable.isTransientAiFailure(): Boolean =
    this is IOException || (this is AiApiException && (statusCode == 429 || statusCode in 500..599))

@Singleton
class AiRepository @Inject constructor() {

    companion object {
        internal const val GROQ_MODEL = "openai/gpt-oss-120b"
        internal const val GEMINI_MODEL = "gemini-3.8-flash"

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

    suspend fun callGroq(
        apiKey: String,
        prompt: String,
        structuredFor: TargetMedium? = null,
        model: String = GROQ_MODEL
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching { doGroq(apiKey, prompt, structuredFor, model) }
    }

    suspend fun callGemini(
        apiKey: String,
        prompt: String,
        structuredFor: TargetMedium? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching { doGemini(apiKey, prompt, structuredFor) }
    }

    private fun doGroq(
        apiKey: String,
        prompt: String,
        structuredFor: TargetMedium?,
        model: String
    ): String {
        val body = JSONObject().apply {
            put("model", model)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", prompt)
            }))
            put("temperature", 0.7)
            put("max_tokens", 3500)
            if (structuredFor != null) {
                put("response_format", JSONObject().apply {
                    put("type", "json_schema")
                    put("json_schema", JSONObject().apply {
                        put("name", "recommendations")
                        put("strict", true)
                        put("schema", recommendationSchema(structuredFor))
                    })
                })
            }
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
                throw AiApiException(response.code, "Groq HTTP ${response.code}: $msg")
            }
            return JSONObject(response.body?.string() ?: throw Exception("Empty response body"))
                .getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")
                .stripMarkdown()
        }
    }

    private fun doGemini(apiKey: String, prompt: String, structuredFor: TargetMedium?): String {
        val body = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().apply { put("text", prompt) }))
            }))
            put("generationConfig", JSONObject().apply {
                put("maxOutputTokens", 8192)
                if (structuredFor != null) {
                    put("responseFormat", JSONObject().apply {
                        put("text", JSONObject().apply {
                            put("mimeType", "APPLICATION_JSON")
                            put("schema", recommendationSchema(structuredFor))
                        })
                    })
                }
            })
        }.toString()

        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_MODEL:generateContent")
            .header("x-goog-api-key", apiKey)
            .post(body.toRequestBody(jsonType))
            .build()

        // Gemini commonly returns 503 (overloaded) / 429 (rate) transiently — retry with backoff.
        var lastErr = ""
        var lastCode = 503
        repeat(3) { attempt ->
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val parts = JSONObject(response.body?.string() ?: throw Exception("Empty response body"))
                        .getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts")
                    val text = buildString {
                        for (i in 0 until parts.length()) {
                            val part = parts.getJSONObject(i)
                            if (!part.optBoolean("thought", false) && part.has("text")) {
                                append(part.getString("text"))
                            }
                        }
                    }
                    if (text.isBlank()) throw Exception("Gemini returned no text")
                    return text.stripMarkdown()
                }
                val err = response.body?.string() ?: ""
                lastCode = response.code
                lastErr = runCatching { JSONObject(err).getJSONObject("error").getString("message") }
                    .getOrElse { err.take(300) }
                val retryable = response.code == 429 || response.code in 500..599
                if (!retryable) {
                    throw AiApiException(response.code, "Gemini HTTP ${response.code}: $lastErr")
                }
            }
            if (attempt < 2) Thread.sleep(1500L * (attempt + 1))  // 1.5s, 3s
        }
        throw AiApiException(
            lastCode,
            "Gemini chwilowo niedostępny (HTTP $lastCode) — spróbuj ponownie za chwilę. $lastErr"
        )
    }

    private fun recommendationSchema(targetMedium: TargetMedium): JSONObject {
        val properties = JSONObject().apply {
            put("rank", JSONObject().put("type", "integer").put("minimum", 1))
            put("title", JSONObject().put("type", "string"))
            put("reason", JSONObject().put("type", "string"))
            if (targetMedium == TargetMedium.MANGA) {
                put("volumes", JSONObject().put("type", "string"))
                put("polishEdition", JSONObject().put("type", "string"))
            }
        }
        val required = JSONArray().put("rank").put("title").put("reason").apply {
            if (targetMedium == TargetMedium.MANGA) {
                put("volumes")
                put("polishEdition")
            }
        }
        val itemSchema = JSONObject().apply {
            put("type", "object")
            put("properties", properties)
            put("required", required)
            put("additionalProperties", false)
        }
        return JSONObject().apply {
            put("type", "object")
            put("properties", JSONObject().put(
                "recommendations",
                JSONObject().put("type", "array").put("items", itemSchema)
            ))
            put("required", JSONArray().put("recommendations"))
            put("additionalProperties", false)
        }
    }

    private fun String.stripMarkdown() =
        trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()

    fun buildPrompt(
        generalItems: List<AnimeItem>,
        romanceItems: List<AnimeItem>,
        mangaItems: List<AnimeItem>,
        watchlistItems: List<AnimeItem>,
        readlistItems: List<AnimeItem>,
        sourceMode: SourceMode,
        targetMedium: TargetMedium,
        includeWatchlist: Boolean,
        includeReadlist: Boolean,
        topN: Int,
        customTemplate: String?
    ): String {
        val useWatchlist = targetMedium == TargetMedium.ANIME && includeWatchlist
        val useReadlist  = targetMedium == TargetMedium.MANGA && includeReadlist
        val aiWatchlist    = watchlistItems.filter { it.isVisibleToAi }
        val tierBlock      = buildTierBlock(generalItems, romanceItems, mangaItems, sourceMode)
        val watchlistBlock = if (useWatchlist) buildWatchlistBlock(aiWatchlist) else ""
        val readlistBlock  = if (useReadlist) buildReadlistBlock(readlistItems) else ""
        val knownBlock     = buildKnownBlock(
            generalItems, romanceItems, mangaItems, aiWatchlist, readlistItems,
            sourceMode, targetMedium, useWatchlist, useReadlist
        )

        if (!customTemplate.isNullOrBlank()) {
            val titleLabel = if (targetMedium == TargetMedium.MANGA) "Tytuł mangi" else "Tytuł anime"
            return buildString {
                append(customTemplate
                    .replace("{TIER_LISTS}", tierBlock)
                    .replace("{WATCHLIST}", watchlistBlock)
                    .replace("{READLIST}", readlistBlock)
                    .replace("{COUNT}", topN.toString()))
                appendLine()
                appendLine()
                if (knownBlock.isNotEmpty()) { append(knownBlock); appendLine() }
                appendLine("Odpowiedz WYŁĄCZNIE w formacie JSON — bez żadnego tekstu przed ani po, bez markdown:")
                append(resultSchema(targetMedium, titleLabel))
            }
        }

        return buildDefaultPrompt(
            topN, tierBlock, watchlistBlock, readlistBlock, knownBlock,
            useWatchlist, useReadlist, sourceMode, targetMedium
        )
    }

    private fun buildTierBlock(
        general: List<AnimeItem>,
        romance: List<AnimeItem>,
        manga: List<AnimeItem>,
        sourceMode: SourceMode
    ) = buildString {
        val canonicalOrder = listOf("SSS", "SS", "S", "A", "B", "C", "D", "E", "F")

        fun appendList(label: String, items: List<AnimeItem>) {
            appendLine("=== $label ===")
            if (items.any { it.enjoymentRating != null }) {
                appendLine(EnjoymentRating.EXPLANATION)
            }
            if (items.any { !it.opinionNote.isNullOrBlank() }) {
                appendLine(OpinionNotes.AI_EXPLANATION)
            }
            var counter = 1
            val byTier = items.sortedBy { it.position }
                .groupBy { it.tierLabel?.uppercase() ?: "Bez tieru" }
            (canonicalOrder + byTier.keys.filter { it !in canonicalOrder }).distinct().forEach { tier ->
                val group = byTier[tier] ?: return@forEach
                if (group.isNotEmpty()) {
                    appendLine("[$tier]")
                    group.forEach { item ->
                        appendLine("${counter++}. ${item.title}${EnjoymentRating.suffix(item)}")
                        OpinionNotes.appendForAi(this, item)
                    }
                }
            }
            appendLine()
        }

        if (sourceMode == SourceMode.BOTH || sourceMode == SourceMode.GENERAL)
            appendList("TIER LISTA OGÓLNA (od najlepszego)", general)
        if (sourceMode == SourceMode.BOTH || sourceMode == SourceMode.ROMANCE)
            appendList("TIER LISTA ROMANS (od najlepszego)", romance)
        // Manga is its own mode rather than part of BOTH: mixing it into an anime
        // recommendation muddies the taste signal the model reads off the tiers.
        if (sourceMode == SourceMode.MANGA)
            appendList("TIER LISTA MANGA (od najlepszej)", manga)
    }

    private fun buildWatchlistBlock(items: List<AnimeItem>) = buildString {
        appendLine("=== WATCHLISTA (anime do obejrzenia) ===")
        items.forEach { appendLine("- ${it.title}") }
        appendLine()
    }

    private fun buildReadlistBlock(items: List<AnimeItem>) = buildString {
        appendLine("=== READLISTA (mangi do przeczytania) ===")
        items.forEach { appendLine("- ${it.title}") }
        appendLine()
    }

    /**
     * Titles the user already has in the target medium but which the tier block above does not
     * carry, so the model can be told to skip them.
     *
     * Tier lists become duplicate exclusions when their medium matches the target. The active flat
     * queue is always included too, so the model cannot recommend an entry already waiting there.
     */
    private fun buildKnownBlock(
        general: List<AnimeItem>,
        romance: List<AnimeItem>,
        manga: List<AnimeItem>,
        watchlist: List<AnimeItem>,
        readlist: List<AnimeItem>,
        sourceMode: SourceMode,
        targetMedium: TargetMedium,
        useWatchlist: Boolean,
        useReadlist: Boolean
    ): String {
        val sourceIsManga = sourceMode == SourceMode.MANGA
        val items = when (targetMedium) {
            TargetMedium.MANGA -> buildList {
                if (!sourceIsManga) addAll(manga)
                if (!useReadlist) addAll(readlist)
            }
            TargetMedium.ANIME -> buildList {
                if (sourceIsManga) addAll(general + romance)
                if (!useWatchlist) addAll(watchlist)
            }
        }
        if (items.isEmpty()) return ""
        val label = if (targetMedium == TargetMedium.MANGA)
            "MANGI JUŻ ZNANE (nie proponuj ich)"
        else
            "ANIME JUŻ ZNANE (nie proponuj ich)"
        return buildString {
            appendLine("=== $label ===")
            items.distinctBy { it.title.lowercase() }.forEach { appendLine("- ${it.title}") }
            appendLine()
        }
    }

    /**
     * Opening line of the prompt. Cross-medium requests claim both fields, because a model told it
     * is only a manga expert tends to discount the anime tiers it is being asked to read.
     */
    private fun expertLine(sourceMode: SourceMode, targetMedium: TargetMedium): String {
        val sourceIsManga = sourceMode == SourceMode.MANGA
        val targetIsManga = targetMedium == TargetMedium.MANGA
        return when {
            sourceIsManga != targetIsManga -> "Jesteś ekspertem od anime i mangi."
            targetIsManga                  -> "Jesteś ekspertem od mangi."
            else                           -> "Jesteś ekspertem od anime."
        }
    }

    private fun buildDefaultPrompt(
        topN: Int,
        tierBlock: String,
        watchlistBlock: String,
        readlistBlock: String,
        knownBlock: String,
        useWatchlist: Boolean,
        useReadlist: Boolean,
        sourceMode: SourceMode,
        targetMedium: TargetMedium
    ) = buildString {
        // The whole prompt has to ask for the target medium, otherwise the model reads an anime
        // tier list and answers with anime titles no matter what the toggle says.
        val isManga    = targetMedium == TargetMedium.MANGA
        val titleLabel = if (isManga) "Tytuł mangi" else "Tytuł anime"
        val plural     = if (isManga) "nowych mang" else "nowych anime"
        val crossMedium = (sourceMode == SourceMode.MANGA) != isManga

        appendLine(expertLine(sourceMode, targetMedium))
        appendLine()
        append(tierBlock)
        append(knownBlock)
        if (crossMedium) {
            val from = if (isManga) "anime" else "mangi"
            val to   = if (isManga) "mangę" else "anime"
            appendLine("UWAGA: powyższe listy to $from, a odpowiedź ma dotyczyć $to. Przełóż gust na drugie medium — te same gatunki, klimat emocjonalny i styl narracji, tylko w innej formie. Adaptacje i pierwowzory tytułów z list powyżej się nie liczą: użytkownik już je zna.")
            appendLine()
        }
        if (useWatchlist) {
            append(watchlistBlock)
            appendLine("Na podstawie gustu użytkownika wynikającego z tier list, wybierz TOP $topN anime z watchlisty, które najprawdopodobniej najbardziej mu się spodobają.")
            appendLine("Weź pod uwagę: gatunki, klimat emocjonalny, styl narracji, mroczność vs lekkość, tempo akcji.")
            appendLine("Jeśli watchlista ma mniej niż $topN tytułów, oceń wszystkie dostępne.")
        } else if (useReadlist) {
            append(readlistBlock)
            appendLine("Na podstawie gustu uzytkownika wynikajacego z tier list, wybierz TOP $topN mang z readlisty, ktore najprawdopodobniej najbardziej mu sie spodobaja.")
            appendLine("Wez pod uwage: gatunki, klimat emocjonalny, styl narracji, mrocznosc vs lekkosc, tempo akcji.")
            appendLine("Jesli readlista ma mniej niz $topN tytulow, ocen wszystkie dostepne.")
        } else {
            appendLine("Na podstawie gustu użytkownika wynikającego z tier list, zaproponuj TOP $topN $plural (nieobecnych w żadnej z powyższych list), które najprawdopodobniej najbardziej mu się spodobają.")
            appendLine("Weź pod uwagę: gatunki, klimat emocjonalny, styl narracji, mroczność vs lekkość, tempo akcji.")
        }
        appendLine()
        appendLine("Odpowiedz WYŁĄCZNIE w formacie JSON — bez żadnego tekstu przed ani po, bez markdown:")
        appendLine(resultSchema(targetMedium, titleLabel))
        appendLine()
        append(
            when {
                useWatchlist -> "WAŻNE: tytuły muszą być DOKŁADNIE takie same jak na watchliście. Cała odpowiedź po polsku."
                useReadlist  -> "WAŻNE: tytuły muszą być DOKŁADNIE takie same jak na readliście. Cała odpowiedź po polsku."
                isManga      -> "WAŻNE: proponuj wyłącznie mangi (nie anime), których NIE MA na żadnej liście powyżej. Cała odpowiedź po polsku."
                else         -> "WAŻNE: proponuj wyłącznie anime (nie mangi), których NIE MA na żadnej liście powyżej. Cała odpowiedź po polsku."
            }
        )
    }

    private fun resultSchema(targetMedium: TargetMedium, titleLabel: String): String =
        if (targetMedium == TargetMedium.MANGA) {
            """{"recommendations":[{"rank":1,"title":"$titleLabel","reason":"Powód po polsku — 2-3 zdania dlaczego pasuje do gustu","volumes":"42+","polishEdition":"Tak"},{"rank":2,"title":"...","reason":"...","volumes":"Nie wiadomo","polishEdition":"Nie / Tak / Nie wiadomo"}]}"""
        } else {
            """{"recommendations":[{"rank":1,"title":"$titleLabel","reason":"Powód po polsku — 2-3 zdania dlaczego pasuje do gustu"},{"rank":2,"title":"...","reason":"..."}]}"""
        }

    fun buildChatPrompt(
        question: String,
        generalItems: List<AnimeItem>,
        romanceItems: List<AnimeItem>,
        mangaItems: List<AnimeItem>,
        watchlistItems: List<AnimeItem>,
        readlistItems: List<AnimeItem>,
        sourceMode: SourceMode,
        targetMedium: TargetMedium,
        includeWatchlist: Boolean,
        includeReadlist: Boolean
    ): String {
        val useWatchlist = targetMedium == TargetMedium.ANIME && includeWatchlist
        val useReadlist  = targetMedium == TargetMedium.MANGA && includeReadlist
        val aiWatchlist    = watchlistItems.filter { it.isVisibleToAi }
        val tierBlock      = buildTierBlock(generalItems, romanceItems, mangaItems, sourceMode)
        val watchlistBlock = if (useWatchlist) buildWatchlistBlock(aiWatchlist) else ""
        val readlistBlock  = if (useReadlist) buildReadlistBlock(readlistItems) else ""
        return buildString {
            append(expertLine(sourceMode, targetMedium).removeSuffix("."))
            appendLine(" Masz dostęp do tier list użytkownika.")
            appendLine()
            append(tierBlock)
            if (useWatchlist) append(watchlistBlock)
            if (useReadlist) append(readlistBlock)
            appendLine("Pytanie: $question")
            appendLine()
            append("Odpowiedz po polsku, konkretnie i zwięźle.")
        }
    }

    fun parseResults(json: String): List<AiRecommendation> {
        val normalized = json.trim()
        val arr = if (normalized.startsWith("[")) {
            JSONArray(normalized) // Backward compatibility with responses generated before JSON Schema.
        } else {
            JSONObject(normalized).getJSONArray("recommendations")
        }
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            AiRecommendation(
                title         = o.getString("title"),
                reason        = o.getString("reason"),
                volumes       = o.optionalText("volumes"),
                polishEdition = o.optionalText("polishEdition")?.normalizeYesNo()
            )
        }
    }

    private fun JSONObject.optionalText(key: String): String? {
        val value = opt(key)
        return value?.takeUnless { it == JSONObject.NULL }?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun String.normalizeYesNo(): String = when (trim().lowercase()) {
        "true", "yes", "tak" -> "Tak"
        "false", "no", "nie" -> "Nie"
        else                   -> this
    }
}
