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
import com.google.android.material.textfield.MaterialAutoCompleteTextView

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
            listType               = listType,
            onOrderChanged         = { anime, seps -> vm.reorderList(listType, anime, seps) },
            onItemDeleted          = { item -> vm.removeAnime(listType, item.id) },
            onSeparatorDeleted     = { sep  -> vm.removeSeparator(listType, sep.id) },
            onItemRenamed          = { item, current -> showRenameDialog(item, current) },
            onCropRequested        = { item -> openCropForItem(item) },
            onHistoryMove          = { item, from, to -> vm.logMove(listType, item.title, from, to) },
            onShowDeleteDialog     = { item, onConfirm -> showDeleteDialog(item, onConfirm) },
            onSeparatorDeleteDialog = { sep, onConfirm -> showSeparatorDeleteDialog(sep, onConfirm) },
            onTierLabelChanged     = { item, tier -> vm.updateTierLabel(item, tier) },
            onEnjoymentRatingRequested = { item -> showEnjoymentRatingDialog(item) },
            onOpinionNoteRequested = { item -> showOpinionNoteDialog(item) },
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
            // With descendants blocked the RecyclerView itself is what takes focus, and the moment
            // the window leaves touch mode (a Back gesture, any hardware/IME key) Android paints its
            // default focus highlight — a 12 % white veil — over the whole list. It stayed until
            // the list lost focus (switching tier list), which read as the screen "fogging over".
            defaultFocusHighlightEnabled = false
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
        // Both sides of a flip are resumed together, but only one is on screen. Without this the
        // hidden side (resumed last) decided whether the button shows and which list it scrolls.
        if (!rv().isShown) return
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
        // The header adapter occupies the first slot of the ConcatAdapter, and separator rows sit
        // between the anime — indexing the anime list directly picked a title several rows off.
        val item = animeAdapter.animeAtOrAfter(first - HEADER_COUNT)
            ?: list.firstOrNull { it.backdropUrl != null || it.localImagePath != null }
        AmbientBackdrop.show(ambientView(), item)
    }

    /**
     * Re-evaluates the scroll-to-top button for this list. The flip host calls it once its side
     * becomes visible: until then the button kept describing — and scrolling — the hidden side.
     */
    fun refreshScrollTopButton() {
        if (view == null) return
        rv().post { if (view != null) syncScrollTopBtn() }
    }

    /** The list must open on its own header, not wherever the first layout pass happened to land. */
    private var settledAtTop = false

    private fun observeList() {
        listLiveData.observe(viewLifecycleOwner) { anime ->
            val seps = separatorsLiveData.value ?: emptyList()
            animeAdapter.setItems(anime, seps)
            countText?.text = countLabel(anime.size)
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

    /**
     * Count pill text. The observer used to hard-code "anime", overwriting the manga header's
     * "N mang" a moment after it was bound.
     */
    protected open fun countLabel(count: Int): String = "$count anime"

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
        activeDialog?.dismiss()
        val themed = ThemeManager.themedContextForTab(requireContext(), listType)
        activeDialog = RenameDialog.show(themed, currentTitle) { newTitle ->
            vm.renameAnime(item, newTitle)
            Toast.makeText(themed.applicationContext, "Zmieniono na: $newTitle", Toast.LENGTH_SHORT).show()
        }.also { dialog ->
            dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        }
    }

    protected fun showEnjoymentRatingDialog(item: AnimeItem) {
        if (!isAdded) return
        activeDialog?.dismiss()
        val themed = ThemeManager.themedContextForTab(requireContext(), listType)
        activeDialog = EnjoymentRatingDialog.show(themed, item) { rating ->
            vm.updateEnjoymentRating(item, rating)
        }.also { dialog ->
            dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        }
    }

    protected fun showOpinionNoteDialog(item: AnimeItem) {
        if (!isAdded) return
        activeDialog?.dismiss()
        val themed = ThemeManager.themedContextForTab(requireContext(), listType)
        activeDialog = OpinionNoteDialog.show(themed, item) { note ->
            vm.updateOpinionNote(item, note)
        }.also { dialog ->
            dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        }
    }

    private fun openCropForItem(item: AnimeItem) {
        val activity = requireActivity() as? MainActivity ?: return
        activity.switchToSettings { activity.settingsFragment.preselectCropFor(item, listType) }
    }

    /** Scroll-to (find within list). */
    protected fun showSearchDialog() {
        if (!isAdded) return
        val themed = ThemeManager.themedContextForTab(requireContext(), listType)
        activeDialog?.dismiss()
        activeDialog = FindInListDialog.show(themed) { query ->
            // Position in the adapter's rows, not in the anime list: separators are rows too, so
            // the anime index landed one row early per separator above the match.
            val row = animeAdapter.indexOfAnime { it.matchesQuery(query) }
            if (row < 0 || view == null) return@show false
            (rv().layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(row + HEADER_COUNT, 0)
            rv().post { if (view != null) syncAmbient() }
            true
        }.also { dialog ->
            dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        }
    }

    /** Jikan search → add to list. */
    protected fun showAddDialog(dialogTitle: String) {
        if (!isAdded) return
        val ctx = ThemeManager.themedContextForTab(requireContext(), listType)
        val dialogView = LayoutInflater.from(ctx).inflate(R.layout.dialog_search_anime, null)
        dialogView.findViewById<TextView>(R.id.tvSearchTitle).text = dialogTitle
        val etSearch   = dialogView.findViewById<EditText>(R.id.etSearch)
        val etPosition = dialogView.findViewById<EditText>(R.id.etPosition)
        val ratingDropdown = dialogView.findViewById<MaterialAutoCompleteTextView>(
            R.id.dropdownEnjoymentRating
        )
        val btnSearch  = dialogView.findViewById<MaterialButton>(R.id.btnSearch)
        val tvStatus   = dialogView.findViewById<TextView>(R.id.tvSearchStatus)
        val rvResults  = dialogView.findViewById<RecyclerView>(R.id.rvResults)

        var selected: AnimeSearchResult? = null
        var enjoymentRating: Int? = null
        var addButton: android.widget.Button? = null
        val accent = ThemeManager.primaryColorForTab(requireContext(), listType)
        // Styled like the app's menus (card popup, 46dp inset rows, accent check on the current
        // choice) instead of the stock simple_dropdown_item_1line list.
        var ratingIndex = 0
        val textColor = androidx.core.content.ContextCompat.getColor(ctx, R.color.text_primary)
        val check = androidx.appcompat.content.res.AppCompatResources.getDrawable(ctx, R.drawable.ic_check)
            ?.mutate()?.apply { setTint(accent) }
        ratingDropdown.setAdapter(object : android.widget.ArrayAdapter<String>(
            ctx, R.layout.item_dropdown_option, EnjoymentRating.CHOICE_LABELS,
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getView(position, convertView, parent) as TextView).apply {
                    val chosen = position == ratingIndex
                    setTextColor(if (chosen) accent else textColor)
                    setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, if (chosen) check else null, null)
                }
        })
        ratingDropdown.setDropDownBackgroundDrawable(
            androidx.appcompat.content.res.AppCompatResources.getDrawable(ctx, R.drawable.bg_dropdown_popup)
        )
        ratingDropdown.dropDownVerticalOffset = (4 * resources.displayMetrics.density).toInt()
        ratingDropdown.setText(EnjoymentRating.CHOICE_LABELS.first(), false)
        ratingDropdown.setOnItemClickListener { _, _, index, _ ->
            ratingIndex = index
            enjoymentRating = EnjoymentRating.fromChoiceIndex(index)
        }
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
            vm.addAnimeFromSearch(listType, sel, dbInsertAt, enjoymentRating)
            val name = sel.titleEn.ifBlank { sel.titleJp }
            val count = listLiveData.value?.size ?: 0
            // A rank past the end (or 0) is appended, so say that instead of echoing the number.
            val msg = when {
                animeRank == null        -> "Dodano: $name"
                animeRank in 1..count    -> "Dodano „$name” na pozycję $animeRank"
                else                     -> "Dodano „$name” na koniec listy"
            }
            if (isAdded) Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        var searchToken = 0
        fun doSearch() {
            val q = etSearch.text?.toString()?.trim() ?: return
            if (q.isEmpty()) return
            // A new query invalidates the previous pick. "Dodaj" used to stay armed with a title
            // from the earlier result list — no longer on screen — and added that instead.
            selected = null
            addButton?.isEnabled = false
            searchAdapter.submitList(emptyList())
            hideKeyboard(etSearch)
            tvStatus.text = "Szukanie…"; tvStatus.visibility = View.VISIBLE
            btnSearch.isEnabled = false
            val token = ++searchToken
            vm.searchForList(listType, q) { results ->
                if (token != searchToken) return@searchForList   // a newer query is in flight
                btnSearch.isEnabled = true
                when {
                    results == null   -> tvStatus.text =
                        "Błąd połączenia z API" + (vm.lastJikanError()?.let { "\n($it)" } ?: "")
                    results.isEmpty() -> tvStatus.text = "Brak wyników dla „$q”"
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
                val appCtx = requireContext().applicationContext
                vm.importFromText(listType, text) { added ->
                    // Reports what was really added: titles already on the list are skipped.
                    val msg = if (added == 0) "Nic nie dodano — te tytuły są już na liście"
                              else "Zaimportowano: ${countLabel(added)}"
                    Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()
                }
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
        val sb = StringBuilder()
        EnjoymentRating.appendExplanation(sb)
        sb.appendLine(header)
        list.forEachIndexed { i, item ->
            sb.appendLine("${i + 1}. ${item.title}${EnjoymentRating.suffix(item)}")
            OpinionNotes.appendForCopy(sb, item)
        }
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(clipLabel, sb.toString()))
        Toast.makeText(requireContext(), "Skopiowano do schowka!", Toast.LENGTH_SHORT).show()
    }

    /**
     * Deletes at once and offers "Cofnij" — the pre-redesign behaviour the user asked to keep.
     * The redesign had put a confirmation dialog in front of every delete, which the user rejected
     * outright; undo already restores the row at its old position (and tier).
     */
    protected fun showDeleteDialog(item: AnimeItem, onConfirm: () -> Unit) {
        if (!isAdded) return
        onConfirm()
        UndoSnackbar.show(rootView(), "Usunięto: ${item.title}") { vm.undoLastDelete() }
    }

    private companion object {
        /** ConcatAdapter puts the main HeaderAdapter ahead of the anime rows. */
        const val HEADER_COUNT = 1
    }

    /** Results land under the soft keyboard otherwise — it stayed up after the search key. */
    private fun hideKeyboard(field: View) {
        val imm = field.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(field.windowToken, 0)
        // Without dropping focus some keyboards pop straight back when the results re-layout.
        field.clearFocus()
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
