package com.example.animelist
import dagger.hilt.android.AndroidEntryPoint

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import com.example.animelist.databinding.FragmentAiRecommendBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.json.JSONArray

@AndroidEntryPoint
class AiRecommendFragment : Fragment() {

    companion object {
        const val PREFS_NAME         = "anime_ai_prefs"
        const val KEY_GEMINI         = "gemini_api_key"
        const val KEY_GROQ           = "groq_api_key"
        const val KEY_CUSTOM_PROMPTS = "custom_prompts"
        const val KEY_PROVIDER       = "preferred_provider"
        private val COUNTS = listOf(5, 10, 15, 20)

        /**
         * Marks a "your list is empty" notice so it can be cleared again once the
         * lists fill up, without also clearing a real API error. It is a prefix on
         * the visible text, so it has to stay in sync with the checks below.
         */
        private const val WARN_PREFIX = "Uwaga · "
    }

    private var _binding: FragmentAiRecommendBinding? = null
    private val binding get() = _binding!!
    private val vm:    AnimeViewModel      by activityViewModels()
    private val aiVM:  AiRecommendViewModel by viewModels()

    private var generalItems:   List<AnimeItem> = emptyList()
    private var romanceItems:   List<AnimeItem> = emptyList()
    private var mangaItems:     List<AnimeItem> = emptyList()
    private var watchlistItems: List<AnimeItem> = emptyList()
    private var readlistItems:  List<AnimeItem> = emptyList()
    private var customPrompts: List<Pair<String, String>> = emptyList()
    private val builtinPrompts = AiRepository.BUILTIN_PROMPTS
    private var selectedPromptIndex = 0
    private var isChatMode = false

    private lateinit var promptSpinnerAdapter: android.widget.ArrayAdapter<String>
    private lateinit var countSpinnerAdapter:  android.widget.ArrayAdapter<String>

    @Volatile private var securePrefsCache: android.content.SharedPreferences? = null
    private val securePrefsLock = Any()

    private fun getSecurePrefs(): android.content.SharedPreferences {
        securePrefsCache?.let { return it }
        return synchronized(securePrefsLock) {
            securePrefsCache ?: EncryptedSharedPreferences.create(
                "anime_ai_secure",
                MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
                requireContext().applicationContext,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            ).also { securePrefsCache = it }
        }
    }

    private fun getPrefs() =
        requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentAiRecommendBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        vm.generalList.observe(viewLifecycleOwner) { generalItems  = it; refreshCounts() }
        vm.romanceList.observe(viewLifecycleOwner) { romanceItems  = it; refreshCounts() }
        vm.mangaList.observe(viewLifecycleOwner)   { mangaItems    = it; refreshCounts() }
        vm.watchlist.observe(viewLifecycleOwner)   { watchlistItems = it; refreshCounts() }
        vm.readlist.observe(viewLifecycleOwner)    { readlistItems = it; refreshCounts() }

        aiVM.isLoading.observe(viewLifecycleOwner) { setLoading(it) }
        aiVM.result.observe(viewLifecycleOwner) { res ->
            res ?: return@observe
            res.fold(
                onSuccess = { items -> showResults(items) },
                onFailure = { e    -> showError(friendlyError(e)) }
            )
        }
        aiVM.isChatLoading.observe(viewLifecycleOwner) { setChatLoading(it) }
        aiVM.chatResult.observe(viewLifecycleOwner) { res ->
            res ?: return@observe
            res.fold(
                onSuccess = { text -> showChatResponse(text) },
                onFailure = { e   -> showError(friendlyError(e)) }
            )
        }

        setupCountSpinner()
        setupPromptSpinner()
        setupProviderToggle()
        setupSourceModeToggle()
        setupTargetMediumToggle()
        setupWatchlistSwitch()
        setupReadlistSwitch()
        setupModeToggle()
        setupButtons()
        loadKeysAsync()
        loadCustomPrompts()
    }

    override fun onResume() {
        super.onResume()
        loadCustomPrompts()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden) {
            loadCustomPrompts()
            val sp = securePrefsCache ?: return
            if (_binding == null) return
            applyKeyState((sp.getString(KEY_GEMINI, "") ?: "").isNotBlank() ||
                          (sp.getString(KEY_GROQ,   "") ?: "").isNotBlank())
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    // ── Setup helpers ─────────────────────────────────────────────────────────

    private fun setupCountSpinner() {
        countSpinnerAdapter = android.widget.ArrayAdapter(
            requireContext(), android.R.layout.simple_spinner_item, mutableListOf<String>()
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        binding.spinnerCount.adapter = countSpinnerAdapter
        refreshCountSpinnerLabels()
        binding.spinnerCount.setSelection(1)
    }

    /** The counts are the same either way; only the medium in the label changes. */
    private fun refreshCountSpinnerLabels() {
        val unit = if (aiVM.targetMedium == TargetMedium.MANGA) "mang" else "anime"
        val prevPos = binding.spinnerCount.selectedItemPosition.coerceAtLeast(0)
        countSpinnerAdapter.clear()
        countSpinnerAdapter.addAll(COUNTS.map { "$it $unit" })
        binding.spinnerCount.setSelection(prevPos.coerceAtMost(COUNTS.size - 1))
    }

    private fun setupPromptSpinner() {
        promptSpinnerAdapter = android.widget.ArrayAdapter(
            requireContext(), android.R.layout.simple_spinner_item, mutableListOf("Domyślny")
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        binding.spinnerPrompt.adapter = promptSpinnerAdapter
        binding.spinnerPrompt.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { selectedPromptIndex = pos }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    private fun setupProviderToggle() {
        val saved = getPrefs().getString(KEY_PROVIDER, AiProvider.GEMINI.name)
        aiVM.aiProvider = runCatching { AiProvider.valueOf(saved ?: "") }.getOrDefault(AiProvider.GEMINI)
        binding.toggleProvider.check(
            if (aiVM.aiProvider == AiProvider.GEMINI) R.id.btnProviderGemini else R.id.btnProviderGroq
        )
        binding.toggleProvider.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                aiVM.aiProvider = if (checkedId == R.id.btnProviderGemini) AiProvider.GEMINI else AiProvider.GROQ
                getPrefs().edit().putString(KEY_PROVIDER, aiVM.aiProvider.name).apply()
                refreshCounts()
            }
        }
    }

    private fun setupSourceModeToggle() {
        // Seeded before the listener is attached: the view can be rebuilt (rotation, returning to
        // the screen) while the ViewModel keeps the chosen mode, and the XML default would
        // otherwise quietly disagree with it.
        binding.toggleSourceMode.check(
            when (aiVM.sourceMode) {
                SourceMode.BOTH    -> R.id.btnModeBoth
                SourceMode.GENERAL -> R.id.btnModeGeneral
                SourceMode.ROMANCE -> R.id.btnModeRomance
                SourceMode.MANGA   -> R.id.btnModeManga
            }
        )
        binding.toggleSourceMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                aiVM.sourceMode = when (checkedId) {
                    R.id.btnModeBoth    -> SourceMode.BOTH
                    R.id.btnModeGeneral -> SourceMode.GENERAL
                    R.id.btnModeRomance -> SourceMode.ROMANCE
                    R.id.btnModeManga   -> SourceMode.MANGA
                    else                -> SourceMode.BOTH
                }
                // Picking the manga tier list as the source almost always means the user wants
                // manga back, which is what this screen did before the target became its own
                // toggle. Following along keeps that one-tap path; the target can still be
                // flipped back to anime afterwards.
                if (aiVM.sourceMode == SourceMode.MANGA) binding.toggleTargetMedium.check(R.id.btnTargetManga)
                applyTargetMediumConstraint()
                refreshCountSpinnerLabels()
                refreshCounts()
            }
        }
    }

    private fun setupTargetMediumToggle() {
        binding.toggleTargetMedium.check(
            if (aiVM.targetMedium == TargetMedium.MANGA) R.id.btnTargetManga else R.id.btnTargetAnime
        )
        binding.toggleTargetMedium.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                aiVM.targetMedium =
                    if (checkedId == R.id.btnTargetManga) TargetMedium.MANGA else TargetMedium.ANIME
                applyTargetMediumConstraint()
                refreshCountSpinnerLabels()
                refreshCounts()
            }
        }
    }

    /** Shows the queue matching the requested medium while preserving both choices in the VM. */
    private fun applyTargetMediumConstraint() {
        val isManga = aiVM.targetMedium == TargetMedium.MANGA
        binding.layoutWatchlistOption.visibility = if (isManga) View.GONE else View.VISIBLE
        binding.layoutReadlistOption.visibility  = if (isManga) View.VISIBLE else View.GONE
        binding.switchWatchlist.isEnabled = !isManga
        binding.switchReadlist.isEnabled  = isManga
        refreshWatchlistHint()
        refreshReadlistHint()
    }

    private fun setupModeToggle() {
        binding.toggleMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                isChatMode = checkedId == R.id.btnModeChat
                applyChatMode(isChatMode)
            }
        }
    }

    private fun applyChatMode(chat: Boolean) {
        binding.layoutRecommendOnlyOptions.visibility = if (chat) View.GONE  else View.VISIBLE
        binding.layoutChatInput.visibility            = if (chat) View.VISIBLE else View.GONE
        binding.btnAsk.visibility                     = if (chat) View.GONE  else View.VISIBLE
        binding.btnChatAsk.visibility                 = if (chat) View.VISIBLE else View.GONE
        binding.tvResultsHeader.visibility            = View.GONE
        binding.llResults.removeAllViews()
        binding.cardChatResponse.visibility           = View.GONE
        binding.tvError.visibility                    = View.GONE
    }

    private fun setupWatchlistSwitch() {
        binding.switchWatchlist.isChecked = aiVM.includeWatchlist
        binding.switchWatchlist.setOnCheckedChangeListener { _, isChecked ->
            aiVM.includeWatchlist = isChecked
            refreshWatchlistHint()
            refreshCounts()
        }
        // Runs once the switch has a listener so the hint matches the persisted ViewModel state.
        applyTargetMediumConstraint()
        refreshCountSpinnerLabels()
    }

    private fun setupReadlistSwitch() {
        binding.switchReadlist.isChecked = aiVM.includeReadlist
        binding.switchReadlist.setOnCheckedChangeListener { _, isChecked ->
            aiVM.includeReadlist = isChecked
            refreshReadlistHint()
            refreshCounts()
        }
        applyTargetMediumConstraint()
    }

    private fun refreshWatchlistHint() {
        binding.tvWatchlistModeHint.text = if (aiVM.includeWatchlist)
            "Poleca z listy do obejrzenia"
        else
            "Proponuje nowe anime spoza list"
    }

    private fun refreshReadlistHint() {
        binding.tvReadlistModeHint.text = if (aiVM.includeReadlist)
            "Poleca z listy do przeczytania"
        else
            "Proponuje nowe mangi spoza list"
    }

    private fun setupButtons() {
        binding.btnBack.setOnClickListener { (activity as? MainActivity)?.hideAiRecommend() }

        binding.btnSaveKey.setOnClickListener {
            val gemini = binding.etApiKey.text?.toString()?.trim() ?: ""
            val groq   = binding.etGroqApiKey.text?.toString()?.trim() ?: ""
            if (gemini.isEmpty() && groq.isEmpty()) {
                binding.tvKeyError.visibility = View.VISIBLE
                binding.tvKeyError.text = "Podaj przynajmniej jeden klucz"
                return@setOnClickListener
            }
            getSecurePrefs().edit().putString(KEY_GEMINI, gemini).putString(KEY_GROQ, groq).apply()
            applyKeyState(true)
        }

        binding.btnChangeKey.setOnClickListener { applyKeyState(false) }

        binding.btnAsk.setOnClickListener {
            val keys   = getSecurePrefs()
            val groq   = keys.getString(KEY_GROQ,   "") ?: ""
            val gemini = keys.getString(KEY_GEMINI, "") ?: ""
            when (aiVM.aiProvider) {
                AiProvider.GROQ   -> if (groq.isBlank())   { showError("Brak klucza Groq — ustaw go w sekcji klucza API"); return@setOnClickListener }
                AiProvider.GEMINI -> if (gemini.isBlank()) { showError("Brak klucza Gemini — ustaw go w sekcji klucza API"); return@setOnClickListener }
            }
            val count    = COUNTS[binding.spinnerCount.selectedItemPosition]
            val template = resolveTemplate()
            binding.llResults.removeAllViews()
            binding.tvResultsHeader.visibility = View.GONE
            binding.tvError.visibility = View.GONE
            aiVM.recommend(
                groqKey       = groq.takeIf   { it.isNotBlank() },
                geminiKey     = gemini.takeIf { it.isNotBlank() },
                count         = count,
                generalItems  = generalItems,
                romanceItems  = romanceItems,
                mangaItems    = mangaItems,
                watchlistItems = watchlistItems,
                readlistItems  = readlistItems,
                customTemplate = template
            )
        }

        binding.btnChatAsk.setOnClickListener {
            val keys   = getSecurePrefs()
            val groq   = keys.getString(KEY_GROQ,   "") ?: ""
            val gemini = keys.getString(KEY_GEMINI, "") ?: ""
            when (aiVM.aiProvider) {
                AiProvider.GROQ   -> if (groq.isBlank())   { showError("Brak klucza Groq — ustaw go w sekcji klucza API"); return@setOnClickListener }
                AiProvider.GEMINI -> if (gemini.isBlank()) { showError("Brak klucza Gemini — ustaw go w sekcji klucza API"); return@setOnClickListener }
            }
            val question = binding.etChatQuestion.text?.toString()?.trim() ?: ""
            if (question.isBlank()) { showError("Wpisz pytanie"); return@setOnClickListener }
            binding.cardChatResponse.visibility = View.GONE
            binding.tvError.visibility = View.GONE
            aiVM.askChat(
                groqKey   = groq.takeIf   { it.isNotBlank() },
                geminiKey = gemini.takeIf { it.isNotBlank() },
                question  = question,
                generalItems   = generalItems,
                romanceItems   = romanceItems,
                mangaItems     = mangaItems,
                watchlistItems = watchlistItems,
                readlistItems  = readlistItems
            )
        }
    }

    private fun loadKeysAsync() {
        val appCtx = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val sp = withContext(Dispatchers.IO) {
                securePrefsCache?.let { return@withContext it }
                synchronized(securePrefsLock) {
                    securePrefsCache ?: EncryptedSharedPreferences.create(
                        "anime_ai_secure",
                        MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
                        appCtx,
                        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                    ).also { securePrefsCache = it }
                }
            }
            if (_binding == null) return@launch
            binding.etApiKey.setText(sp.getString(KEY_GEMINI, "") ?: "")
            binding.etGroqApiKey.setText(sp.getString(KEY_GROQ, "") ?: "")
            applyKeyState((sp.getString(KEY_GEMINI, "") ?: "").isNotBlank() ||
                          (sp.getString(KEY_GROQ,   "") ?: "").isNotBlank())
        }
    }

    // ── Custom prompts ────────────────────────────────────────────────────────

    private fun loadCustomPrompts() {
        if (_binding == null) return
        val json = getPrefs().getString(KEY_CUSTOM_PROMPTS, "[]") ?: "[]"
        customPrompts = try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                obj.getString("name") to obj.getString("text")
            }
        } catch (_: Exception) { emptyList() }

        val prevPos = selectedPromptIndex
        promptSpinnerAdapter.clear()
        promptSpinnerAdapter.add("Domyślny")
        builtinPrompts.forEach { promptSpinnerAdapter.add(it.first) }
        customPrompts.forEach { promptSpinnerAdapter.add(it.first) }
        val totalCount = 1 + builtinPrompts.size + customPrompts.size
        val newPos = prevPos.coerceAtMost(totalCount - 1)
        binding.spinnerPrompt.setSelection(newPos)
        selectedPromptIndex = newPos
    }

    private fun resolveTemplate(): String? {
        return when {
            selectedPromptIndex == 0 -> null
            selectedPromptIndex <= builtinPrompts.size -> builtinPrompts[selectedPromptIndex - 1].second
            else -> customPrompts.getOrNull(selectedPromptIndex - builtinPrompts.size - 1)?.second
        }
    }

    // ── Key UI state ──────────────────────────────────────────────────────────

    private fun applyKeyState(hasKey: Boolean) {
        binding.layoutApiKey.visibility  = if (hasKey) View.GONE    else View.VISIBLE
        binding.layoutRequest.visibility = if (hasKey) View.VISIBLE else View.GONE
        binding.tvKeyError.visibility = View.GONE
        if (hasKey) {
            val sp     = getSecurePrefs()
            val gemini = sp.getString(KEY_GEMINI, "") ?: ""
            val groq   = sp.getString(KEY_GROQ,   "") ?: ""
            val parts  = mutableListOf<String>()
            if (groq.isNotBlank())   parts.add("Groq " + maskKey(groq))
            if (gemini.isNotBlank()) parts.add("Gemini " + maskKey(gemini))
            binding.tvKeyMasked.text = parts.joinToString("   ·   ")
            binding.btnProviderGroq.isEnabled   = groq.isNotBlank()
            binding.btnProviderGemini.isEnabled = gemini.isNotBlank()
            if (aiVM.aiProvider == AiProvider.GROQ && groq.isBlank() && gemini.isNotBlank()) {
                aiVM.aiProvider = AiProvider.GEMINI
                binding.toggleProvider.check(R.id.btnProviderGemini)
            } else if (aiVM.aiProvider == AiProvider.GEMINI && gemini.isBlank() && groq.isNotBlank()) {
                aiVM.aiProvider = AiProvider.GROQ
                binding.toggleProvider.check(R.id.btnProviderGroq)
            }
        }
        refreshCounts()
    }

    private fun maskKey(key: String) =
        if (key.length > 8) key.take(4) + "••••" + key.takeLast(4) else "••••••••"

    // ── Counts & validation ───────────────────────────────────────────────────

    private fun refreshCounts() {
        if (_binding == null) return
        val wTotal = watchlistItems.size
        val wCount = watchlistItems.count { it.isVisibleToAi }
        val dCount = readlistItems.size
        val gCount = generalItems.size
        val rCount = romanceItems.size
        val mCount = mangaItems.size
        val wLabel = if (wCount == wTotal) "$wCount" else "$wCount/$wTotal dla AI"
        binding.tvWatchlistCount.text =
            "Watchlista $wLabel  ·  Readlista $dCount  ·  Ogólna $gCount  ·  Romans $rCount  ·  Manga $mCount"

        val canGo = canAsk()
        binding.btnAsk.isEnabled = canGo

        if (!canGo && binding.layoutRequest.visibility == View.VISIBLE) {
            val msg = when {
                aiVM.targetMedium == TargetMedium.ANIME && aiVM.includeWatchlist && wCount == 0 ->
                    WARN_PREFIX + if (wTotal == 0) {
                        "watchlista jest pusta — dodaj anime do obejrzenia, żeby AI mogło polecić."
                    } else {
                        "wszystkie anime z watchlisty są ukryte przed AI."
                    }
                aiVM.targetMedium == TargetMedium.MANGA && aiVM.includeReadlist && dCount == 0 ->
                    WARN_PREFIX + "readlista jest pusta — dodaj mangi do przeczytania, żeby AI mogło polecić."
                !usesActiveQueue() && aiVM.sourceMode == SourceMode.BOTH && gCount == 0 && rCount == 0 ->
                    WARN_PREFIX + "obie listy są puste."
                !usesActiveQueue() && aiVM.sourceMode == SourceMode.GENERAL && gCount == 0 ->
                    WARN_PREFIX + "lista ogólna jest pusta."
                !usesActiveQueue() && aiVM.sourceMode == SourceMode.ROMANCE && rCount == 0 ->
                    WARN_PREFIX + "lista romans jest pusta."
                !usesActiveQueue() && aiVM.sourceMode == SourceMode.MANGA && mCount == 0 ->
                    WARN_PREFIX + "lista manga jest pusta."
                else -> ""
            }
            binding.tvError.visibility = if (msg.isNotEmpty()) View.VISIBLE else View.GONE
            binding.tvError.text = msg
        } else {
            if (binding.tvError.text.startsWith(WARN_PREFIX)) binding.tvError.visibility = View.GONE
        }
    }

    private fun canAsk(): Boolean {
        // Only the already-opened instance: refreshCounts() runs from every list observer the
        // moment the view is created, and opening EncryptedSharedPreferences there (Keystore +
        // disk) on the main thread is exactly what loadKeysAsync() exists to avoid. Until the keys
        // are loaded the request panel is hidden anyway, so "cannot ask yet" is the right answer.
        val sp     = securePrefsCache ?: return false
        val hasKey = when (aiVM.aiProvider) {
            AiProvider.GROQ   -> (sp.getString(KEY_GROQ,   "") ?: "").isNotBlank()
            AiProvider.GEMINI -> (sp.getString(KEY_GEMINI, "") ?: "").isNotBlank()
        }
        if (!hasKey) return false
        return if (usesActiveQueue()) {
            if (aiVM.targetMedium == TargetMedium.MANGA) readlistItems.isNotEmpty()
            else watchlistItems.any { it.isVisibleToAi }
        } else {
            when (aiVM.sourceMode) {
                SourceMode.BOTH    -> generalItems.isNotEmpty() || romanceItems.isNotEmpty()
                SourceMode.GENERAL -> generalItems.isNotEmpty()
                SourceMode.ROMANCE -> romanceItems.isNotEmpty()
                SourceMode.MANGA   -> mangaItems.isNotEmpty()
            }
        }
    }

    private fun usesActiveQueue(): Boolean =
        if (aiVM.targetMedium == TargetMedium.MANGA) aiVM.includeReadlist else aiVM.includeWatchlist

    // ── Result rendering ──────────────────────────────────────────────────────

    private fun showResults(items: List<AiRecommendation>) {
        if (_binding == null) return
        val ctx     = requireContext()
        val density = resources.displayMetrics.density

        binding.tvResultsHeader.visibility = View.VISIBLE
        binding.tvResultsHeader.text = when {
            aiVM.targetMedium == TargetMedium.ANIME && aiVM.includeWatchlist ->
                "Top ${items.size} rekomendacji z watchlisty"
            aiVM.targetMedium == TargetMedium.MANGA && aiVM.includeReadlist ->
                "Top ${items.size} rekomendacji z readlisty"
            aiVM.targetMedium == TargetMedium.MANGA -> "Top ${items.size} rekomendacji nowych mang"
            else                                    -> "Top ${items.size} rekomendacji nowych anime"
        }
        binding.llResults.removeAllViews()

        items.forEachIndexed { idx, item ->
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
            val tvRank = android.widget.TextView(ctx).apply {
                text     = "${idx + 1}"
                textSize = 20f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.primaryColor(ctx))
                gravity  = android.view.Gravity.CENTER_HORIZONTAL or android.view.Gravity.TOP
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    (38 * density).toInt(), android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (10 * density).toInt(); topMargin = (2 * density).toInt() }
            }
            val col = android.widget.LinearLayout(ctx).apply {
                orientation  = android.widget.LinearLayout.VERTICAL
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            }
            val tvTitle = android.widget.TextView(ctx).apply {
                text     = item.title
                textSize = 14f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.text_primary))
            }
            val tvReason = android.widget.TextView(ctx).apply {
                text     = item.reason
                textSize = 12.5f
                setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.text_secondary))
                setLineSpacing(0f, 1.4f)
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (4 * density).toInt() }
            }
            col.addView(tvTitle)
            if (aiVM.targetMedium == TargetMedium.MANGA) {
                col.addView(android.widget.TextView(ctx).apply {
                    val edition = item.polishEdition ?: "Nie wiadomo"
                    val volumes = item.volumes ?: "Nie wiadomo"
                    text = "Wydanie PL: $edition   ·   Tomy: $volumes"
                    textSize = 12f
                    setTextColor(ThemeManager.primaryColor(ctx))
                    setBackgroundResource(R.drawable.bg_pill_neutral)
                    setPadding(
                        (8 * density).toInt(), (4 * density).toInt(),
                        (8 * density).toInt(), (4 * density).toInt()
                    )
                    layoutParams = android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = (7 * density).toInt() }
                })
            }
            col.addView(tvReason)
            row.addView(tvRank)
            row.addView(col)
            card.addView(row)
            binding.llResults.addView(card)
        }

        binding.scrollView.post {
            if (_binding != null)
                binding.scrollView.smoothScrollTo(0, binding.tvResultsHeader.top - (24 * density).toInt())
        }
    }

    // ── Loading & error ───────────────────────────────────────────────────────

    private fun setLoading(loading: Boolean) {
        if (_binding == null) return
        binding.btnAsk.isEnabled   = !loading && canAsk()
        binding.btnAsk.text        = if (loading) "Pytam AI…" else "Zapytaj AI"
        binding.progressBar.visibility  = if (loading) View.VISIBLE else View.GONE
        binding.spinnerCount.isEnabled  = !loading
        binding.spinnerPrompt.isEnabled = !loading
        binding.toggleProvider.isEnabled     = !loading
        binding.toggleSourceMode.isEnabled   = !loading
        binding.toggleTargetMedium.isEnabled = !loading
        binding.switchWatchlist.isEnabled  = !loading && aiVM.targetMedium != TargetMedium.MANGA
        binding.switchReadlist.isEnabled   = !loading && aiVM.targetMedium == TargetMedium.MANGA
    }

    private fun setChatLoading(loading: Boolean) {
        if (_binding == null) return
        binding.btnChatAsk.isEnabled      = !loading
        binding.btnChatAsk.text           = if (loading) "Pytam AI…" else "Zapytaj AI"
        binding.progressBar.visibility    = if (loading) View.VISIBLE else View.GONE
        binding.etChatQuestion.isEnabled     = !loading
        binding.toggleProvider.isEnabled     = !loading
        binding.toggleSourceMode.isEnabled   = !loading
        binding.toggleTargetMedium.isEnabled = !loading
        binding.switchWatchlist.isEnabled  = !loading && aiVM.targetMedium != TargetMedium.MANGA
        binding.switchReadlist.isEnabled   = !loading && aiVM.targetMedium == TargetMedium.MANGA
        binding.toggleMode.isEnabled       = !loading
    }

    private fun showChatResponse(text: String) {
        if (_binding == null) return
        binding.tvChatResponse.text       = text
        binding.cardChatResponse.visibility = View.VISIBLE
        binding.scrollView.post {
            if (_binding != null) {
                val density = resources.displayMetrics.density
                binding.scrollView.smoothScrollTo(0, binding.cardChatResponse.top - (24 * density).toInt())
            }
        }
    }

    private fun friendlyError(e: Throwable): String {
        val msg  = e.message ?: return "Nieznany błąd"
        val code = Regex("HTTP (\\d{3})").find(msg)?.groupValues?.get(1)?.toIntOrNull()
        return when (code) {
            401              -> "Nieprawidłowy klucz API — sprawdź klucz w ustawieniach"
            429              -> "Przekroczono limit zapytań — spróbuj za chwilę"
            in 500..599      -> "Serwer AI niedostępny ($code) — spróbuj za chwilę"
            else             -> msg.takeIf { it.isNotBlank() } ?: "Nieznany błąd"
        }
    }

    private fun showError(msg: String) {
        if (_binding == null) return
        binding.tvError.visibility = View.VISIBLE
        binding.tvError.text = msg
    }
}
