package com.example.animelist
import dagger.hilt.android.AndroidEntryPoint

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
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
import androidx.lifecycle.LiveData
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.animelist.databinding.FragmentWatchlistBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * The flat, un-tiered "to consume" list. Everything list-specific is an overridable property so
 * [ReadlistFragment] can be the same screen pointed at manga — the two sides of the watchlist tab's
 * flip behave identically apart from the medium they hold.
 */
@AndroidEntryPoint
open class WatchlistFragment : Fragment() {

    companion object {
        private const val KEY_SORT_MODE = "sort_mode"
    }

    // ── Per-list configuration ────────────────────────────────────────────────

    protected open val listType: ListType get() = ListType.WATCHLIST
    protected open val items: LiveData<List<AnimeItem>> get() = vm.watchlist
    /**
     * Noun used in the count pill and in toasts. Takes the count because Polish inflects it —
     * "anime" happens to be invariant, but "manga / mangi / mang" is not.
     */
    protected open fun unitLabel(count: Int): String = "anime"
    protected open val headerStableId: Long get() = 9000L
    protected open val titleRes: Int get() = R.string.watchlist_title
    protected open val eyebrowRes: Int get() = R.string.label_do_obejrzenia
    protected open val emptyMessageRes: Int get() = R.string.msg_watchlist_empty
    /** Only anime have an airing status worth polling, so the readlist hides that button. */
    protected open val supportsStatusRefresh: Boolean get() = true
    protected open val clipboardLabel: String get() = "Watchlist"
    protected open val emptyListMessage: String get() = "Watchlista jest pusta"
    /** One line per entry in the paste-import dialog — inflected, hence a string not a res id. */
    protected open val importHint: String get() = "Jedno anime na linię:"
    protected open val addContentDescRes: Int get() = R.string.cd_dodaj_anime
    protected open val searchEyebrowRes: Int get() = R.string.label_dodaj_anime
    protected open val searchTitleRes: Int get() = R.string.title_szukaj_anime
    protected open val searchHintRes: Int get() = R.string.hint_tytul_anime_search

    private var _binding: FragmentWatchlistBinding? = null
    private val binding get() = _binding!!
    protected val vm: AnimeViewModel by activityViewModels()
    private var adapter: WatchlistAdapter? = null
    private var itemTouchHelper: ItemTouchHelper? = null
    private var activeDialog: androidx.appcompat.app.AlertDialog? = null
    private var activeSheet: AnimeDetailBottomSheet? = null

    // Header views (accessed via HeaderAdapter callback)
    private var headerCountText: TextView? = null
    private var headerSortBtn: MaterialButton? = null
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
        val tabTheme = ThemeManager.getTabTheme(requireContext(), listType)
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

        binding.tvEmptyMessage.setText(emptyMessageRes)

        val watchlistAdapter = WatchlistAdapter(
            onOrderChanged = { vm.reorderList(listType, it) },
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
        val headerAdapter = HeaderAdapter(R.layout.item_watchlist_header, headerStableId) { v ->
            headerCountText  = v.findViewById(R.id.tvCount)
            headerSortBtn    = v.findViewById(R.id.btnSort)
            headerProgressBar = v.findViewById(R.id.pbStatusy)
            headerStatusInfo = v.findViewById(R.id.tvStatusyInfo)
            headerStatusyBtn = v.findViewById(R.id.btnStatusy)

            v.findViewById<TextView>(R.id.tvTitle).setText(titleRes)
            v.findViewById<TextView>(R.id.tvEyebrow).setText(eyebrowRes)
            v.findViewById<MaterialButton>(R.id.btnAdd).contentDescription = getString(addContentDescRes)
            headerStatusyBtn?.visibility = if (supportsStatusRefresh) View.VISIBLE else View.GONE

            updateCountText()

            // Apply this list's theme colors
            val wColor = ThemeManager.primaryColorForTab(requireContext(), listType)
            val wColorList = ColorStateList.valueOf(wColor)
            v.findViewById<View>(R.id.viewAccentBar).setBackgroundColor(wColor)
            v.findViewById<TextView>(R.id.tvEyebrow).setTextColor(wColor)
            headerCountText?.setTextColor(wColor)
            v.findViewById<MaterialButton>(R.id.btnAdd).backgroundTintList = wColorList
            v.findViewById<MaterialButton>(R.id.btnSort).iconTint = wColorList
            v.findViewById<MaterialButton>(R.id.btnSearch).iconTint = wColorList
            v.findViewById<MaterialButton>(R.id.btnMenu).iconTint = wColorList
            v.findViewById<MaterialButton>(R.id.btnAi).iconTint = wColorList
            v.findViewById<MaterialButton>(R.id.btnStatusy).iconTint = wColorList
            v.findViewById<MaterialButton>(R.id.btnFlip).iconTint = wColorList
            headerProgressBar?.progressTintList = wColorList

            // Only shown when this fragment is a side of the watchlist flip.
            val flipHost = parentFragment as? WatchFlipFragment
            v.findViewById<MaterialButton>(R.id.btnFlip).apply {
                visibility = if (flipHost != null) View.VISIBLE else View.GONE
                setOnClickListener { flipHost?.flip() }
            }

            v.findViewById<View>(R.id.btnAdd).setOnClickListener { showSearchDialog() }
            v.findViewById<View>(R.id.btnSearch).setOnClickListener { showFindDialog() }
            v.findViewById<View>(R.id.btnStatusy).setOnClickListener { startStatusRefresh() }
            v.findViewById<View>(R.id.btnAi).setOnClickListener {
                (activity as? MainActivity)?.showAiRecommend()
            }
            v.findViewById<View>(R.id.btnMenu).setOnClickListener { anchor ->
                ListOptionsPopup.show(
                    anchor = anchor,
                    accent = ThemeManager.primaryColorForTab(requireContext(), listType),
                    showSeparator = false,
                    onAddSeparator = {},
                    onImport = { showImportDialog() },
                    onCopy = { copyToClipboard() },
                    onCopyAll = { ListOptionsPopup.copyAllLists(requireContext(), vm) },
                    onCopySelected = {
                        ListOptionsPopup.showCopyListsPicker(
                            ThemeManager.themedContextForTab(requireContext(), listType), vm
                        )
                    },
                    showAiVisibility = listType == ListType.WATCHLIST,
                    onAiVisibility = { showAiVisibilityDialog() },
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
        // Rows are focusable (they ripple and open the detail sheet), and a RecyclerView that hands
        // initial focus to a row scrolls that row fully into view. Parity with BaseListFragment,
        // which blocks it for the same reason on the tier lists.
        binding.rvWatchlist.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        // Same reason as BaseListFragment: no full-list focus veil after a Back gesture / key.
        binding.rvWatchlist.defaultFocusHighlightEnabled = false
        binding.rvWatchlist.adapter = concatAdapter
        binding.rvWatchlist.setHasFixedSize(false)
        binding.rvWatchlist.itemAnimator = null

        // Rows open the detail sheet on tap, so a long press must not also arm a drag —
        // the drag runs and the click still fires on release. The handle is the only way in.
        val helper = ItemTouchHelper(DragDropCallback(enableSwipeDelete = true, longPressDrag = false))
        helper.attachToRecyclerView(binding.rvWatchlist)
        watchlistAdapter.attachTouchHelper(helper)
        itemTouchHelper = helper

        AmbientBackdrop.install(binding.ivAmbient)
        // The window is edge-to-edge, so the list has to make its own room for the status bar.
        SystemBars.padTop(binding.rvWatchlist)
        binding.rvWatchlist.addOnScrollListener(object : androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: androidx.recyclerview.widget.RecyclerView, newState: Int) {
                // Swapping the ambient image mid-fling reads as flicker, so wait for the list to settle.
                if (newState == androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_IDLE) syncAmbient()
            }
        })

        items.observe(viewLifecycleOwner) { list ->
            rawList = list
            // Data-driven refresh must not cancel a drag in progress: the status refresh writes a
            // row every few hundred ms, and a forced submit mid-drag reset the drag state so the
            // drop committed an order built from a stale snapshot.
            applySort(force = false)
            binding.tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            updateCountText()
            binding.rvWatchlist.post { syncAmbient() }
        }
    }

    /** Feeds the ambient backdrop the topmost row currently on screen. */
    private fun syncAmbient() {
        val b = _binding ?: return
        val list = adapter?.currentList ?: return
        val lm = b.rvWatchlist.layoutManager as? LinearLayoutManager ?: return
        val first = lm.findFirstVisibleItemPosition().coerceAtLeast(0)
        // The header adapter occupies the first slot of the ConcatAdapter.
        val item = list.getOrNull(first - 1)
            ?: list.firstOrNull { it.backdropUrl != null || it.localImagePath != null }
        AmbientBackdrop.show(b.ivAmbient, item)
    }

    /** [force] = the user changed the sort mode; data emissions pass false and respect a drag. */
    private fun applySort(force: Boolean = true) {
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

        if (force) adapter?.submitListForced(sorted) else adapter?.updateItems(sorted)
        adapter?.setDragEnabled(inManual)
    }

    /**
     * The active sort rides inside the count pill instead of a standalone chip. Manual order is the
     * default, so it says nothing — a pill reading "RĘCZNIE" was noise on every normal visit.
     */
    private fun updateCountText() {
        val n = items.value?.size ?: 0
        val suffix = when (sortMode) {
            SortMode.MANUAL     -> ""
            SortMode.SCORE_DESC -> " · Ocena ↓"
            SortMode.SCORE_ASC  -> " · Ocena ↑"
            SortMode.ALPHA      -> " · A–Z"
        }
        headerCountText?.text = "$n ${unitLabel(n)}$suffix"
    }

    private fun updateSortUI() {
        updateCountText()
        headerSortBtn?.isSelected = sortMode != SortMode.MANUAL
        headerSortBtn?.contentDescription = when (sortMode) {
            SortMode.MANUAL     -> "Sortowanie: ręczne"
            SortMode.SCORE_DESC -> "Sortowanie: ocena malejąco"
            SortMode.SCORE_ASC  -> "Sortowanie: ocena rosnąco"
            SortMode.ALPHA      -> "Sortowanie: alfabetycznie"
        }
    }

    // ── Status refresh with progress bar ─────────────────────────────────────

    private fun startStatusRefresh() {
        val list = items.value
        if (list.isNullOrEmpty()) {
            Toast.makeText(requireContext(), emptyListMessage, Toast.LENGTH_SHORT).show()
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
        val ctx = ThemeManager.themedContextForTab(requireContext(), listType)
        val dialogView = LayoutInflater.from(ctx).inflate(R.layout.dialog_search_anime, null)

        val etSearch   = dialogView.findViewById<EditText>(R.id.etSearch)
        val btnSearch  = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSearch)
        val tvStatus   = dialogView.findViewById<android.widget.TextView>(R.id.tvSearchStatus)
        val rvResults  = dialogView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvResults)

        // Flat lists have no manual position — hide that field.
        dialogView.findViewById<View>(R.id.cardPosition).visibility = View.GONE
        // Watchlist/readlist contain titles not consumed yet, so a personal enjoyment rating
        // is intentionally unavailable here.
        dialogView.findViewById<View>(R.id.tilEnjoymentRating).visibility = View.GONE

        dialogView.findViewById<TextView>(R.id.tvSearchEyebrow).setText(searchEyebrowRes)
        dialogView.findViewById<TextView>(R.id.tvSearchTitle).setText(searchTitleRes)
        etSearch.setHint(searchHintRes)

        var selected: AnimeSearchResult? = null
        var addButton: android.widget.Button? = null
        val accent = ThemeManager.primaryColorForTab(requireContext(), listType)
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
            vm.addToFlatListFromSearch(listType, sel)
            if (isAdded) Toast.makeText(ctx,
                "Dodano: ${sel.titleEn.ifBlank { sel.titleJp }}", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        var searchToken = 0
        fun doSearch() {
            val query = etSearch.text?.toString()?.trim() ?: return
            if (query.isEmpty()) return
            // A new query invalidates the previous pick. "Dodaj" used to stay armed with a title
            // from the earlier result list — no longer on screen — and added that instead; an
            // empty result also left the old list showing under "Brak wyników".
            selected = null
            addButton?.isEnabled = false
            searchAdapter.submitList(emptyList())
            (etSearch.context.getSystemService(Context.INPUT_METHOD_SERVICE)
                as android.view.inputmethod.InputMethodManager)
                .hideSoftInputFromWindow(etSearch.windowToken, 0)
            etSearch.clearFocus()
            tvStatus.text = "Szukanie…"
            tvStatus.visibility = View.VISIBLE
            btnSearch.isEnabled = false
            val token = ++searchToken
            vm.searchForList(listType, query) { results ->
                if (token != searchToken) return@searchForList   // a newer query is in flight
                btnSearch.isEnabled = true
                when {
                    results == null   -> tvStatus.text = "Błąd połączenia — sprawdź internet"
                    results.isEmpty() -> tvStatus.text = "Brak wyników dla „$query”"
                    else -> {
                        tvStatus.text = PolishPlural.format(results.size, "wynik", "wyniki", "wyników")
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

    /**
     * Immediate delete + "Cofnij", as before the redesign. The confirmation dialog the redesign
     * put in front of swipe/delete was rejected by the user ("ochydne"); undo already re-inserts
     * the row at its old position.
     */
    private fun showDeleteConfirmation(item: AnimeItem) {
        if (!isAdded) return
        vm.removeFromFlatList(listType, item.id)
        UndoSnackbar.show(binding.root, "Usunięto: ${item.title}") { vm.undoLastDelete() }
    }

    /** Checked rows are excluded from every recommendation and AI-chat prompt. */
    private fun showAiVisibilityDialog() {
        if (!isAdded || listType != ListType.WATCHLIST) return
        val list = rawList.sortedBy { it.position }
        if (list.isEmpty()) {
            Toast.makeText(requireContext(), emptyListMessage, Toast.LENGTH_SHORT).show()
            return
        }
        val hidden = BooleanArray(list.size) { index -> !list[index].isVisibleToAi }
        val themed = ThemeManager.themedContextForTab(requireContext(), listType)
        activeDialog?.dismiss()
        val dialog = MaterialAlertDialogBuilder(themed)
            .setTitle(R.string.title_ukryj_przed_ai)
            .setMultiChoiceItems(list.map { it.title }.toTypedArray(), hidden) { _, which, checked ->
                hidden[which] = checked
            }
            .setPositiveButton(R.string.action_zapisz) { _, _ ->
                val updates = list.mapIndexedNotNull { index, item ->
                    val visible = !hidden[index]
                    (item.id to visible).takeIf { visible != item.isVisibleToAi }
                }
                vm.updateAiVisibility(updates)
                if (updates.isNotEmpty() && isAdded) {
                    Toast.makeText(
                        requireContext(),
                        R.string.msg_widocznosc_ai_zapisana,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setNegativeButton(R.string.action_anuluj, null)
            .create()
        ListOptionsPopup.applyBorderedBackground(dialog, themed)
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        activeDialog = dialog
        dialog.show()
    }

    private fun showImportDialog() {
        if (!isAdded) return
        val ctx = ThemeManager.themedContextForTab(requireContext(), listType)
        val dialogView = LayoutInflater.from(ctx).inflate(R.layout.dialog_import, null)
        val etText = dialogView.findViewById<EditText>(R.id.etImportText)
        dialogView.findViewById<View>(R.id.rgImportListType).visibility = View.GONE

        MaterialAlertDialogBuilder(ctx)
            .setTitle("Importuj z tekstu")
            .setMessage(importHint)
            .setView(dialogView)
            .setPositiveButton("Importuj") { _, _ ->
                val text = etText.text.toString()
                if (text.isBlank()) return@setPositiveButton
                val appCtx = requireContext().applicationContext
                vm.importFromText(listType, text) { added ->
                    val msg = if (added == 0) "Nic nie dodano — te tytuły są już na liście"
                              else "Zaimportowano $added ${unitLabel(added)}"
                    Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    // ── Find within list ──────────────────────────────────────────────────────

    private fun showFindDialog() {
        if (!isAdded) return
        val themed = ThemeManager.themedContextForTab(requireContext(), listType)
        activeDialog?.dismiss()
        activeDialog = FindInListDialog.show(themed) { query ->
            // currentList is the order on screen, so this also works in the sorted modes.
            val index = adapter?.currentList?.indexOfFirst { it.matchesQuery(query) } ?: -1
            val lm = _binding?.rvWatchlist?.layoutManager as? LinearLayoutManager
            if (index < 0 || lm == null) return@show false
            // +1: the header adapter occupies the first slot of the ConcatAdapter.
            lm.scrollToPositionWithOffset(index + 1, 0)
            _binding?.rvWatchlist?.post { syncAmbient() }
            true
        }.also { dialog ->
            dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        }
    }

    // ── Copy to clipboard ─────────────────────────────────────────────────────

    private fun copyToClipboard() {
        val list = rawList
        if (list.isEmpty()) {
            Toast.makeText(requireContext(), "$emptyListMessage!", Toast.LENGTH_SHORT).show()
            return
        }
        val sb = StringBuilder("=== $clipboardLabel ===\n")
        list.forEachIndexed { i, item ->
            val score = if (item.malScore != null) "  [MAL: ${"%.2f".format(item.malScore)}]" else ""
            val status = if (item.isOngoing == true) " 🔄" else ""
            sb.append("${i + 1}. ${item.title}$score$status\n")
        }
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(clipboardLabel, sb.toString()))
        Toast.makeText(
            requireContext(),
            "Skopiowano ${list.size} ${unitLabel(list.size)} do schowka!",
            Toast.LENGTH_SHORT
        ).show()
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
        headerProgressBar = null
        headerStatusInfo = null
        headerStatusyBtn = null
        super.onDestroyView()
        _binding = null
    }
}
