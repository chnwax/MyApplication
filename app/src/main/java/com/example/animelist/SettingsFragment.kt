package com.example.animelist

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import coil.load
import coil.request.ImageRequest
import coil.imageLoader
import com.google.android.material.snackbar.Snackbar

import com.example.animelist.databinding.FragmentSettingsBinding

class SettingsFragment : Fragment() {

    companion object {
        private val BACKUP_FMT = ThreadLocal.withInitial {
            java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault())
        }
    }

    private val viewModel: AnimeViewModel by activityViewModels()

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private val backupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        viewModel.exportBackupToUri(uri) { success ->
            if (success) snack("Backup zapisany pomyślnie ✓")
            else         snack("Błąd zapisu backupu")
        }
    }

    private val restoreLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        viewModel.importBackupFromUri(uri) { count ->
            if (count >= 0) snack("Przywrócono backup: $count anime ✓")
            else            snack("Błąd — nieprawidłowy plik backupu")
        }
    }

    // ── Data ─────────────────────────────────────────────────────────────────
    private var generalItems: List<AnimeItem> = emptyList()
    private var romanceItems: List<AnimeItem> = emptyList()
    private var malItems:     List<AnimeItem> = emptyList()
    private var offsetItems:  List<AnimeItem> = emptyList()

    private lateinit var malSpinnerAdapter:    ArrayAdapter<String>
    private lateinit var offsetSpinnerAdapter: ArrayAdapter<String>

    private var coverItems:   List<AnimeItem> = emptyList()
    private var coverUrls:    List<String>    = emptyList()
    private var selectedCoverUrl: String?     = null
    private lateinit var coverSpinnerAdapter: ArrayAdapter<String>

    private var lastHistoryHash: Int = -1
    private var lastBreakdownHash: Int = -1  // skip rebuild if items unchanged

    // ── Tab tracking ──────────────────────────────────────────────────────────
    private enum class Tab { BACKUP, HISTORIA, ZDJECIA, ANIME, DANE, MOTYW }
    private var currentTab = Tab.BACKUP
    private var themeTabBuilt = false  // avoid rebuilding theme cards on every tab switch

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupDrawerNav()
        setupBackup()
        setupMalSection()
        setupCropSection()
        setupCoverSection()
        setupDaneSection()
        setupThemeSection()

        viewModel.generalList.observe(viewLifecycleOwner) { generalItems = it; refreshAll(); updateStats() }
        viewModel.romanceList.observe(viewLifecycleOwner) { romanceItems = it; refreshAll(); updateStats() }
        viewModel.watchlist.observe(viewLifecycleOwner)   { updateStats() }

        // Clear list buttons
        setupClearButtons()

        binding.spinnerListTypeMal.onItemSelectedListener    = listenerRefreshMal()
        binding.spinnerListTypeOffset.onItemSelectedListener = listenerRefreshOffset()

        refreshHistoryPanel()

        // Restore saved tab if any
        savedInstanceState?.getString("tab")?.let { tabName ->
            runCatching { Tab.valueOf(tabName) }.getOrNull()?.let { switchTab(it) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("tab", currentTab.name)
    }

    // ── Tab navigation (chip bar) ─────────────────────────────────────────────

    private fun setupDrawerNav() {
        // ← Back / close button
        binding.btnCloseSettings.setOnClickListener {
            activity?.onBackPressedDispatcher?.onBackPressed()
        }
        binding.navItemBackup.setOnClickListener   { switchTab(Tab.BACKUP)   }
        binding.navItemHistoria.setOnClickListener  { switchTab(Tab.HISTORIA) }
        binding.navItemZdjecia.setOnClickListener   { switchTab(Tab.ZDJECIA)  }
        binding.navItemAnime.setOnClickListener     { switchTab(Tab.ANIME)    }
        binding.navItemDane.setOnClickListener      { switchTab(Tab.DANE)     }
        binding.navItemMotyw.setOnClickListener     { switchTab(Tab.MOTYW)    }
    }

    private fun closeDrawer() { /* no-op — drawer removed */ }

    private fun switchTab(tab: Tab) {
        currentTab = tab

        // Show/hide tab content
        binding.tabBackup.visibility   = if (tab == Tab.BACKUP)   View.VISIBLE else View.GONE
        binding.tabHistoria.visibility  = if (tab == Tab.HISTORIA)  View.VISIBLE else View.GONE
        binding.tabZdjecia.visibility   = if (tab == Tab.ZDJECIA)   View.VISIBLE else View.GONE
        binding.tabAnime.visibility     = if (tab == Tab.ANIME)     View.VISIBLE else View.GONE
        binding.tabDane.visibility      = if (tab == Tab.DANE)      View.VISIBLE else View.GONE
        binding.tabMotyw.visibility     = if (tab == Tab.MOTYW)     View.VISIBLE else View.GONE

        // Highlight active chip — primary tint on active, ghost style on rest
        val ctx = requireContext()
        val primary = ThemeManager.primaryColor(ctx)
        val chips = listOf(
            Tab.BACKUP   to binding.navItemBackup,
            Tab.HISTORIA to binding.navItemHistoria,
            Tab.ZDJECIA  to binding.navItemZdjecia,
            Tab.ANIME    to binding.navItemAnime,
            Tab.DANE     to binding.navItemDane,
            Tab.MOTYW    to binding.navItemMotyw,
        )
        chips.forEach { (t, btn) ->
            val active = t == tab
            btn.backgroundTintList = android.content.res.ColorStateList.valueOf(
                if (active) android.graphics.Color.argb(30,
                    android.graphics.Color.red(primary),
                    android.graphics.Color.green(primary),
                    android.graphics.Color.blue(primary))
                else android.graphics.Color.TRANSPARENT
            )
            btn.strokeColor = android.content.res.ColorStateList.valueOf(
                if (active) primary
                else android.graphics.Color.parseColor("#33FFFFFF")
            )
            btn.setTextColor(
                if (active) primary
                else androidx.core.content.ContextCompat.getColor(ctx, R.color.text_secondary)
            )
        }

        // Update title
        binding.tvSettingsTabTitle.text = when (tab) {
            Tab.BACKUP   -> "Backup"
            Tab.HISTORIA -> "Historia"
            Tab.ZDJECIA  -> "Zdjęcia"
            Tab.ANIME    -> "Anime"
            Tab.DANE     -> "Dane"
            Tab.MOTYW    -> "Motyw"
        }

        if (tab == Tab.HISTORIA) refreshHistoryPanel()
        if (tab == Tab.MOTYW)    refreshThemeTab()
    }

    // ── Backup ────────────────────────────────────────────────────────────────

    private fun setupBackup() {
        binding.btnBackupExport.setOnClickListener {
            val stamp = BACKUP_FMT.get()!!.format(java.util.Date())
            backupLauncher.launch("animelist_backup_$stamp.json")
        }
        binding.btnBackupImport.setOnClickListener {
            restoreLauncher.launch("application/json")
        }

        // History clear (Historia tab)
        binding.btnClearHistory.setOnClickListener {
            ActionHistory.clear(requireContext())
            lastHistoryHash = -1
            refreshHistoryPanel()
            snack("Historia wyczyszczona")
        }

        // Backdrop limit (Anime tab)
        val prefs = requireContext()
            .getSharedPreferences(AnimeAdapter.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        val savedLimit = prefs.getInt(AnimeAdapter.KEY_BACKDROP_LIMIT, AnimeAdapter.TOP_LIMIT_DEFAULT)
        binding.etBackdropLimit.setText(savedLimit.toString())
        binding.seekBarBackdropLimit.progress = savedLimit.coerceAtMost(50)
        binding.tvBackdropLimitValue.text = savedLimit.toString()

        // Seekbar syncs with EditText
        binding.seekBarBackdropLimit.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                val v = progress.coerceAtLeast(1)
                binding.tvBackdropLimitValue.text = v.toString()
                if (fromUser) binding.etBackdropLimit.setText(v.toString())
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })

        binding.btnSaveBackdropLimit.setOnClickListener {
            val raw = binding.etBackdropLimit.text?.toString()?.trim()
            val newLimit = raw?.toIntOrNull()?.coerceAtLeast(1)
            if (newLimit == null) { snack("Podaj poprawną liczbę"); return@setOnClickListener }
            binding.seekBarBackdropLimit.progress = newLimit.coerceAtMost(50)
            binding.tvBackdropLimitValue.text = newLimit.toString()
            prefs.edit().putInt(AnimeAdapter.KEY_BACKDROP_LIMIT, newLimit).apply()
            viewModel.fetchBackdropsUpTo(newLimit, ListType.GENERAL)
            viewModel.fetchBackdropsUpTo(newLimit, ListType.ROMANCE)
            refreshOffsetSpinner()
            refreshCoverSpinner()
            snack("Limit tła ustawiony na $newLimit anime ✓")
        }
    }

    // ── Dane tab: Statusy + Czas ──────────────────────────────────────────────

    private fun setupDaneSection() {
        binding.btnRefreshOngoingSettings.setOnClickListener {
            startStatusRefreshSettings()
        }
        binding.btnCalcTimeSettings.setOnClickListener {
            startCalcTimeSettings()
        }
        binding.btnRefreshScoresSettings.setOnClickListener {
            startScoreRefreshSettings()
        }
    }

    private fun startStatusRefreshSettings() {
        binding.btnRefreshOngoingSettings.isEnabled = false
        binding.pbStatusySettings.visibility = View.VISIBLE
        binding.pbStatusySettings.max = 1
        binding.pbStatusySettings.progress = 0
        binding.tvStatusyInfoSettings.visibility = View.VISIBLE
        binding.tvStatusyInfoSettings.text = "Skanowanie statusów…"

        viewModel.refreshWatchlistOngoingStatus(
            onProgress = { current, total ->
                if (_binding == null) return@refreshWatchlistOngoingStatus
                binding.pbStatusySettings.max = total
                binding.pbStatusySettings.progress = current
                binding.tvStatusyInfoSettings.text = "$current / $total"
            },
            onDone = {
                if (_binding == null) return@refreshWatchlistOngoingStatus
                binding.btnRefreshOngoingSettings.isEnabled = true
                binding.pbStatusySettings.visibility = View.GONE
                binding.tvStatusyInfoSettings.text = "✓ Statusy zaktualizowane"
                binding.root.postDelayed({
                    if (_binding != null) binding.tvStatusyInfoSettings.visibility = View.GONE
                }, 3000)
            }
        )
    }

    private fun startScoreRefreshSettings() {
        val watchlist = viewModel.watchlist.value
        if (watchlist.isNullOrEmpty()) {
            snack("Watchlista jest pusta")
            return
        }
        val withMalId = watchlist.count { it.malId != null }
        if (withMalId == 0) {
            snack("Żadne anime nie ma MAL ID — ustaw ID w zakładce Anime")
            return
        }
        binding.btnRefreshScoresSettings.isEnabled = false
        binding.pbScoresSettings.visibility = View.VISIBLE
        binding.pbScoresSettings.max = withMalId
        binding.pbScoresSettings.progress = 0
        binding.tvScoresInfoSettings.visibility = View.VISIBLE
        binding.tvScoresInfoSettings.text = "Pobieranie ocen…"

        viewModel.refreshWatchlistScores(
            onProgress = { current, total ->
                if (_binding == null) return@refreshWatchlistScores
                binding.pbScoresSettings.max = total
                binding.pbScoresSettings.progress = current
                binding.tvScoresInfoSettings.text = "$current / $total"
            },
            onDone = {
                if (_binding == null) return@refreshWatchlistScores
                binding.btnRefreshScoresSettings.isEnabled = true
                binding.pbScoresSettings.visibility = View.GONE
                binding.tvScoresInfoSettings.text = "✓ Oceny MAL zaktualizowane"
                binding.root.postDelayed({
                    if (_binding != null) binding.tvScoresInfoSettings.visibility = View.GONE
                }, 3000)
            }
        )
    }

    private fun startCalcTimeSettings() {
        binding.btnCalcTimeSettings.isEnabled = false
        binding.pbCzasSettings.visibility = View.VISIBLE
        binding.pbCzasSettings.max = 1
        binding.pbCzasSettings.progress = 0
        binding.tvCzasInfoSettings.visibility = View.VISIBLE
        binding.tvCzasInfoSettings.text = "Pobieranie danych z Jikan…"
        binding.layoutTotalTimeResult.visibility = View.GONE
        binding.cardAnimeBreakdown.visibility = View.GONE

        viewModel.refreshAllListsTotalTime(
            onProgress = { current, total ->
                if (_binding == null) return@refreshAllListsTotalTime
                binding.pbCzasSettings.max = total
                binding.pbCzasSettings.progress = current
                binding.tvCzasInfoSettings.text = "$current / $total"
            },
            onDone = {
                if (_binding == null) return@refreshAllListsTotalTime
                binding.btnCalcTimeSettings.isEnabled = true
                binding.pbCzasSettings.visibility = View.GONE

                val (hours, minutes) = viewModel.calculateTotalWatchTimeAllLists()
                if (hours == 0 && minutes == 0) {
                    binding.tvCzasInfoSettings.text = "Brak danych — upewnij się że anime mają MAL ID"
                } else {
                    val days = hours / 24; val h = hours % 24
                    binding.tvTotalTimeResult.text = when {
                        days > 0 -> "${days}d ${h}h ${minutes}min"
                        else     -> "${hours}h ${minutes}min"
                    }
                    val allItems = (viewModel.generalList.value ?: emptyList()) +
                                   (viewModel.romanceList.value ?: emptyList())
                    val count = allItems.size
                    binding.tvTotalTimeLabelResult.text = " łącznie ($count anime)"
                    binding.layoutTotalTimeResult.visibility = View.VISIBLE
                    binding.tvCzasInfoSettings.text = "✓ Obliczono"

                    // Build per-anime breakdown
                    buildAnimeBreakdown(allItems)
                }
            }
        )
    }

    private fun buildAnimeBreakdown(items: List<AnimeItem>) {
        if (_binding == null) return
        val newHash = items.map { it.id to it.totalEpisodes to it.episodeDuration }.hashCode()
        if (newHash == lastBreakdownHash) return
        lastBreakdownHash = newHash
        binding.llAnimeBreakdown.removeAllViews()

        val density     = resources.displayMetrics.density
        val padV        = (6  * density).toInt()
        val dividerH    = (1  * density).toInt()
        val colorPrimary = resources.getColor(R.color.text_primary, null)
        val colorHint    = resources.getColor(R.color.text_hint,    null)
        val colorGold    = resources.getColor(R.color.neon_gold,    null)
        val colorDivider = resources.getColor(R.color.stroke_subtle, null)

        // Sort: items with data first, then by list type + position
        val sorted = items.sortedWith(compareByDescending<AnimeItem> { it.totalEpisodes != null && it.episodeDuration != null }
            .thenBy { it.listType.ordinal }
            .thenBy { it.position })

        sorted.forEachIndexed { idx, item ->
            val eps = item.totalEpisodes
            val dur = item.episodeDuration

            // Row container
            val row = android.widget.LinearLayout(requireContext()).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, padV, 0, padV)
            }

            // Position badge text
            val tvPos = TextView(requireContext()).apply {
                text = "#${item.position}"
                textSize = 10f
                setTextColor(colorHint)
                minWidth = (36 * density).toInt()
            }

            // Title
            val tvTitle = TextView(requireContext()).apply {
                text = item.title
                textSize = 13f
                setTextColor(colorPrimary)
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                ).apply { marginStart = (8 * density).toInt() }
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }

            // Time / episode info
            val timeText = if (eps != null && dur != null) {
                val totalMin = eps * dur
                val h = totalMin / 60; val m = totalMin % 60
                val timeStr = if (h > 0) "${h}h${m}m" else "${m}m"
                "$eps ep · $timeStr"
            } else if (eps != null) {
                "$eps ep"
            } else {
                "—"
            }
            val tvTime = TextView(requireContext()).apply {
                text = timeText
                textSize = 12f
                setTextColor(if (eps != null && dur != null) colorGold else colorHint)
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = (8 * density).toInt() }
            }

            row.addView(tvPos)
            row.addView(tvTitle)
            row.addView(tvTime)
            binding.llAnimeBreakdown.addView(row)

            // Divider (not after last)
            if (idx < sorted.size - 1) {
                val divider = View(requireContext()).apply {
                    layoutParams = android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT, dividerH
                    )
                    setBackgroundColor(colorDivider)
                }
                binding.llAnimeBreakdown.addView(divider)
            }
        }

        binding.cardAnimeBreakdown.visibility = View.VISIBLE
    }

    // ── MAL ID section ────────────────────────────────────────────────────────

    private fun setupMalSection() {
        val listTypeLabels = listOf("Ogólna", "Romans")
        fun makeListTypeAdapter() = ArrayAdapter(requireContext(),
            android.R.layout.simple_spinner_item, listTypeLabels)
            .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        binding.spinnerListTypeMal.adapter    = makeListTypeAdapter()
        binding.spinnerListTypeOffset.adapter = makeListTypeAdapter()

        malSpinnerAdapter = ArrayAdapter(requireContext(),
            android.R.layout.simple_spinner_item, mutableListOf<String>())
        malSpinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerAnimeItemMal.adapter = malSpinnerAdapter

        offsetSpinnerAdapter = ArrayAdapter(requireContext(),
            android.R.layout.simple_spinner_item, mutableListOf<String>())
        offsetSpinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerAnimeItemOffset.adapter = offsetSpinnerAdapter

        binding.spinnerAnimeItemMal.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                binding.etMalId.setText(malItems.getOrNull(pos)?.malId?.toString() ?: "")
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        binding.spinnerAnimeItemOffset.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                loadCropEditor(offsetItems.getOrNull(pos))
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        binding.btnSaveMalId.setOnClickListener {
            val item = malItems.getOrNull(binding.spinnerAnimeItemMal.selectedItemPosition) ?: return@setOnClickListener
            val raw  = binding.etMalId.text?.toString()?.trim()
            val malId = if (raw.isNullOrEmpty()) null else raw.toIntOrNull()
            if (!raw.isNullOrEmpty() && malId == null) { snack("Nieprawidłowy MAL ID"); return@setOnClickListener }
            viewModel.updateMalId(item, malId)
            snack(if (malId != null) "MAL ID $malId zapisany — obraz zostanie odświeżony" else "MAL ID usunięty")
        }

        binding.btnAutoAssignMalIds.setOnClickListener {
            binding.btnAutoAssignMalIds.isEnabled = false
            binding.tvAutoAssignProgress.visibility = View.VISIBLE
            binding.tvAutoAssignProgress.text = "Szukanie..."
            viewModel.autoAssignMalIds(
                onProgress = { current, total ->
                    binding.tvAutoAssignProgress.text = "Przypisuję $current / $total..."
                },
                onResult = { assigned ->
                    binding.btnAutoAssignMalIds.isEnabled = true
                    binding.tvAutoAssignProgress.visibility = View.GONE
                    snack("Przypisano MAL ID dla $assigned anime ✓")
                    refreshAll()
                }
            )
        }
    }

    // ── Crop section ─────────────────────────────────────────────────────────

    private fun setupCropSection() {
        // Pass card height in pixels to overlay — measured after layout
        binding.cropContainer.post {
            if (_binding == null) return@post
            val cardHeightPx = 150f * resources.displayMetrics.density
            binding.cropOverlay.cardHeightPx = cardHeightPx
        }

        // Live drag → update preview in real-time
        binding.cropOverlay.onPositionChanged = { cx, cy ->
            binding.ivPreview.cropCx = cx
            binding.ivPreview.cropCy = cy
            binding.ivPreview.applyMatrix()
        }

        binding.btnSaveOffset.setOnClickListener {
            val item = offsetItems.getOrNull(binding.spinnerAnimeItemOffset.selectedItemPosition)
                ?: return@setOnClickListener
            viewModel.updateImageOffset(item.id, binding.cropOverlay.cropCx, binding.cropOverlay.cropCy)
            snack("Kadr zapisany ✓")
        }

        binding.btnResetOffset.setOnClickListener {
            val item = offsetItems.getOrNull(binding.spinnerAnimeItemOffset.selectedItemPosition)
                ?: return@setOnClickListener
            binding.cropOverlay.setPosition(0.5f, 0.5f)
            binding.ivPreview.cropCx = 0.5f
            binding.ivPreview.cropCy = 0.5f
            binding.ivPreview.applyMatrix()
            viewModel.updateImageOffset(item.id, 0.5f, 0.5f)
            snack("Kadr zresetowany do środka")
        }
    }

    // ── Cover section ─────────────────────────────────────────────────────────

    private fun setupCoverSection() {
        coverSpinnerAdapter = ArrayAdapter(requireContext(),
            android.R.layout.simple_spinner_item, mutableListOf<String>())
        coverSpinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerAnimeItemCover.adapter = coverSpinnerAdapter

        val listTypeLabelsForCover = listOf("Ogólna", "Romans")
        val coverListTypeAdapter = ArrayAdapter(requireContext(),
            android.R.layout.simple_spinner_item, listTypeLabelsForCover).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        binding.spinnerListTypeCover.adapter = coverListTypeAdapter
        binding.spinnerListTypeCover.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = refreshCoverSpinner()
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        binding.btnFetchCovers.setOnClickListener  { fetchCoversForSelected() }
        binding.btnApplyCover.setOnClickListener   { applySelectedCover() }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden) refreshHistoryPanel()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        lastHistoryHash = -1
        themeTabBuilt = false
        lastBreakdownHash = -1
        // Prevent adapter → Activity context leaks
        _binding?.spinnerAnimeItemMal?.adapter    = null
        _binding?.spinnerAnimeItemOffset?.adapter = null
        _binding?.spinnerAnimeItemCover?.adapter  = null
        _binding?.spinnerListTypeMal?.onItemSelectedListener    = null
        _binding?.spinnerListTypeOffset?.onItemSelectedListener = null
        _binding?.spinnerListTypeCover?.onItemSelectedListener  = null
        // Clear large mutable state to free memory
        coverUrls  = emptyList()
        coverItems = emptyList()
        _binding = null
    }

    // ── History panel ─────────────────────────────────────────────────────────

    private fun refreshHistoryPanel() {
        if (_binding == null) return
        val entries = ActionHistory.get(requireContext())
        val newHash = entries.hashCode()
        if (newHash == lastHistoryHash) return
        lastHistoryHash = newHash

        binding.tvHistoryEmpty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        binding.llHistoryEntries.removeAllViews()
        val density = resources.displayMetrics.density
        val minW    = (80 * density).toInt()
        val padH    = (8  * density).toInt()
        val colorHint    = resources.getColor(R.color.text_hint,    null)
        val colorPrimary = resources.getColor(R.color.text_primary, null)
        entries.forEach { entry ->
            val row = android.widget.LinearLayout(requireContext()).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                setPadding(0, 6, 0, 6)
            }
            val tvTime = TextView(requireContext()).apply {
                text     = ActionHistory.formatTime(entry.timestamp)
                textSize = 11f
                setTextColor(colorHint)
                minimumWidth = minW
            }
            val tvLabel = TextView(requireContext()).apply {
                text     = entry.label
                textSize = 13f
                setTextColor(colorPrimary)
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setPadding(padH, 0, 0, 0)
            }
            row.addView(tvTime)
            row.addView(tvLabel)
            binding.llHistoryEntries.addView(row)
        }
    }

    // ── Public API ────────────────────────────────────────────────────────────

    fun preselectCropFor(item: AnimeItem, type: ListType) {
        if (_binding == null) return
        switchTab(Tab.ZDJECIA)
        val typeIndex = if (type == ListType.ROMANCE) 1 else 0
        binding.spinnerListTypeOffset.setSelection(typeIndex, false)
        binding.root.post {
            if (_binding == null) return@post
            val idx = offsetItems.indexOfFirst { it.id == item.id }
            if (idx >= 0) binding.spinnerAnimeItemOffset.setSelection(idx)
            binding.tabZdjecia.post {
                binding.tabZdjecia.smoothScrollTo(0, binding.cropContainer.top - 32)
            }
        }
    }

    // ── Crop editor ───────────────────────────────────────────────────────────

    private fun loadCropEditor(item: AnimeItem?) {
        if (item == null || _binding == null) return

        val localFile = item.localImagePath?.let { java.io.File(it) }?.takeIf { it.exists() }
        val imageSource: Any? = when {
            localFile != null               -> localFile
            !item.backdropUrl.isNullOrEmpty() -> item.backdropUrl
            else                            -> null
        }

        if (imageSource == null) {
            binding.ivFullImage.setImageResource(R.drawable.bg_backdrop_placeholder)
            binding.ivPreview.setImageResource(R.drawable.bg_backdrop_placeholder)
            binding.cropOverlay.setImageSize(1, 1)
            return
        }

        val cx = item.imageOffsetX
        val cy = item.imageOffsetY

        // --- Editor image: regular ImageView with fitCenter --- //
        // We need intrinsic dimensions for the overlay, so use a target callback.
        val fullImgRequest = ImageRequest.Builder(requireContext())
            .data(imageSource)
            .lifecycle(viewLifecycleOwner)
            .target(
                onSuccess = { drawable ->
                    _binding?.ivFullImage?.setImageDrawable(drawable)
                    // Tell overlay how big the image is, then set position
                    _binding?.cropOverlay?.setImageSize(drawable.intrinsicWidth, drawable.intrinsicHeight)
                    _binding?.cropOverlay?.setPosition(cx, cy)
                },
                onError = {
                    _binding?.ivFullImage?.setImageResource(R.drawable.bg_backdrop_placeholder)
                }
            )
            .build()
        requireContext().imageLoader.enqueue(fullImgRequest)

        // --- Preview: PannableImageView at exact 150dp = identical to tier-list card --- //
        // No crossfade: CrossfadeDrawable has intrinsicWidth=-1, breaking applyMatrix().
        val previewRequest = ImageRequest.Builder(requireContext())
            .data(imageSource)
            .lifecycle(viewLifecycleOwner)
            .target(
                onSuccess = { drawable ->
                    val pv = _binding?.ivPreview ?: return@target
                    pv.setImageDrawable(drawable)
                    pv.post {
                        pv.cropCx = cx
                        pv.cropCy = cy
                        pv.applyMatrix()
                    }
                },
                onError = { _binding?.ivPreview?.setImageResource(R.drawable.bg_backdrop_placeholder) }
            )
            .build()
        requireContext().imageLoader.enqueue(previewRequest)
    }

    // ── List helpers ──────────────────────────────────────────────────────────

    private fun currentMalList()    = if (binding.spinnerListTypeMal.selectedItemPosition == 1)    romanceItems else generalItems
    private fun currentOffsetList() = if (binding.spinnerListTypeOffset.selectedItemPosition == 1) romanceItems else generalItems

    private fun refreshAll() { refreshMalSpinner(); refreshOffsetSpinner(); refreshCoverSpinner() }

    private fun refreshMalSpinner() {
        if (_binding == null) return
        malItems = currentMalList()
        val labels = malItems.map {
            "#${it.position} ${it.title}${if (it.malId != null) " [ID:${it.malId}]" else ""}"
        }
        val prevPos = binding.spinnerAnimeItemMal.selectedItemPosition.coerceAtLeast(0)
        malSpinnerAdapter.clear()
        malSpinnerAdapter.addAll(labels)
        binding.etMalId.setText(malItems.getOrNull(prevPos)?.malId?.toString() ?: "")
    }

    private fun refreshOffsetSpinner() {
        if (_binding == null) return
        val prefs = requireContext().getSharedPreferences(AnimeAdapter.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        val limit = prefs.getInt(AnimeAdapter.KEY_BACKDROP_LIMIT, AnimeAdapter.TOP_LIMIT_DEFAULT)
        offsetItems = currentOffsetList().filter { it.position <= limit }
        val labels = offsetItems.map { "#${it.position} ${it.title}" }
        val prevPos = binding.spinnerAnimeItemOffset.selectedItemPosition.coerceAtLeast(0)
        offsetSpinnerAdapter.clear()
        offsetSpinnerAdapter.addAll(labels)
        loadCropEditor(offsetItems.getOrNull(prevPos))
    }

    private fun listenerRefreshMal() = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = refreshMalSpinner()
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }

    private fun listenerRefreshOffset() = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = refreshOffsetSpinner()
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }

    // ── Cover picker ─────────────────────────────────────────────────────────

    private fun refreshCoverSpinner() {
        if (_binding == null) return
        val isRomance = binding.spinnerListTypeCover.selectedItemPosition == 1
        coverItems = if (isRomance) romanceItems else generalItems
        val labels = coverItems.map { "#${it.position} ${it.title}" }
        coverSpinnerAdapter.clear()
        coverSpinnerAdapter.addAll(labels)
        selectedCoverUrl = null
        binding.hsvCovers.visibility        = View.GONE
        binding.layoutApplyCover.visibility = View.GONE
        binding.llCoverThumbnails.removeAllViews()
    }

    private fun fetchCoversForSelected() {
        if (_binding == null) return
        val item = coverItems.getOrNull(binding.spinnerAnimeItemCover.selectedItemPosition) ?: run {
            snack("Wybierz anime"); return
        }
        val malId = item.malId ?: run {
            snack("To anime nie ma ustawionego MAL ID — ustaw go w zakładce Anime"); return
        }
        binding.progressCovers.visibility   = View.VISIBLE
        binding.hsvCovers.visibility        = View.GONE
        binding.layoutApplyCover.visibility = View.GONE
        binding.llCoverThumbnails.removeAllViews()
        selectedCoverUrl = null
        binding.tvCoverHint.text = "Pobieranie okładek z Jikan..."

        viewModel.fetchCoversForAnime(malId) { urls ->
            if (_binding == null) return@fetchCoversForAnime
            binding.progressCovers.visibility = View.GONE
            coverUrls = urls
            if (urls.isEmpty()) {
                snack("Brak okładek dla tego anime")
                binding.tvCoverHint.text = "Nie znaleziono okładek."
                return@fetchCoversForAnime
            }
            binding.tvCoverHint.text = "Znaleziono ${urls.size} okładek — dotknij aby wybrać:"
            binding.hsvCovers.visibility = View.VISIBLE

            val density = resources.displayMetrics.density
            val thumbW = (80 * density).toInt()
            val thumbH = (110 * density).toInt()
            val margin = (6 * density).toInt()

            urls.forEachIndexed { index, url ->
                val imageView = android.widget.ImageView(requireContext()).apply {
                    layoutParams = android.widget.LinearLayout.LayoutParams(thumbW, thumbH).apply {
                        setMargins(if (index == 0) 0 else margin, 0, 0, 0)
                    }
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    alpha = 0.6f
                    setOnClickListener { selectCover(index, this) }
                }
                imageView.load(url) {
                    placeholder(R.drawable.bg_backdrop_placeholder)
                    error(R.drawable.bg_backdrop_placeholder)
                }
                binding.llCoverThumbnails.addView(imageView)
            }
        }
    }

    private fun selectCover(index: Int, tappedView: android.widget.ImageView) {
        if (_binding == null) return
        selectedCoverUrl = coverUrls.getOrNull(index) ?: return
        for (i in 0 until binding.llCoverThumbnails.childCount) {
            val child = binding.llCoverThumbnails.getChildAt(i) as? android.widget.ImageView
            child?.alpha = if (i == index) 1.0f else 0.35f
        }
        // Show layout FIRST so ImageView has proper measured dimensions for Coil
        binding.layoutApplyCover.visibility = View.VISIBLE
        binding.ivSelectedCoverPreview.post {
            binding.ivSelectedCoverPreview.load(selectedCoverUrl) {
                placeholder(R.drawable.bg_backdrop_placeholder)
                crossfade(200)
            }
        }
    }

    private fun applySelectedCover() {
        if (_binding == null) return
        val url  = selectedCoverUrl ?: run { snack("Wybierz okładkę"); return }
        val item = coverItems.getOrNull(binding.spinnerAnimeItemCover.selectedItemPosition) ?: return
        binding.btnApplyCover.isEnabled = false
        binding.btnApplyCover.text = "Zapisywanie..."

        viewModel.applySelectedCover(item, url) { ok ->
            if (_binding == null) return@applySelectedCover
            binding.btnApplyCover.isEnabled = true
            binding.btnApplyCover.text = "Ustaw jako tło"
            if (ok) snack("Okładka ustawiona ✓ — przewiń by zobaczyć efekt")
            else    snack("Błąd pobierania okładki")
        }
    }

    // ── Motyw kolorystyczny ───────────────────────────────────────────────────

    private fun setupThemeSection() {
        // intentionally empty — theme cards built lazily in refreshThemeTab()
    }

    /**
     * Buduje karty wyboru motywu programowo — każda paleta = jedna karta.
     * Wywołane przy pierwszym wejściu w tab MOTYW oraz po powrocie.
     */
    private fun refreshThemeTab() {
        if (_binding == null) return
        if (themeTabBuilt) return  // cards are stable — only rebuilt after recreate()
        themeTabBuilt = true
        val container = binding.llThemeCards
        container.removeAllViews()

        val ctx      = requireContext()
        val density  = resources.displayMetrics.density
        val dp8      = (8  * density).toInt()
        val dp12     = (12 * density).toInt()
        val dp14     = (14 * density).toInt()
        val dp16     = (16 * density).toInt()
        val dp44     = (44 * density).toInt()

        val currentTheme = ThemeManager.getTheme(ctx)

        AppTheme.values().forEach { theme ->
val isSelected = theme == currentTheme
            val accentColor = android.graphics.Color.parseColor(theme.primaryHex)

            // Karta motywu
            val card = com.google.android.material.card.MaterialCardView(ctx).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp8 }
                radius = dp14.toFloat()
                cardElevation = 0f
                strokeWidth = if (isSelected) (2 * density).toInt() else (1 * density).toInt()
                strokeColor = if (isSelected) accentColor
                              else android.graphics.Color.parseColor("#33FFFFFF")
                setCardBackgroundColor(
                    if (isSelected)
                        android.graphics.Color.argb(40,
                            android.graphics.Color.red(accentColor),
                            android.graphics.Color.green(accentColor),
                            android.graphics.Color.blue(accentColor))
                    else
                        androidx.core.content.ContextCompat.getColor(ctx, R.color.glass_card_bg)
                )
            }

            val row = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp16, dp12, dp16, dp12)
            }

            // Kółko z kolorem motywu
            val colorDot = android.widget.TextView(ctx).apply {
                text = theme.emoji
                textSize = 22f
                layoutParams = android.widget.LinearLayout.LayoutParams(dp44, dp44).apply {
                    marginEnd = dp12
                }
                gravity = android.view.Gravity.CENTER
                // Tło — wypełnione akcentem
                val dot = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(android.graphics.Color.argb(30,
                        android.graphics.Color.red(accentColor),
                        android.graphics.Color.green(accentColor),
                        android.graphics.Color.blue(accentColor)))
                    setStroke((1 * density).toInt(), android.graphics.Color.argb(80,
                        android.graphics.Color.red(accentColor),
                        android.graphics.Color.green(accentColor),
                        android.graphics.Color.blue(accentColor)))
                }
                background = dot
            }

            // Nazwa motywu
            val tvLabel = android.widget.TextView(ctx).apply {
                text = theme.labelPl
                textSize = 15f
                setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.text_primary))
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            // Znacznik "aktywny"
            val tvActive = android.widget.TextView(ctx).apply {
                text = if (isSelected) "✓  AKTYWNY" else ""
                textSize = 10f
                setTextColor(accentColor)
                letterSpacing = 0.06f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }

            row.addView(colorDot)
            row.addView(tvLabel)
            row.addView(tvActive)
            card.addView(row)

            card.setOnClickListener {
                if (theme == currentTheme) return@setOnClickListener
                ThemeManager.setTheme(ctx, theme)
                requireActivity().recreate()
            }

            container.addView(card)
        }
    }

    private fun updateStats() {
        if (_binding == null) return
        binding.tvStatGeneral.text   = generalItems.size.toString()
        binding.tvStatRomance.text   = romanceItems.size.toString()
        binding.tvStatWatchlist.text = (viewModel.watchlist.value?.size ?: 0).toString()
    }

    private fun setupClearButtons() {
        fun confirm(listName: String, onConfirm: () -> Unit) {
            if (!isAdded) return
            com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                .setTitle("Wyczyść listę")
                .setMessage("Na pewno usunąć wszystkie anime z listy $listName?")
                .setPositiveButton("Usuń wszystko") { _, _ -> onConfirm() }
                .setNegativeButton("Anuluj", null)
                .show()
        }
        binding.btnClearGeneral.setOnClickListener {
            confirm("Ogólna") {
                viewModel.clearList(ListType.GENERAL)
                snack("Lista Ogólna wyczyszczona")
            }
        }
        binding.btnClearRomance.setOnClickListener {
            confirm("Romans") {
                viewModel.clearList(ListType.ROMANCE)
                snack("Lista Romans wyczyszczona")
            }
        }
        binding.btnClearWatchlist.setOnClickListener {
            confirm("Watchlist") {
                viewModel.clearList(ListType.WATCHLIST)
                snack("Watchlista wyczyszczona")
            }
        }
    }

    private fun snack(msg: String) =
        Snackbar.make(requireView(), msg, Snackbar.LENGTH_SHORT).show()
}
