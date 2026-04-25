package com.example.animelist

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.animelist.databinding.FragmentRomanceListBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class RomanceListFragment : Fragment() {

    private var _binding: FragmentRomanceListBinding? = null
    private val binding get() = _binding!!
    private val vm: AnimeViewModel by activityViewModels()

    private lateinit var romanceAdapter: AnimeAdapter
    private lateinit var concatAdapter: ConcatAdapter
    private var countText: TextView? = null
    private var dragHelper: ItemTouchHelper? = null  // held to detach in onDestroyView
    private var activeDialog: androidx.appcompat.app.AlertDialog? = null    // i2: owned by Fragment, dismissed in onDestroyView

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentRomanceListBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        romanceAdapter = AnimeAdapter(
            isRomance           = true,
            onOrderChanged      = { vm.reorderList(ListType.ROMANCE, it) },
            onItemDeleted       = { item ->
                if (item.isSeparator) vm.removeSeparator(ListType.ROMANCE, item.id)
                else vm.removeAnime(ListType.ROMANCE, item.id)
            },
            onItemRenamed       = { item, current -> showRenameDialog(item, current) },
            onCropRequested     = { item -> openCropForItem(item, ListType.ROMANCE) },
            onHistoryMove       = { item, from, to -> vm.logMove(ListType.ROMANCE, item.title, from, to) },
            // i2: Fragment owns the dialog — safe requireContext() + dismissal in onDestroyView
            onShowDeleteDialog  = { item, onConfirm -> showDeleteDialog(item, onConfirm) },
            onTierLabelChanged  = { item, tier -> vm.updateTierLabel(item, tier) }
        ).also { it.topLimit = readBackdropLimit() }

        val mainHeaderAdapter = HeaderAdapter(R.layout.item_romance_header, 2000L) { v ->
            v.findViewById<View>(R.id.btnAdd).setOnClickListener { showAddDialog() }
            // ⚙ opens Settings
            v.findViewById<View>(R.id.btnImport).setOnClickListener {
                (activity as? MainActivity)?.run {
                    if (!isSettingsVisible) switchToSettings {}
                }
            }
            // ⋮ popup
            v.findViewById<View>(R.id.btnCopy).setOnClickListener { anchor ->
                val popup = android.widget.PopupMenu(requireContext(), anchor)
                popup.menuInflater.inflate(R.menu.menu_tier_options, popup.menu)
                popup.setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        R.id.action_add_separator -> { showSeparatorDialog(); true }
                        R.id.action_import -> { showImportDialog(); true }
                        R.id.action_copy   -> { copyToClipboard();  true }
                        else               -> false
                    }
                }
                popup.show()
            }
            countText = v.findViewById(R.id.tvCount)
            val n = vm.romanceList.value?.size ?: 0
            countText?.text = "$n anime"
        }

        val sectionHeaderAdapter = HeaderAdapter(R.layout.item_section_header, 2001L) { v ->
            val title = v.findViewById<TextView>(R.id.tvSectionTitle)
            title.text = "ROMANS"
            title.setTextColor(androidx.core.content.ContextCompat.getColor(requireContext(), R.color.col_romance))
            v.findViewById<View>(R.id.viewAccent)
                .setBackgroundResource(R.drawable.bg_section_accent_romance)
            v.findViewById<View>(R.id.btnSearch)
                .setOnClickListener { showSearchDialog() }
            v.findViewById<ImageView>(R.id.btnScroll).apply {
                setImageResource(R.drawable.ic_nav_down)
                setOnClickListener {
                    val count = vm.romanceList.value?.size ?: 0
                    val lm = binding.rvRomance.layoutManager as? LinearLayoutManager
                    lm?.scrollToPositionWithOffset(count + 1, 0)
                }
            }
        }

        val config = ConcatAdapter.Config.Builder()
            .setIsolateViewTypes(true)
            .setStableIdMode(ConcatAdapter.Config.StableIdMode.NO_STABLE_IDS)
            .build()
        concatAdapter = ConcatAdapter(config, mainHeaderAdapter, sectionHeaderAdapter, romanceAdapter)

        binding.rvRomance.layoutManager = LinearLayoutManager(requireContext())
        binding.rvRomance.setHasFixedSize(true)  // RecyclerView size is match_parent inside CoordinatorLayout — never changes due to adapter content
        binding.rvRomance.adapter = concatAdapter
        binding.rvRomance.itemAnimator = null
        binding.rvRomance.setItemViewCacheSize(20)
        binding.rvRomance.setRecycledViewPool(RecyclerView.RecycledViewPool().apply {
            setMaxRecycledViews(1, 15)
            setMaxRecycledViews(2, 20)
        })

        dragHelper = ItemTouchHelper(DragDropCallback(enableSwipeDelete = false))
        dragHelper!!.attachToRecyclerView(binding.rvRomance)
        romanceAdapter.attachTouchHelper(dragHelper!!)

        binding.rvRomance.addOnScrollListener(object : androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            private var totalDy = 0
            private var btnShown = false
            // Allocate scroll callbacks ONCE — old code allocated two new lambdas on every
            // scroll frame while totalDy > 300, putting GC pressure on the main thread.
            private val topRequest: () -> Unit = { binding.rvRomance.smoothScrollToPosition(0) }
            private val resetRequest: () -> Unit = { totalDy = 0 }
            override fun onScrolled(rv: androidx.recyclerview.widget.RecyclerView, dx: Int, dy: Int) {
                totalDy += dy
                val mainActivity = activity as? MainActivity ?: return
                if (totalDy > 300) {
                    // Reassign refs (cheap — same objects every time) so tab-switching
                    // doesn't leave stale callbacks pointing at the other fragment.
                    mainActivity.onScrollTopRequested = topRequest
                    mainActivity.onScrollResetRequested = resetRequest
                    if (!btnShown) {
                        mainActivity.showScrollTopBtn(COLOR_PINK)
                        btnShown = true
                    }
                } else if (totalDy <= 0) {
                    totalDy = 0
                    if (btnShown) {
                        mainActivity.hideScrollTopBtn()
                        btnShown = false
                    }
                }
            }
        })

        vm.romanceList.observe(viewLifecycleOwner) { list ->
            romanceAdapter.updateItems(list)
            countText?.text = "${list.size} anime"
        }

        binding.rvRomance.post {
            romanceAdapter.notifyItemRangeChanged(0, romanceAdapter.itemCount, AnimeAdapter.PAYLOAD_OFFSET)
        }
    }

    override fun onResume() {
        super.onResume()
        val newLimit = readBackdropLimit()
        if (romanceAdapter.topLimit != newLimit) {
            romanceAdapter.topLimit = newLimit
            // Single submitList — DiffUtil detects viewType changes (TOP vs NORMAL)
            // and refreshes only affected items. No flash, no double DiffUtil pass.
            vm.romanceList.value?.let { romanceAdapter.updateItems(it) }
        } else {
            romanceAdapter.notifyItemRangeChanged(0, romanceAdapter.itemCount, AnimeAdapter.PAYLOAD_OFFSET)
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden) onResume()
    }

    private fun readBackdropLimit(): Int =
        requireContext()
            .getSharedPreferences(AnimeAdapter.PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(AnimeAdapter.KEY_BACKDROP_LIMIT, AnimeAdapter.TOP_LIMIT_DEFAULT)

    private fun showRenameDialog(item: AnimeItem, currentTitle: String) {
        if (!isAdded) return
        val et = EditText(requireContext()).apply {
            setText(currentTitle)
            selectAll()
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
            val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE)
                    as android.view.inputmethod.InputMethodManager
            imm.showSoftInput(et, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }, 100)
    }

    private fun openCropForItem(item: AnimeItem, type: ListType) {
        val activity = requireActivity() as? MainActivity ?: return
        activity.switchToSettings { activity.settingsFragment.preselectCropFor(item, type) }
    }

    private fun showSearchDialog() {
        if (!isAdded) return
        val et = EditText(requireContext()).apply {
            hint = "Tytuł anime..."
            setPadding(48, 32, 48, 32)
            setTextColor(resources.getColor(R.color.text_primary, null))
            setHintTextColor(resources.getColor(R.color.text_hint, null))
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Szukaj anime")
            .setView(et)
            .setPositiveButton("Szukaj") { _, _ ->
                val query = et.text.toString().trim()
                if (query.isEmpty()) return@setPositiveButton
                val list = vm.romanceList.value ?: return@setPositiveButton
                val index = list.indexOfFirst { it.title.contains(query, ignoreCase = true) }
                if (index != -1) {
                    val lm = binding.rvRomance.layoutManager as? LinearLayoutManager
                    lm?.scrollToPositionWithOffset(index + 2, 0)
                } else {
                    Toast.makeText(requireContext(), "Nie znaleziono: $query", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun showAddDialog() {
        if (!isAdded) return
        val ctx = requireContext()
        val dialogView = LayoutInflater.from(ctx).inflate(R.layout.dialog_search_anime, null)
        val etSearch   = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etSearch)
        val etPosition = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etPosition)
        val btnSearch  = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSearch)
        val tvStatus   = dialogView.findViewById<TextView>(R.id.tvSearchStatus)
        val rvResults  = dialogView.findViewById<RecyclerView>(R.id.rvResults)

        val searchAdapter = AnimeSearchAdapter { result ->
            val insertAt = etPosition?.text?.toString()?.trim()?.toIntOrNull()
            vm.addAnimeFromSearch(ListType.ROMANCE, result, insertAt)
            if (isAdded) Toast.makeText(ctx,
                if (insertAt != null) "Dodano na pozycję $insertAt"
                else "Dodano: ${result.titleEn.ifBlank { result.titleJp }}", Toast.LENGTH_SHORT).show()
            activeDialog?.dismiss()
        }
        rvResults.layoutManager = LinearLayoutManager(ctx)
        rvResults.adapter = searchAdapter
        rvResults.itemAnimator = null

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle("Szukaj anime (Romans)")
            .setView(dialogView)
            .setNegativeButton("Anuluj", null)
            .create()
        activeDialog = dialog
        dialog.show()

        fun doSearch() {
            val q = etSearch.text?.toString()?.trim() ?: return
            if (q.isEmpty()) return
            tvStatus.text = "Szukanie…"; tvStatus.visibility = View.VISIBLE
            btnSearch.isEnabled = false
            vm.searchAnime(q) { results ->
                btnSearch.isEnabled = true
                when {
                    results == null -> tvStatus.text = "❌ Błąd połączenia z API"
                    results.isEmpty() -> tvStatus.text = "Brak wyników"
                    else -> { tvStatus.text = "${results.size} wyników"; searchAdapter.submitList(results) }
                }
            }
        }
        btnSearch.setOnClickListener { doSearch() }
        etSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) { doSearch(); true } else false
        }
    }

    private fun showImportDialog() {
        if (!isAdded) return
        val ctx = requireContext()
        val dialogView = LayoutInflater.from(ctx).inflate(R.layout.dialog_import, null)
        val etText = dialogView.findViewById<EditText>(R.id.etImportText)
        dialogView.findViewById<View>(R.id.rgImportListType).visibility = View.GONE

        MaterialAlertDialogBuilder(ctx)
            .setTitle("Importuj do Romansu")
            .setMessage("Jedno anime na linię:")
            .setView(dialogView)
            .setPositiveButton("Importuj") { _, _ ->
                val text = etText.text.toString()
                if (text.isBlank()) return@setPositiveButton
                vm.importFromText(ListType.ROMANCE, text)
                val count = text.lines().count { it.isNotBlank() }
                if (isAdded) Toast.makeText(ctx, "Zaimportowano $count anime!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun copyToClipboard() {
        val list = vm.romanceList.value ?: emptyList()
        if (list.isEmpty()) {
            Toast.makeText(requireContext(), "Lista jest pusta!", Toast.LENGTH_SHORT).show()
            return
        }
        val sb = StringBuilder("=== Lista Romans ===\n")
        list.forEach { sb.append("${it.position}. ${it.title}\n") }
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Romans Tier List", sb.toString()))
        Toast.makeText(requireContext(), "Skopiowano do schowka!", Toast.LENGTH_SHORT).show()
    }

    override fun onDestroyView() {
        activeDialog?.dismiss()
        activeDialog = null
        binding.rvRomance.clearOnScrollListeners()  // fix: removes our OnScrollListener
        binding.rvRomance.adapter = null
        dragHelper?.attachToRecyclerView(null)
        dragHelper = null
        countText = null
        // Clear lambdas in MainActivity to prevent binding leak via captured closure
        (activity as? MainActivity)?.let {
            it.onScrollTopRequested = null
            it.onScrollResetRequested = null
        }
        super.onDestroyView()
        _binding = null
    }

    private fun showSeparatorDialog() {
        if (!isAdded) return
        val et = EditText(requireContext()).apply {
            hint = "Nazwa separatora (np. TOP, Ulubione...)"
            setPadding(48, 32, 48, 32)
            setTextColor(resources.getColor(R.color.text_primary, null))
            setHintTextColor(resources.getColor(R.color.text_hint, null))
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Dodaj separator")
            .setView(et)
            .setPositiveButton("Dodaj") { _, _ ->
                val label = et.text.toString().trim()
                if (label.isEmpty()) return@setPositiveButton
                vm.addSeparator(ListType.ROMANCE, label)
                Toast.makeText(requireContext(), "Dodano separator: $label", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun showDeleteDialog(item: AnimeItem, onConfirm: () -> Unit) {
        if (!isAdded) return
        activeDialog?.dismiss()
        activeDialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Potwierdzenie")
            .setMessage("Na pewno usunąć \"${item.title}\"?")
            .setPositiveButton("Usuń") { _, _ -> onConfirm() }
            .setNegativeButton("Anuluj", null)
            .also { it.setOnDismissListener { activeDialog = null } }
            .show()
    }
    companion object {
        private val COLOR_PINK = android.graphics.Color.parseColor("#ffb7c5")
    }

}
