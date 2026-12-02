package com.example.animelist
import dagger.hilt.android.AndroidEntryPoint

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.activityViewModels
import com.example.animelist.databinding.FragmentSettingsDaneBinding
import com.google.android.material.snackbar.Snackbar

@AndroidEntryPoint
class DataSettingsFragment : BaseSettingsFragment() {

    companion object {
        private val STAMP_FMT = ThreadLocal.withInitial {
            java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault())
        }
    }

    private val viewModel: AnimeViewModel by activityViewModels()
    private var _binding: FragmentSettingsDaneBinding? = null
    private val binding get() = _binding!!
    private var lastBreakdownItems: List<AnimeItem>? = null

    private val totalImportLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        if (_binding == null) return@registerForActivityResult
        com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
            .setTitle("Przywróć pełny eksport")
            .setMessage("Zastąpi wszystkie listy, zdjęcia, ustawienia i motywy danymi z pliku ZIP " +
                "(oraz klucze API, jeśli plik je zawiera). Obecnych danych nie da się potem odzyskać " +
                "— w razie wątpliwości najpierw zrób eksport. Kontynuować?")
            .setPositiveButton("Przywróć") { _, _ -> doTotalImport(uri) }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun doTotalImport(uri: android.net.Uri) {
        if (_binding == null) return
        binding.btnTotalImport.isEnabled = false
        binding.btnTotalExport.isEnabled = false
        binding.pbTotalExport.visibility = View.VISIBLE
        binding.tvTotalExportInfo.visibility = View.VISIBLE
        binding.tvTotalExportInfo.text = "Przywracanie…"
        viewModel.importTotalFromUri(uri) { result ->
            if (_binding == null) return@importTotalFromUri
            binding.btnTotalImport.isEnabled = true
            binding.btnTotalExport.isEnabled = true
            binding.pbTotalExport.visibility = View.GONE
            when (result) {
                is ImportResult.Success -> {
                    binding.tvTotalExportInfo.text = "✓ Przywrócono ${result.count} anime"
                    binding.root.postDelayed({
                        if (_binding != null) binding.tvTotalExportInfo.visibility = View.GONE
                    }, 3000)
                }
                is ImportResult.CannotOpenFile -> {
                    binding.tvTotalExportInfo.text = "Błąd: nie można otworzyć pliku"
                    snack("Błąd — nie można otworzyć pliku ZIP")
                }
                is ImportResult.InvalidFormat -> {
                    binding.tvTotalExportInfo.text = "Błąd: nieprawidłowy format"
                    snack("Błąd — nieprawidłowy format pliku")
                }
                is ImportResult.UnknownError -> {
                    binding.tvTotalExportInfo.text = "Błąd: ${result.message}"
                    snack("Błąd importu: ${result.message}")
                }
            }
        }
    }

    private val totalExportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        if (_binding == null) return@registerForActivityResult
        binding.btnTotalExport.isEnabled = false
        binding.pbTotalExport.visibility = View.VISIBLE
        binding.tvTotalExportInfo.visibility = View.VISIBLE
        binding.tvTotalExportInfo.text = "Eksportowanie…"
        val withKeys = includeKeysInNextExport
        includeKeysInNextExport = false
        viewModel.exportTotalToUri(uri, includeApiKeys = withKeys) { success ->
            if (_binding == null) return@exportTotalToUri
            binding.btnTotalExport.isEnabled = true
            binding.pbTotalExport.visibility = View.GONE
            if (success) {
                binding.tvTotalExportInfo.text = "✓ Eksport zakończony pomyślnie"
                binding.root.postDelayed({
                    if (_binding != null) binding.tvTotalExportInfo.visibility = View.GONE
                }, 3000)
            } else {
                binding.tvTotalExportInfo.text = "Błąd eksportu"
                snack("Błąd podczas eksportu")
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsDaneBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.btnTotalExport.setOnClickListener { askAboutApiKeysThenExport() }
        binding.btnTotalImport.setOnClickListener {
            totalImportLauncher.launch("application/zip")
        }
        setupPcSync()
        binding.btnRefreshOngoingSettings.setOnClickListener { startStatusRefreshSettings() }
        binding.btnCalcTimeSettings.setOnClickListener       { startCalcTimeSettings() }
        binding.btnRefreshScoresSettings.setOnClickListener  { startScoreRefreshSettings() }
    }

    /**
     * Set by the dialog below and read once by the export callback. Not saved across a process
     * restart on purpose: if the choice is lost, the safe default (no keys) wins.
     */
    private var includeKeysInNextExport = false

    /**
     * The ZIP is a plain file that typically lands in Downloads or a cloud drive, so the API keys
     * are left out unless the user explicitly asks for them.
     */
    private fun askAboutApiKeysThenExport() {
        if (!isAdded) return
        fun launch(withKeys: Boolean) {
            includeKeysInNextExport = withKeys
            val stamp = checkNotNull(STAMP_FMT.get()).format(java.util.Date())
            totalExportLauncher.launch("animelist_total_$stamp.zip")
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
            .setTitle("Klucze API w eksporcie")
            .setMessage("Plik ZIP nie jest szyfrowany. Jeśli dołączysz klucze Gemini/Groq, każdy, " +
                "kto zobaczy plik, będzie mógł ich użyć. Bez kluczy wszystko inne zostanie " +
                "zapisane — klucze wpiszesz ponownie po przywróceniu.")
            .setPositiveButton("Bez kluczy") { _, _ -> launch(withKeys = false) }
            .setNeutralButton("Dołącz klucze") { _, _ -> launch(withKeys = true) }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    /** "Wysyłaj listy na komputer" — one-time switch; PcSync then pushes on every change. */
    private fun setupPcSync() {
        val ctx = requireContext().applicationContext
        binding.switchPcSync.isChecked = PcSync.isEnabled(ctx)
        binding.btnPcSyncNow.isEnabled = binding.switchPcSync.isChecked
        showPcSyncStatus(PcSync.lastStatus(ctx))
        binding.switchPcSync.setOnCheckedChangeListener { _, checked ->
            PcSync.setEnabled(ctx, checked)
            binding.btnPcSyncNow.isEnabled = checked
            if (checked) sendToPcNow()   // immediate first push, so the PC fills in right away
        }
        binding.btnPcSyncNow.setOnClickListener { sendToPcNow() }
    }

    private fun sendToPcNow() {
        val b = _binding ?: return
        b.btnPcSyncNow.isEnabled = false
        showPcSyncStatus("Szukam komputera…")
        viewModel.pushToPcNow { result ->
            val bb = _binding ?: return@pushToPcNow
            bb.btnPcSyncNow.isEnabled = bb.switchPcSync.isChecked
            showPcSyncStatus(PcSync.lastStatus(requireContext().applicationContext))
            if (result is PcSync.Result.NotFound) {
                snack("Nie znaleziono komputera — uruchom „AnimeApp listy” na PC")
            }
        }
    }

    private fun showPcSyncStatus(text: String?) {
        val b = _binding ?: return
        b.tvPcSyncStatus.text = text
        b.tvPcSyncStatus.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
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
        if (watchlist.isNullOrEmpty()) { snack("Watchlista jest pusta"); return }
        val withMalId = watchlist.count { it.malId != null }
        if (withMalId == 0) { snack("Żadne anime nie ma MAL ID — ustaw ID w zakładce Anime"); return }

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
            onDone = { hours, minutes, contributing, total ->
                if (_binding == null) return@refreshAllListsTotalTime
                binding.btnCalcTimeSettings.isEnabled = true
                binding.pbCzasSettings.visibility = View.GONE

                if (hours == 0 && minutes == 0) {
                    binding.tvCzasInfoSettings.text = "Brak danych — upewnij się że anime mają MAL ID"
                } else {
                    binding.tvTotalTimeResult.text = "${hours}h ${minutes}min"
                    val countLabel = if (contributing < total) "$contributing/$total" else "$total"
                    binding.tvTotalTimeLabelResult.text = " łącznie ($countLabel anime)"
                    binding.layoutTotalTimeResult.visibility = View.VISIBLE
                    binding.tvCzasInfoSettings.text = "✓ Obliczono"
                    val allItems = (viewModel.generalList.value ?: emptyList()) +
                                   (viewModel.romanceList.value ?: emptyList())
                    buildAnimeBreakdown(allItems)
                }
            }
        )
    }

    private fun buildAnimeBreakdown(items: List<AnimeItem>) {
        if (_binding == null) return
        // Compare references + episode-data signature. AnimeItem is a data class so
        // unchanged items are structurally equal — but also do a shallow check to
        // skip rebuild even if a different list reference holds equivalent data.
        val previous = lastBreakdownItems
        val unchanged = previous != null && previous.size == items.size &&
            previous.zip(items).all { (a, b) ->
                a.id == b.id && a.totalEpisodes == b.totalEpisodes && a.episodeDuration == b.episodeDuration
            }
        if (unchanged) return
        lastBreakdownItems = items
        binding.llAnimeBreakdown.removeAllViews()

        val density     = resources.displayMetrics.density
        val padV        = (6  * density).toInt()
        val dividerH    = (1  * density).toInt()
        val colorPrimary = resources.getColor(R.color.text_primary, null)
        val colorHint    = resources.getColor(R.color.text_hint,    null)
        val colorGold    = resources.getColor(R.color.neon_gold,    null)
        val colorDivider = resources.getColor(R.color.stroke_subtle, null)

        val sorted = items.sortedWith(compareByDescending<AnimeItem> { it.totalEpisodes != null && it.episodeDuration != null }
            .thenBy { it.listType.ordinal }
            .thenBy { it.position })

        sorted.forEachIndexed { idx, item ->
            val eps = item.totalEpisodes
            val dur = item.episodeDuration

            val row = android.widget.LinearLayout(requireContext()).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, padV, 0, padV)
            }
            val tvPos = TextView(requireContext()).apply {
                text = "#${item.position}"
                textSize = 10f
                setTextColor(colorHint)
                minWidth = (36 * density).toInt()
            }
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

    override fun onDestroyView() {
        super.onDestroyView()
        lastBreakdownItems = null
        _binding = null
    }

    private fun snack(msg: String) {
        val v = view ?: return
        Snackbar.make(v, msg, Snackbar.LENGTH_SHORT).show()
    }
}
