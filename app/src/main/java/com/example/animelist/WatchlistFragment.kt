package com.example.animelist

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.animelist.databinding.FragmentWatchlistBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class WatchlistFragment : Fragment() {

    private var _binding: FragmentWatchlistBinding? = null
    private val binding get() = _binding!!
    private val vm: AnimeViewModel by activityViewModels()
    private var adapter: WatchlistAdapter? = null
    private var itemTouchHelper: ItemTouchHelper? = null
    private var activeDialog: androidx.appcompat.app.AlertDialog? = null
    private var activeSheet: AnimeDetailBottomSheet? = null

    /** Cycling sort modes: MANUAL → SCORE_DESC → SCORE_ASC → ALPHA → back */
    private enum class SortMode { MANUAL, SCORE_DESC, SCORE_ASC, ALPHA }
    private var sortMode = SortMode.MANUAL
    private var rawList: List<AnimeItem> = emptyList()

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentWatchlistBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val watchlistAdapter = WatchlistAdapter(
            onOrderChanged = { vm.reorderList(ListType.WATCHLIST, it) },
            onItemDeleted  = { item -> showDeleteConfirmation(item) },
            onSwipeDelete  = { item, _ -> showDeleteConfirmation(item) },
            onItemClick    = { item ->
                if (isAdded &&
                    !parentFragmentManager.isStateSaved &&
                    !childFragmentManager.isStateSaved &&
                    childFragmentManager.findFragmentByTag("detail") == null) {
                    val sheet = AnimeDetailBottomSheet.newInstance(item)
                    activeSheet = sheet
                    sheet.show(childFragmentManager, "detail")
                }
            }
        )
        adapter = watchlistAdapter

        binding.rvWatchlist.layoutManager = LinearLayoutManager(requireContext())
        binding.rvWatchlist.adapter = watchlistAdapter
        binding.rvWatchlist.setHasFixedSize(true)
        binding.rvWatchlist.itemAnimator = null

        val helper = ItemTouchHelper(DragDropCallback(enableSwipeDelete = true))
        helper.attachToRecyclerView(binding.rvWatchlist)
        watchlistAdapter.attachTouchHelper(helper)
        itemTouchHelper = helper

        vm.watchlist.observe(viewLifecycleOwner) { list ->
            rawList = list
            applySort()
            binding.tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            binding.tvWatchCount.text  = "${list.size} anime"
        }

        binding.btnAddWatch.setOnClickListener    { showSearchDialog() }
        binding.btnImportWatch.setOnClickListener { anchor ->
            val popup = android.widget.PopupMenu(requireContext(), anchor)
            popup.menuInflater.inflate(R.menu.menu_tier_options, popup.menu)
            popup.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.action_import -> { showImportDialog(); true }
                    R.id.action_copy   -> { copyToClipboard();  true }
                    else               -> false
                }
            }
            popup.show()
        }
        binding.btnSearchWatch.setOnClickListener  { showFindDialog() }
        binding.btnRefreshOngoing.setOnClickListener { startStatusRefresh() }
        binding.btnDeleteWatch.setOnClickListener { showDeleteAllConfirmation() }

        binding.btnAiRecommend.setOnClickListener {
            (activity as? MainActivity)?.showAiRecommend()
        }

        binding.btnSortWatch.setOnClickListener {            sortMode = when (sortMode) {
                SortMode.MANUAL     -> SortMode.SCORE_DESC
                SortMode.SCORE_DESC -> SortMode.SCORE_ASC
                SortMode.SCORE_ASC  -> SortMode.ALPHA
                SortMode.ALPHA      -> SortMode.MANUAL
            }
            applySort()
            updateSortUI()
        }
    }

    private fun applySort() {
        val sorted = when (sortMode) {
            SortMode.MANUAL     -> rawList
            SortMode.SCORE_DESC -> rawList.sortedByDescending { it.malScore ?: -1.0 }
            SortMode.SCORE_ASC  -> rawList.sortedBy { it.malScore ?: Double.MAX_VALUE }
            SortMode.ALPHA      -> rawList.sortedBy { it.title.lowercase() }
        }
        val inManual = sortMode == SortMode.MANUAL

        // Detach touch helper in non-manual modes so drag is truly disabled
        val rv = _binding?.rvWatchlist
        if (inManual) {
            itemTouchHelper?.attachToRecyclerView(rv)
        } else {
            itemTouchHelper?.attachToRecyclerView(null)
        }

        // Submit sorted list directly — bypass isDragging guard via submitList
        adapter?.submitListForced(sorted)
        adapter?.setDragEnabled(inManual)
    }

    private fun updateSortUI() {
        val b = _binding ?: return
        when (sortMode) {
            SortMode.MANUAL -> {
                b.btnSortWatch.text = "↕"
                b.tvSortLabel.visibility = View.GONE
            }
            SortMode.SCORE_DESC -> {
                b.btnSortWatch.text = "★↓"
                b.tvSortLabel.text = "Ocena MAL: malejąco"
                b.tvSortLabel.visibility = View.VISIBLE
            }
            SortMode.SCORE_ASC -> {
                b.btnSortWatch.text = "★↑"
                b.tvSortLabel.text = "Ocena MAL: rosnąco"
                b.tvSortLabel.visibility = View.VISIBLE
            }
            SortMode.ALPHA -> {
                b.btnSortWatch.text = "Az"
                b.tvSortLabel.text = "Alfabetycznie"
                b.tvSortLabel.visibility = View.VISIBLE
            }
        }
    }

    // ── Status refresh with progress bar ─────────────────────────────────────

    private fun startStatusRefresh() {
        val list = vm.watchlist.value
        if (list.isNullOrEmpty()) {
            Toast.makeText(requireContext(), "Watchlista jest pusta", Toast.LENGTH_SHORT).show()
            return
        }
        binding.btnRefreshOngoing.isEnabled = false
        binding.pbStatusy.visibility = View.VISIBLE
        binding.pbStatusy.max = list.size
        binding.pbStatusy.progress = 0
        binding.tvStatusyInfo.visibility = View.VISIBLE
        binding.tvStatusyInfo.text = "Skanowanie…"

        vm.refreshWatchlistOngoingStatus(
            onProgress = { current, total ->
                if (_binding == null) return@refreshWatchlistOngoingStatus
                binding.pbStatusy.max = total
                binding.pbStatusy.progress = current
                binding.tvStatusyInfo.text = "$current / $total"
            },
            onDone = {
                if (_binding == null) return@refreshWatchlistOngoingStatus
                binding.btnRefreshOngoing.isEnabled = true
                binding.pbStatusy.visibility = View.GONE
                binding.tvStatusyInfo.text = "✓ Statusy zaktualizowane"
                binding.root.postDelayed({
                    if (_binding != null) binding.tvStatusyInfo.visibility = View.GONE
                }, 3000)
            }
        )
    }

    // ── Search-to-add dialog ──────────────────────────────────────────────────

    private fun showSearchDialog() {
        if (!isAdded) return
        val ctx = requireContext()
        val dialogView = LayoutInflater.from(ctx).inflate(R.layout.dialog_search_anime, null)

        val etSearch   = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etSearch)
        val btnSearch  = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSearch)
        val tvStatus   = dialogView.findViewById<android.widget.TextView>(R.id.tvSearchStatus)
        val rvResults  = dialogView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvResults)

        val searchAdapter = AnimeSearchAdapter { result ->
            vm.addToWatchlistFromSearch(result)
            if (isAdded) Toast.makeText(ctx,
                "Dodano: ${result.titleEn.ifBlank { result.titleJp }}", Toast.LENGTH_SHORT).show()
            activeDialog?.dismiss()
        }

        rvResults.layoutManager = LinearLayoutManager(ctx)
        rvResults.adapter = searchAdapter
        rvResults.itemAnimator = null

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle("Szukaj anime")
            .setView(dialogView)
            .setNegativeButton("Anuluj", null)
            .create()
        activeDialog = dialog
        dialog.show()

        fun doSearch() {
            val query = etSearch.text?.toString()?.trim() ?: return
            if (query.isEmpty()) return
            tvStatus.text = "Szukanie…"
            tvStatus.visibility = View.VISIBLE
            btnSearch.isEnabled = false
            vm.searchAnime(query) { results ->
                btnSearch.isEnabled = true
                when {
                    results == null   -> {
                        tvStatus.text = "❌ Błąd połączenia — sprawdź internet"
                        searchAdapter.submitList(emptyList())
                    }
                    results.isEmpty() -> tvStatus.text = "Brak wyników dla \"$query\""
                    else -> {
                        tvStatus.text = "${results.size} wyników"
                        searchAdapter.submitList(results)
                    }
                }
            }
        }

        btnSearch.setOnClickListener { doSearch() }
        etSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { doSearch(); true } else false
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun showDeleteConfirmation(item: AnimeItem) {
        if (!isAdded) return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Potwierdzenie")
            .setMessage("Na pewno usunąć ${item.title}?")
            .setPositiveButton("Usuń") { _, _ ->
                vm.removeFromWatchlist(item.id)
                if (isAdded) Toast.makeText(requireContext(), "Usunięto: ${item.title}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun showDeleteAllConfirmation() {
        if (!isAdded) return
        val count = rawList.size
        if (count == 0) return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Usuń całą watchlistę")
            .setMessage("Na pewno usunąć wszystkie $count anime?")
            .setPositiveButton("Usuń wszystko") { _, _ ->
                vm.clearList(ListType.WATCHLIST)
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun showImportDialog() {
        if (!isAdded) return
        val ctx = requireContext()
        val dialogView = LayoutInflater.from(ctx).inflate(R.layout.dialog_import, null)
        val etText = dialogView.findViewById<EditText>(R.id.etImportText)
        dialogView.findViewById<View>(R.id.rgImportListType).visibility = View.GONE

        MaterialAlertDialogBuilder(ctx)
            .setTitle("Importuj z tekstu")
            .setMessage("Jedno anime na linię:")
            .setView(dialogView)
            .setPositiveButton("Importuj") { _, _ ->
                val text = etText.text.toString()
                if (text.isBlank()) return@setPositiveButton
                vm.importFromText(ListType.WATCHLIST, text)
                val count = text.lines().filter { it.isNotBlank() }.size
                if (isAdded) Toast.makeText(ctx, "Zaimportowano $count anime!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    // ── Find within list ──────────────────────────────────────────────────────

    private fun showFindDialog() {
        if (!isAdded) return
        val et = EditText(requireContext()).apply {
            hint = "Tytu\u0142 anime..."
            setPadding(48, 32, 48, 32)
            setTextColor(resources.getColor(R.color.text_primary, null))
            setHintTextColor(resources.getColor(R.color.text_hint, null))
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Szukaj na li\u015bcie")
            .setView(et)
            .setPositiveButton("Szukaj") { _, _ ->
                val query = et.text.toString().trim()
                if (query.isEmpty()) return@setPositiveButton
                val list = adapter?.currentList ?: return@setPositiveButton
                val index = list.indexOfFirst { it.title.contains(query, ignoreCase = true) }
                if (index != -1) {
                    val lm = binding.rvWatchlist.layoutManager as? LinearLayoutManager
                    lm?.scrollToPositionWithOffset(index, 0)
                } else {
                    Toast.makeText(requireContext(), "Nie znaleziono: $query", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Anuluj", null)
            .show()
        et.postDelayed({
            val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE)
                    as android.view.inputmethod.InputMethodManager
            imm.showSoftInput(et, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }, 100)
    }

    // ── Copy to clipboard ─────────────────────────────────────────────────────

    private fun copyToClipboard() {
        val list = rawList
        if (list.isEmpty()) {
            Toast.makeText(requireContext(), "Watchlista jest pusta!", Toast.LENGTH_SHORT).show()
            return
        }
        val sb = StringBuilder("=== Watchlist ===\n")
        list.forEachIndexed { i, item ->
            val score = if (item.malScore != null) "  [MAL: ${"%.2f".format(item.malScore)}]" else ""
            val status = if (item.isOngoing == true) " \uD83D\uDD04" else ""
            sb.append("${i + 1}. ${item.title}$score$status\n")
        }
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Watchlist", sb.toString()))
        Toast.makeText(requireContext(), "Skopiowano ${list.size} anime do schowka!", Toast.LENGTH_SHORT).show()
    }

    override fun onDestroyView() {
        activeDialog?.dismiss()
        activeDialog = null
        activeSheet?.dismiss()
        activeSheet = null
        binding.rvWatchlist.adapter = null
        itemTouchHelper?.attachToRecyclerView(null)
        itemTouchHelper = null
        adapter = null
        super.onDestroyView()
        _binding = null
    }
}
