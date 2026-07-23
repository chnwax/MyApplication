package com.example.animelist
import dagger.hilt.android.AndroidEntryPoint

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.animelist.databinding.FragmentWatchlistBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

@AndroidEntryPoint
class WatchlistFragment : Fragment() {

    companion object {
        private const val KEY_SORT_MODE = "sort_mode"
    }

    private var _binding: FragmentWatchlistBinding? = null
    private val binding get() = _binding!!
    private val vm: AnimeViewModel by activityViewModels()
    private var adapter: WatchlistAdapter? = null
    private var itemTouchHelper: ItemTouchHelper? = null
    private var activeDialog: androidx.appcompat.app.AlertDialog? = null
    private var activeSheet: AnimeDetailBottomSheet? = null

    // Header views (accessed via HeaderAdapter callback)
    private var headerCountText: TextView? = null
    private var headerSortBtn: MaterialButton? = null
    private var headerSortLabel: TextView? = null
    private var headerProgressBar: ProgressBar? = null
    private var headerStatusInfo: TextView? = null
    private var headerStatusyBtn: MaterialButton? = null

    /** Cycling sort modes: MANUAL → SCORE_DESC → SCORE_ASC → ALPHA → back */
    private enum class SortMode { MANUAL, SCORE_DESC, SCORE_ASC, ALPHA }
    private var sortMode = SortMode.MANUAL
    private var rawList: List<AnimeItem> = emptyList()

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        val tabTheme = ThemeManager.getTabTheme(requireContext(), ListType.WATCHLIST)
        val themed = if (tabTheme.styleRes != 0)
            inflater.cloneInContext(android.view.ContextThemeWrapper(requireContext(), tabTheme.styleRes))
        else inflater
        _binding = FragmentWatchlistBinding.inflate(themed, container, false)
        return binding.root
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_SORT_MODE, sortMode.ordinal)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        savedInstanceState?.getInt(KEY_SORT_MODE, SortMode.MANUAL.ordinal)?.let { ordinal ->
            sortMode = SortMode.entries.getOrElse(ordinal) { SortMode.MANUAL }
        }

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

        // Header jako pierwszy element listy – identycznie jak w TierListFragment
        val headerAdapter = HeaderAdapter(R.layout.item_watchlist_header, 9000L) { v ->
            headerCountText  = v.findViewById(R.id.tvCount)
            headerSortBtn    = v.findViewById(R.id.btnSort)
            headerSortLabel  = v.findViewById(R.id.tvSortLabel)
            headerProgressBar = v.findViewById(R.id.pbStatusy)
            headerStatusInfo = v.findViewById(R.id.tvStatusyInfo)
            headerStatusyBtn = v.findViewById(R.id.btnStatusy)

            val n = vm.watchlist.value?.size ?: 0
            headerCountText?.text = "$n anime"

            // Apply watchlist theme colors
            val wColor = ThemeManager.primaryColorForTab(requireContext(), ListType.WATCHLIST)
            val wColorList = ColorStateList.valueOf(wColor)
            val wStroke = ColorStateList.valueOf(
                Color.argb(60, Color.red(wColor), Color.green(wColor), Color.blue(wColor)))
            val wBgAlpha = Color.argb(26, Color.red(wColor), Color.green(wColor), Color.blue(wColor))
            v.findViewById<View>(R.id.viewAccentBar).setBackgroundColor(wColor)
            headerCountText?.setTextColor(wColor)
            headerSortLabel?.setTextColor(wColor)
            v.findViewById<MaterialButton>(R.id.btnAdd).backgroundTintList = wColorList
            v.findViewById<MaterialButton>(R.id.btnSort).apply { setTextColor(wColor); strokeColor = wStroke }
            v.findViewById<MaterialButton>(R.id.btnSearch).apply { iconTint = wColorList; strokeColor = wStroke }
            v.findViewById<MaterialButton>(R.id.btnMenu).apply { iconTint = wColorList; strokeColor = wStroke }
            v.findViewById<MaterialButton>(R.id.btnAi).apply {
                backgroundTintList = ColorStateList.valueOf(wBgAlpha)
                setTextColor(wColor)
                strokeColor = wStroke
            }
            v.findViewById<MaterialButton>(R.id.btnStatusy).apply {
                backgroundTintList = ColorStateList.valueOf(wBgAlpha)
                strokeColor = wStroke
                setTextColor(wColor)
            }
            headerProgressBar?.progressTintList = wColorList

            v.findViewById<View>(R.id.btnAdd).setOnClickListener { showSearchDialog() }
            v.findViewById<View>(R.id.btnSearch).setOnClickListener { showFindDialog() }
            v.findViewById<View>(R.id.btnStatusy).setOnClickListener { startStatusRefresh() }
            v.findViewById<View>(R.id.btnAi).setOnClickListener {
                (activity as? MainActivity)?.showAiRecommend()
            }
            v.findViewById<View>(R.id.btnMenu).setOnClickListener { anchor ->
                ListOptionsPopup.show(
                    anchor = anchor,
                    accent = ThemeManager.primaryColorForTab(requireContext(), ListType.WATCHLIST),
                    showSeparator = false,
                    onAddSeparator = {},
                    onImport = { showImportDialog() },
                    onCopy = { copyToClipboard() },
                    onCopyAll = { ListOptionsPopup.copyAllLists(requireContext(), vm) },
                )
            }
            v.findViewById<View>(R.id.btnSort).setOnClickListener {
                sortMode = when (sortMode) {
                    SortMode.MANUAL     -> SortMode.SCORE_DESC
                    SortMode.SCORE_DESC -> SortMode.SCORE_ASC
                    SortMode.SCORE_ASC  -> SortMode.ALPHA
                    SortMode.ALPHA      -> SortMode.MANUAL
                }
                applySort()
                updateSortUI()
            }
            updateSortUI()
        }

        val concatAdapter = ConcatAdapter(
            ConcatAdapter.Config.Builder()
                .setIsolateViewTypes(true)
                .setStableIdMode(ConcatAdapter.Config.StableIdMode.NO_STABLE_IDS)
                .build(),
            headerAdapter,
            watchlistAdapter
        )

        binding.rvWatchlist.layoutManager = LinearLayoutManager(requireContext())
        binding.rvWatchlist.adapter = concatAdapter
        binding.rvWatchlist.setHasFixedSize(false)
        binding.rvWatchlist.itemAnimator = null

        val helper = ItemTouchHelper(DragDropCallback(enableSwipeDelete = true))
        helper.attachToRecyclerView(binding.rvWatchlist)
        watchlistAdapter.attachTouchHelper(helper)
        itemTouchHelper = helper

        vm.watchlist.observe(viewLifecycleOwner) { list ->
            rawList = list
            applySort()
            binding.tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            headerCountText?.text = "${list.size} anime"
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
        when (sortMode) {
            SortMode.MANUAL -> {
                headerSortBtn?.text = "↕"
                headerSortLabel?.visibility = View.GONE
            }
            SortMode.SCORE_DESC -> {
                headerSortBtn?.text = "★↓"
                headerSortLabel?.text = "Ocena MAL: malejąco"
                headerSortLabel?.visibility = View.VISIBLE
            }
            SortMode.SCORE_ASC -> {
                headerSortBtn?.text = "★↑"
                headerSortLabel?.text = "Ocena MAL: rosnąco"
                headerSortLabel?.visibility = View.VISIBLE
            }
            SortMode.ALPHA -> {
                headerSortBtn?.text = "Az"
                headerSortLabel?.text = "Alfabetycznie"
                headerSortLabel?.visibility = View.VISIBLE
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
        headerStatusyBtn?.isEnabled = false
        headerProgressBar?.visibility = View.VISIBLE
        headerProgressBar?.max = list.size
        headerProgressBar?.progress = 0
        headerStatusInfo?.visibility = View.VISIBLE
        headerStatusInfo?.text = "Skanowanie…"

        vm.refreshWatchlistOngoingStatus(
            onProgress = { current, total ->
                if (_binding == null) return@refreshWatchlistOngoingStatus
                headerProgressBar?.max = total
                headerProgressBar?.progress = current
                headerStatusInfo?.text = "$current / $total"
            },
            onDone = {
                if (_binding == null) return@refreshWatchlistOngoingStatus
                headerStatusyBtn?.isEnabled = true
                headerProgressBar?.visibility = View.GONE
                headerStatusInfo?.text = "✓ Statusy zaktualizowane"
                binding.root.postDelayed({
                    if (_binding != null) headerStatusInfo?.visibility = View.GONE
                }, 3000)
            }
        )
    }

    // ── Search-to-add dialog ──────────────────────────────────────────────────

    private fun showSearchDialog() {
        if (!isAdded) return
        val ctx = ThemeManager.themedContextForTab(requireContext(), ListType.WATCHLIST)
        val dialogView = LayoutInflater.from(ctx).inflate(R.layout.dialog_search_anime, null)

        val etSearch   = dialogView.findViewById<EditText>(R.id.etSearch)
        val btnSearch  = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSearch)
        val tvStatus   = dialogView.findViewById<android.widget.TextView>(R.id.tvSearchStatus)
        val rvResults  = dialogView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvResults)

        // Watchlist has no manual position — hide that field.
        dialogView.findViewById<View>(R.id.cardPosition).visibility = View.GONE

        var selected: AnimeSearchResult? = null
        var addButton: android.widget.Button? = null
        val accent = ThemeManager.primaryColorForTab(requireContext(), ListType.WATCHLIST)
        val searchAdapter = AnimeSearchAdapter(accent) { result ->
            selected = result
            addButton?.isEnabled = true
        }

        rvResults.layoutManager = LinearLayoutManager(ctx)
        rvResults.adapter = searchAdapter
        rvResults.itemAnimator = null

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setView(dialogView)
            .setPositiveButton("Dodaj", null)
            .setNegativeButton("Anuluj", null)
            .create()
        activeDialog = dialog
        ListOptionsPopup.applyBorderedBackground(dialog, ctx)
        dialog.show()

        addButton = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
        addButton?.isEnabled = false
        addButton?.setOnClickListener {
            val sel = selected ?: return@setOnClickListener
            vm.addToWatchlistFromSearch(sel)
            if (isAdded) Toast.makeText(ctx,
                "Dodano: ${sel.titleEn.ifBlank { sel.titleJp }}", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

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
        vm.removeFromWatchlist(item.id)
        com.google.android.material.snackbar.Snackbar
            .make(binding.root, "Usunięto: ${item.title}", com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
            .setDuration(5000)
            .setAction("Cofnij") { vm.undoLastDelete() }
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
        val ctx = ThemeManager.themedContextForTab(requireContext(), ListType.WATCHLIST)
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
        val themed = ThemeManager.themedContextForTab(requireContext(), ListType.WATCHLIST)
        val dialogView = LayoutInflater.from(themed)
            .inflate(R.layout.dialog_find_anime, null)
        val et = dialogView.findViewById<EditText>(R.id.etFind)
        MaterialAlertDialogBuilder(themed)
            .setView(dialogView)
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
            .create()
            .also { ListOptionsPopup.applyBorderedBackground(it, themed); it.show() }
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
            val status = if (item.isOngoing == true) " 🔄" else ""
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
        headerCountText = null
        headerSortBtn = null
        headerSortLabel = null
        headerProgressBar = null
        headerStatusInfo = null
        headerStatusyBtn = null
        super.onDestroyView()
        _binding = null
    }
}
