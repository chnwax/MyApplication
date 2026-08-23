package com.example.animelist

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.LiveData
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText

/**
 * Shared base for TierListFragment and RomanceListFragment.
 * Both subclasses are structurally identical — this class holds ~90% of the logic.
 * Subclasses provide: binding accessors, list config, header bindings, separator dialog.
 */
abstract class BaseListFragment : Fragment() {

    protected val vm: AnimeViewModel by activityViewModels()

    // === List configuration — override in subclass ===
    protected abstract val listType: ListType
    protected abstract val isRomance: Boolean
    protected abstract val mainHeaderId: Long
    protected abstract val scrollColor: Int   // @ColorInt

    // === View accessors — backed by subclass binding ===
    protected abstract fun rv(): RecyclerView
    protected abstract fun emptyView(): View
    protected abstract fun rootView(): View
    protected abstract fun ambientView(): ImageView

    // === State ===
    protected lateinit var animeAdapter: AnimeAdapter
    private lateinit var concatAdapter: ConcatAdapter
    protected var countText: TextView? = null
    private var dragHelper: ItemTouchHelper? = null
    protected var activeDialog: androidx.appcompat.app.AlertDialog? = null

    private val listLiveData: LiveData<List<AnimeItem>>
        get() = when (listType) {
            ListType.ROMANCE -> vm.romanceList
            ListType.MANGA   -> vm.mangaList
            else             -> vm.generalList
        }

    private val separatorsLiveData: LiveData<List<TierSeparator>>
        get() = when (listType) {
            ListType.ROMANCE -> vm.romanceSeparators
            ListType.MANGA   -> vm.mangaSeparators
            else             -> vm.generalSeparators
        }

    // === Lifecycle ===

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupAdapter()
        setupConcatAdapter()
        setupRecyclerView()
        setupScrollListener()
        AmbientBackdrop.install(ambientView())
        // The window is edge-to-edge, so the list has to make its own room for the status bar.
        // clipToPadding is false in the layouts, which is what lets rows scroll up behind it.
        SystemBars.padTop(rv())
        observeList()
        rv().post {
            animeAdapter.notifyItemRangeChanged(0, animeAdapter.itemCount, AnimeAdapter.PAYLOAD_OFFSET)
        }
    }

    override fun onResume() {
        super.onResume()
        val newLimit = readBackdropLimit()
        if (animeAdapter.topLimit != newLimit) {
            animeAdapter.topLimit = newLimit
            listLiveData.value?.let { anime ->
                animeAdapter.updateItems(anime, separatorsLiveData.value ?: emptyList())
            }
        } else {
            animeAdapter.notifyItemRangeChanged(0, animeAdapter.itemCount, AnimeAdapter.PAYLOAD_OFFSET)
        }
        // Re-evaluate scroll-top button — fragment may have been scrolled away from top
        // before tab switch / settings overlay; MainActivity hides the btn on those events.
        rv().post { syncScrollTopBtn() }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden) onResume()
    }

    override fun onDestroyView() {
        activeDialog?.dismiss()
        activeDialog = null
        rv().clearOnScrollListeners()
        rv().adapter = null
        dragHelper?.attachToRecyclerView(null)
        dragHelper = null
        countText = null
        (activity as? MainActivity)?.let {
            it.onScrollTopRequested = null
            it.onScrollResetRequested = null
        }
        super.onDestroyView()
    }

    // === Setup ===

    private fun setupAdapter() {
        animeAdapter = AnimeAdapter(
            isRomance              = isRomance,
            onOrderChanged         = { anime, seps -> vm.reorderList(listType, anime, seps) },
            onItemDeleted          = { item -> vm.removeAnime(listType, item.id) },
            onSeparatorDeleted     = { sep  -> vm.removeSeparator(listType, sep.id) },
            onItemRenamed          = { item, current -> showRenameDialog(item, current) },
            onCropRequested        = { item -> openCropForItem(item) },
            onHistoryMove          = { item, from, to -> vm.logMove(listType, item.title, from, to) },
            onShowDeleteDialog     = { item, onConfirm -> showDeleteDialog(item, onConfirm) },
            onSeparatorDeleteDialog = { sep, onConfirm -> showSeparatorDeleteDialog(sep, onConfirm) },
            onTierLabelChanged     = { item, tier -> vm.updateTierLabel(item, tier) }
        ).also { it.topLimit = readBackdropLimit() }
    }

    private fun setupConcatAdapter() {
        val mainHeader = HeaderAdapter(R.layout.item_list_header, mainHeaderId) { v -> bindMainHeader(v) }
        val config = ConcatAdapter.Config.Builder()
            .setIsolateViewTypes(true)
            .setStableIdMode(ConcatAdapter.Config.StableIdMode.NO_STABLE_IDS)
            .build()
        concatAdapter = ConcatAdapter(config, mainHeader, animeAdapter)
    }

    private fun setupRecyclerView() {
        rv().apply {
            layoutManager = LinearLayoutManager(requireContext())
            setHasFixedSize(true)
            // Rows are focusable (they ripple and take long-presses). Without this the RecyclerView
            // hands initial focus to the first row and scrolls it fully into view, so the list opens
            // already past its own header and the user has to scroll back up.
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            adapter = concatAdapter
            itemAnimator = null
            setItemViewCacheSize(20)
            setRecycledViewPool(RecyclerView.RecycledViewPool().apply {
                setMaxRecycledViews(1, 15)
                setMaxRecycledViews(2, 20)
            })
        }
        dragHelper = ItemTouchHelper(
            DragDropCallback(isRomance = isRomance, enableSwipeDelete = false, longPressDrag = false)
        )
        dragHelper!!.attachToRecyclerView(rv())
        animeAdapter.attachTouchHelper(dragHelper!!)
    }

    // Suppresses btn re-show during the smoothScroll animation triggered by btn click.
    // Without this, every onScrolled frame during the scroll-up flashes the btn back on.
    private var suppressShowBtn = false

    private val topRequest: () -> Unit = {
        suppressShowBtn = true
        rv().smoothScrollToPosition(0)
    }

    /**
     * Re-evaluate scroll-top button visibility from current scroll position.
     * Idempotent — MainActivity.show/hideScrollTopBtn dedupe internally.
     * Called from scroll listener AND onResume so tab-switch + return restores button.
     */
    private fun syncScrollTopBtn() {
        val mainActivity = activity as? MainActivity ?: return
        val scrollY = rv().computeVerticalScrollOffset()
        if (scrollY <= 0) suppressShowBtn = false  // reached top, allow show again
        when {
            suppressShowBtn -> mainActivity.hideScrollTopBtn()
            scrollY > 300 -> {
                mainActivity.onScrollTopRequested = topRequest
                mainActivity.onScrollResetRequested = null
                mainActivity.showScrollTopBtn(scrollColor)
            }
            else -> mainActivity.hideScrollTopBtn()
        }
    }

    private fun setupScrollListener() {
        rv().addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                syncScrollTopBtn()
            }
            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                // User touched the list mid-smoothScroll — relinquish auto-scroll suppression
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    suppressShowBtn = false
                }
                // Follow the artwork the user has scrolled to, but only once the list settles —
                // swapping the ambient image mid-fling reads as flicker.
                if (newState == RecyclerView.SCROLL_STATE_IDLE) syncAmbient()
            }
        })
    }

    /** Feeds the ambient backdrop the topmost real anime currently on screen. */
    private fun syncAmbient() {
        val list = listLiveData.value ?: return
        val lm = rv().layoutManager as? LinearLayoutManager ?: return
        val first = lm.findFirstVisibleItemPosition().coerceAtLeast(0)
        // The header adapter occupies the first slot of the ConcatAdapter.
        val item = list.getOrNull(first - HEADER_COUNT)
            ?: list.firstOrNull { it.backdropUrl != null || it.localImagePath != null }
        AmbientBackdrop.show(ambientView(), item)
    }

    /** The list must open on its own header, not wherever the first layout pass happened to land. */
    private var settledAtTop = false

    private fun observeList() {
        listLiveData.observe(viewLifecycleOwner) { anime ->
            val seps = separatorsLiveData.value ?: emptyList()
            animeAdapter.setItems(anime, seps)
            countText?.text = "${anime.size} anime"
            emptyView().visibility = if (anime.isEmpty()) View.VISIBLE else View.GONE
            if (!settledAtTop && anime.isNotEmpty()) {
                settledAtTop = true
                rv().post { (rv().layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(0, 0) }
            }
            rv().post { syncAmbient() }
        }
        separatorsLiveData.observe(viewLifecycleOwner) { seps ->
            val anime = listLiveData.value ?: emptyList()
            animeAdapter.setItems(anime, seps)
        }
    }

    // === Abstract header binding — implemented by subclasses ===

    protected abstract fun bindMainHeader(v: View)
    protected abstract fun showSeparatorDialog()

    /**
     * Jump to the bottom of the list. Counted off the ConcatAdapter rather than the anime count:
     * separators are rows too, so the anime count alone lands short by however many exist.
     */
    protected fun scrollToListEnd() {
        val last = concatAdapter.itemCount - 1
        if (last < 0) return
        (rv().layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(last, 0)
    }

    // === Shared dialogs and actions ===

    protected fun readBackdropLimit(): Int =
        requireContext()
            .getSharedPreferences(AnimeAdapter.PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(AnimeAdapter.KEY_BACKDROP_LIMIT, AnimeAdapter.TOP_LIMIT_DEFAULT)

    protected fun showRenameDialog(item: AnimeItem, currentTitle: String) {
        if (!isAdded) return
        val et = EditText(requireContext()).apply {
            setText(currentTitle); selectAll()
            setPadding(48, 32, 48, 32)
            setTextColor(resources.getColor(R.color.text_primary, null))
            setHintTextColor(resources.getColor(R.color.text_hint, null))
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Zmień nazwę")
            .setView(et)
            .setPositiveButton("Zapisz") { _, _ ->
                val newTitle = et.text.toString().trim()
                if (newTitle.isEmpty() || newTitle == currentTitle) return@setPositiveButton
                vm.renameAnime(item, newTitle)
                Toast.makeText(requireContext(), "Zmieniono na: $newTitle", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Anuluj", null)
            .show()
        et.postDelayed({
            val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT)
        }, 100)
    }

    private fun openCropForItem(item: AnimeItem) {
        val activity = requireActivity() as? MainActivity ?: return
        activity.switchToSettings { activity.settingsFragment.preselectCropFor(item, listType) }
    }

    /** Scroll-to (find within list). */
    protected fun showSearchDialog() {
        if (!isAdded) return
        val themed = ThemeManager.themedContextForTab(requireContext(), listType)
        val dialogView = LayoutInflater.from(themed)
            .inflate(R.layout.dialog_find_anime, null)
        val et = dialogView.findViewById<EditText>(R.id.etFind)
        MaterialAlertDialogBuilder(themed)
            .setView(dialogView)
            .setPositiveButton("Szukaj") { _, _ ->
                val query = et.text.toString().trim()
                if (query.isEmpty()) return@setPositiveButton
                val list = listLiveData.value ?: return@setPositiveButton
                val index = list.indexOfFirst { it.title.contains(query, ignoreCase = true) }
                if (index != -1) {
                    // +1: the header adapter occupies the first slot of the ConcatAdapter.
                    (rv().layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(index + 1, 0)
                } else {
                    Toast.makeText(requireContext(), "Nie znaleziono: $query", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Anuluj", null)
            .create()
            .also { ListOptionsPopup.applyBorderedBackground(it, themed); it.show() }
    }

    /** Jikan search → add to list. */
    protected fun showAddDialog(dialogTitle: String) {
        if (!isAdded) return
        val ctx = ThemeManager.themedContextForTab(requireContext(), listType)
        val dialogView = LayoutInflater.from(ctx).inflate(R.layout.dialog_search_anime, null)
        dialogView.findViewById<TextView>(R.id.tvSearchTitle).text = dialogTitle
        val etSearch   = dialogView.findViewById<EditText>(R.id.etSearch)
        val etPosition = dialogView.findViewById<EditText>(R.id.etPosition)
        val btnSearch  = dialogView.findViewById<MaterialButton>(R.id.btnSearch)
        val tvStatus   = dialogView.findViewById<TextView>(R.id.tvSearchStatus)
        val rvResults  = dialogView.findViewById<RecyclerView>(R.id.rvResults)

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
            val animeRank  = etPosition?.text?.toString()?.trim()?.toIntOrNull()
            val dbInsertAt = if (animeRank != null) vm.animeRankToDbPosition(listType, animeRank) else null
            vm.addAnimeFromSearch(listType, sel, dbInsertAt)
            if (isAdded) Toast.makeText(ctx,
                if (animeRank != null) "Dodano na pozycję $animeRank"
                else "Dodano: ${sel.titleEn.ifBlank { sel.titleJp }}", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        fun doSearch() {
            val q = etSearch.text?.toString()?.trim() ?: return
            if (q.isEmpty()) return
            tvStatus.text = "Szukanie…"; tvStatus.visibility = View.VISIBLE
            btnSearch.isEnabled = false
            vm.searchForList(listType, q) { results ->
                btnSearch.isEnabled = true
                when {
                    results == null   -> tvStatus.text =
                        "Błąd połączenia z API" + (vm.lastJikanError()?.let { "\n($it)" } ?: "")
                    results.isEmpty() -> tvStatus.text = "Brak wyników"
                    else -> { tvStatus.text = "${results.size} wyników"; searchAdapter.submitList(results) }
                }
            }
        }
        btnSearch.setOnClickListener { doSearch() }
        etSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { doSearch(); true } else false
        }
    }

    protected fun showImportDialog(title: String) {
        if (!isAdded) return
        val ctx = ThemeManager.themedContextForTab(requireContext(), listType)
        val dialogView = LayoutInflater.from(ctx).inflate(R.layout.dialog_import, null)
        val etText = dialogView.findViewById<EditText>(R.id.etImportText)
        dialogView.findViewById<View>(R.id.rgImportListType).visibility = View.GONE
        MaterialAlertDialogBuilder(ctx)
            .setTitle(title)
            .setMessage("Jedno anime na linię:")
            .setView(dialogView)
            .setPositiveButton("Importuj") { _, _ ->
                val text = etText.text.toString()
                if (text.isBlank()) return@setPositiveButton
                vm.importFromText(listType, text)
                val count = text.lines().count { it.isNotBlank() }
                if (isAdded) Toast.makeText(ctx, "Zaimportowano $count anime!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    protected fun copyToClipboard(header: String, clipLabel: String) {
        val list = listLiveData.value ?: emptyList()
        if (list.isEmpty()) {
            Toast.makeText(requireContext(), "Lista jest pusta!", Toast.LENGTH_SHORT).show()
            return
        }
        val sb = StringBuilder("$header\n")
        list.forEachIndexed { i, item -> sb.append("${i + 1}. ${item.title}\n") }
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(clipLabel, sb.toString()))
        Toast.makeText(requireContext(), "Skopiowano do schowka!", Toast.LENGTH_SHORT).show()
    }

    protected fun showDeleteDialog(item: AnimeItem, onConfirm: () -> Unit) {
        if (!isAdded) return
        activeDialog?.dismiss()
        activeDialog = ConfirmDeleteDialog.show(
            context = ThemeManager.themedContextForTab(requireContext(), listType),
            itemTitle = item.title,
        ) {
            if (!isAdded) return@show
            onConfirm()
            Snackbar.make(rootView(), "Usunięto: ${item.title}", Snackbar.LENGTH_LONG)
                .setDuration(5000)
                .setAction("Cofnij") { vm.undoLastDelete() }
                .show()
        }.also { it.setOnDismissListener { activeDialog = null } }
    }

    private companion object {
        /** ConcatAdapter puts the main HeaderAdapter ahead of the anime rows. */
        const val HEADER_COUNT = 1
    }

    protected fun showSeparatorDeleteDialog(sep: TierSeparator, onConfirm: () -> Unit) {
        if (!isAdded) return
        activeDialog?.dismiss()
        activeDialog = ConfirmDeleteDialog.show(
            context = ThemeManager.themedContextForTab(requireContext(), listType),
            itemTitle = sep.label,
            eyebrow = getString(R.string.label_separator),
            title = getString(R.string.title_usunac_separator),
            confirmLabel = R.string.menu_usun_separator,
            noteRes = null,
        ) { onConfirm() }.also { it.setOnDismissListener { activeDialog = null } }
    }
}
