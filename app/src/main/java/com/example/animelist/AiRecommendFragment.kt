package com.example.animelist

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import com.example.animelist.databinding.FragmentAiRecommendBinding
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

class AiRecommendFragment : Fragment() {

    // ── Constants ─────────────────────────────────────────────────────────────
    companion object {
        private const val PREFS_NAME = "anime_ai_prefs"
        private const val KEY_GEMINI  = "gemini_api_key"
        private val COUNTS = listOf(10, 15, 20)
        val COLOR_AI = android.graphics.Color.parseColor("#a78bfa")  // violet — AI tab accent
    }

    // ── Bindings & state ──────────────────────────────────────────────────────
    private var _binding: FragmentAiRecommendBinding? = null
    private val binding get() = _binding!!
    private val vm: AnimeViewModel by activityViewModels()

    // Fragment-scoped coroutine scope — cancelled in onDestroyView
    private var scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private var generalItems:   List<AnimeItem> = emptyList()
    private var romanceItems:   List<AnimeItem> = emptyList()
    private var watchlistItems: List<AnimeItem> = emptyList()

    // ── Lifecycle ─────────────────────────────────────────────────────────────
    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAiRecommendBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Recreate scope if we're returning to the fragment
        if (!scope.isActive) scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

        // Observe lists
        vm.generalList.observe(viewLifecycleOwner) { generalItems = it }
        vm.romanceList.observe(viewLifecycleOwner) { romanceItems = it }
        vm.watchlist.observe(viewLifecycleOwner)   { watchlistItems = it; refreshCounts() }

        // Count spinner
        val spinnerAdapter = android.widget.ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_item,
            COUNTS.map { "$it anime" }
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        binding.spinnerCount.adapter = spinnerAdapter

        // Back button
        binding.btnBack.setOnClickListener {
            (activity as? MainActivity)?.hideAiRecommend()
        }

        // Restore/show saved API key
        val prefs = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedKey = prefs.getString(KEY_GEMINI, "") ?: ""
        binding.etApiKey.setText(savedKey)
        applyKeyState(savedKey.isNotBlank())

        // Listeners
        binding.btnSaveKey.setOnClickListener {
            val key = binding.etApiKey.text?.toString()?.trim() ?: ""
            if (key.isEmpty()) {
                binding.tvKeyError.visibility = View.VISIBLE
                binding.tvKeyError.text = "Klucz nie może być pusty"
                return@setOnClickListener
            }
            prefs.edit().putString(KEY_GEMINI, key).apply()
            applyKeyState(true)
        }

        binding.btnChangeKey.setOnClickListener {
            applyKeyState(false)
        }

        binding.btnAsk.setOnClickListener {
            val key = requireContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_GEMINI, "") ?: ""
            if (key.isBlank()) { applyKeyState(false); return@setOnClickListener }
            val count = COUNTS[binding.spinnerCount.selectedItemPosition]
            launchRecommendation(key, count)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        scope.cancel()
        _binding = null
    }

    // ── Key UI state ──────────────────────────────────────────────────────────

    /** Shows either the key entry form or the request UI depending on [hasKey]. */
    private fun applyKeyState(hasKey: Boolean) {
        binding.layoutApiKey.visibility  = if (hasKey) View.GONE    else View.VISIBLE
        binding.layoutRequest.visibility = if (hasKey) View.VISIBLE else View.GONE
        binding.tvKeyError.visibility = View.GONE
        if (hasKey) {
            val key = requireContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_GEMINI, "") ?: ""
            val masked = if (key.length > 8)
                key.take(4) + "••••••" + key.takeLast(4)
            else "••••••••"
            binding.tvKeyMasked.text = "🔑 $masked"
        }
        refreshCounts()
    }

    private fun refreshCounts() {
        if (_binding == null) return
        val wCount = watchlistItems.count { !it.isSeparator }
        val gCount = generalItems.count   { !it.isSeparator }
        val rCount = romanceItems.count   { !it.isSeparator }
        binding.tvWatchlistCount.text =
            "📋 Watchlista: $wCount  •  Ogólna: $gCount  •  Romans: $rCount"
        binding.btnAsk.isEnabled = wCount > 0
        if (wCount == 0 && binding.layoutRequest.visibility == View.VISIBLE) {
            binding.tvError.visibility = View.VISIBLE
            binding.tvError.text = "⚠️ Watchlista jest pusta — dodaj anime do obejrzenia, żeby AI mogło polecić."
        } else {
            if (binding.tvError.text.startsWith("⚠️")) {
                binding.tvError.visibility = View.GONE
            }
        }
    }

    // ── Recommendation flow ───────────────────────────────────────────────────

    private fun launchRecommendation(apiKey: String, count: Int) {
        setLoading(true)
        binding.llResults.removeAllViews()
        binding.tvResultsHeader.visibility = View.GONE
        binding.tvError.visibility = View.GONE

        scope.launch {
            val prompt = buildPrompt(count)
            val result = withContext(Dispatchers.IO) { callGeminiApi(apiKey, prompt) }
            if (_binding == null) return@launch
            setLoading(false)
            result.fold(
                onSuccess = { json -> showResults(json, count) },
                onFailure = { e  -> showError(e.message ?: "Nieznany błąd") }
            )
        }
    }

    // ── Prompt builder ────────────────────────────────────────────────────────

    private fun buildPrompt(topN: Int): String = buildString {
        appendLine("Jesteś ekspertem od anime. Użytkownik ma swoje oceny w tier listach i chce wiedzieć, które anime z watchlisty powinien obejrzeć jako następne.")
        appendLine()

        // General tier list — separators excluded
        appendLine("=== TIER LISTA OGÓLNA (od najlepszego) ===")
        val generalByTier = generalItems
            .filter { !it.isSeparator }
            .sortedBy { it.position }
            .groupBy { it.tierLabel?.uppercase() ?: "Bez tieru" }
        val tierOrder = listOf("SSS","SS","S","A","B","C","D","E","F")
        (tierOrder + generalByTier.keys.filter { it !in tierOrder }).distinct()
            .forEach { tier ->
                val items = generalByTier[tier] ?: return@forEach
                appendLine("[$tier] ${items.joinToString(", ") { it.title }}")
            }
        appendLine()

        // Romance tier list — separators excluded
        appendLine("=== TIER LISTA ROMANS (od najlepszego) ===")
        val romanceByTier = romanceItems
            .filter { !it.isSeparator }
            .sortedBy { it.position }
            .groupBy { it.tierLabel?.uppercase() ?: "Bez tieru" }
        (tierOrder + romanceByTier.keys.filter { it !in tierOrder }).distinct()
            .forEach { tier ->
                val items = romanceByTier[tier] ?: return@forEach
                appendLine("[$tier] ${items.joinToString(", ") { it.title }}")
            }
        appendLine()

        // Watchlist — separators excluded
        appendLine("=== WATCHLISTA (anime do obejrzenia) ===")
        watchlistItems.filter { !it.isSeparator }.forEach { appendLine("- ${it.title}") }
        appendLine()

        appendLine("Na podstawie gustu użytkownika wynikającego z obu tier list, wybierz TOP $topN anime z watchlisty, które najprawdopodobniej najbardziej mu się spodoba.")
        appendLine("Weź pod uwagę: gatunki, klimat emocjonalny, styl narracji, mroczność vs lekkość, tempo akcji.")
        appendLine("Jeśli watchlista ma mniej niż $topN tytułów, oceń wszystkie dostępne.")
        appendLine()
        appendLine("Odpowiedz WYŁĄCZNIE w formacie JSON — bez żadnego tekstu przed ani po, bez markdown:")
        appendLine("""[{"rank":1,"title":"Dokładny tytuł z watchlisty","reason":"Powód po polsku — 2-3 zdania dlaczego pasuje do gustu"},{"rank":2,...}]""")
        appendLine()
        appendLine("WAŻNE: tytuły muszą być DOKŁADNIE takie same jak na watchliście. Cała odpowiedź po polsku.")
    }

    // ── Gemini API call ───────────────────────────────────────────────────────

    private fun callGeminiApi(apiKey: String, prompt: String): Result<String> = runCatching {
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Content-Type", "application/json")
        conn.doOutput = true
        conn.connectTimeout = 30_000
        conn.readTimeout    = 90_000

        val body = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply { put("text", prompt) })
                    })
                })
            })
            put("generationConfig", JSONObject().apply {
                put("temperature",    0.7)
                put("maxOutputTokens", 8192)
            })
        }.toString()

        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

        val httpCode = conn.responseCode
        val rawResponse = if (httpCode == 200) {
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        } else {
            val errBody = runCatching {
                BufferedReader(InputStreamReader(conn.errorStream ?: conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            }.getOrElse { "" }
            val msg = runCatching { JSONObject(errBody).getJSONObject("error").getString("message") }.getOrElse { errBody.take(300) }
            throw Exception("HTTP $httpCode: $msg")
        }

        // Extract text from Gemini response envelope
        val text = JSONObject(rawResponse)
            .getJSONArray("candidates")
            .getJSONObject(0)
            .getJSONObject("content")
            .getJSONArray("parts")
            .getJSONObject(0)
            .getString("text")
            .trim()
            // Strip any markdown code fences the model might have added despite the prompt
            .removePrefix("```json").removePrefix("```").removeSuffix("```").trim()

        text
    }

    // ── Result rendering ──────────────────────────────────────────────────────

    private fun showResults(jsonText: String, requestedCount: Int) {
        val ctx     = requireContext()
        val density = resources.displayMetrics.density

        val items: List<Pair<String, String>> = try {
            val arr = JSONArray(jsonText)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                obj.getString("title") to obj.getString("reason")
            }
        } catch (e: Exception) {
            showError("Błąd parsowania odpowiedzi AI.\n\n${e.message}\n\nOdpowiedź modelu:\n${jsonText.take(400)}")
            return
        }

        binding.tvResultsHeader.visibility = View.VISIBLE
        binding.tvResultsHeader.text = "✨ Top ${items.size} rekomendacji z watchlisty"
        binding.llResults.removeAllViews()

        items.forEachIndexed { idx, (title, reason) ->
            val card = com.google.android.material.card.MaterialCardView(ctx).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (10 * density).toInt() }
                radius        = (14 * density)
                cardElevation = 0f
                strokeWidth   = (1 * density).toInt()
                strokeColor   = android.graphics.Color.argb(50, 167, 139, 250)
                setCardBackgroundColor(
                    androidx.core.content.ContextCompat.getColor(ctx, R.color.glass_card_bg)
                )
            }

            val row = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                setPadding(
                    (14 * density).toInt(), (12 * density).toInt(),
                    (14 * density).toInt(), (12 * density).toInt()
                )
            }

            // Rank number
            val tvRank = android.widget.TextView(ctx).apply {
                text      = "${idx + 1}"
                textSize  = 20f
                typeface  = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(COLOR_AI)
                gravity   = android.view.Gravity.CENTER_HORIZONTAL or android.view.Gravity.TOP
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    (38 * density).toInt(),
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = (10 * density).toInt()
                    topMargin = (2  * density).toInt()
                }
            }

            // Title + reason column
            val col = android.widget.LinearLayout(ctx).apply {
                orientation  = android.widget.LinearLayout.VERTICAL
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            }

            val tvTitle = android.widget.TextView(ctx).apply {
                text     = title
                textSize = 14f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(
                    androidx.core.content.ContextCompat.getColor(ctx, R.color.text_primary)
                )
            }

            val tvReason = android.widget.TextView(ctx).apply {
                text     = reason
                textSize = 12.5f
                setTextColor(
                    androidx.core.content.ContextCompat.getColor(ctx, R.color.text_secondary)
                )
                setLineSpacing(0f, 1.4f)
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (4 * density).toInt() }
            }

            col.addView(tvTitle)
            col.addView(tvReason)
            row.addView(tvRank)
            row.addView(col)
            card.addView(row)
            binding.llResults.addView(card)
        }

        // Scroll to the results header
        binding.scrollView.post {
            if (_binding != null) {
                binding.scrollView.smoothScrollTo(0, binding.tvResultsHeader.top - (24 * density).toInt())
            }
        }
    }

    // ── Loading state ─────────────────────────────────────────────────────────

    private fun setLoading(loading: Boolean) {
        binding.btnAsk.isEnabled = !loading && watchlistItems.isNotEmpty()
        binding.btnAsk.text      = if (loading) "Pytam AI..." else "Zapytaj AI ✨"
        binding.progressBar.visibility = if (loading) View.VISIBLE else View.GONE
        binding.spinnerCount.isEnabled = !loading
    }

    private fun showError(msg: String) {
        binding.tvError.visibility = View.VISIBLE
        binding.tvError.text = "❌ $msg"
    }
}
