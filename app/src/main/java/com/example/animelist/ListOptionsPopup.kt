package com.example.animelist

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.PopupWindow
import android.widget.Toast
import androidx.core.widget.ImageViewCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Shared themed overflow menu for the three list headers (General, Romance, Watchlist). */
object ListOptionsPopup {

    fun show(
        anchor: View,
        accent: Int,
        showSeparator: Boolean,
        onAddSeparator: () -> Unit,
        onImport: () -> Unit,
        onCopy: () -> Unit,
        onCopyAll: () -> Unit,
        showAiVisibility: Boolean = false,
        onAiVisibility: () -> Unit = {},
        /** "Kopiuj wybrane listy…" — hidden when null. */
        onCopySelected: (() -> Unit)? = null,
    ) {
        val view = LayoutInflater.from(anchor.context).inflate(R.layout.popup_list_menu, null)
        val tint = ColorStateList.valueOf(accent)
        ImageViewCompat.setImageTintList(view.findViewById<ImageView>(R.id.ic_separator), tint)
        ImageViewCompat.setImageTintList(view.findViewById<ImageView>(R.id.ic_import), tint)
        ImageViewCompat.setImageTintList(view.findViewById<ImageView>(R.id.ic_copy), tint)
        ImageViewCompat.setImageTintList(view.findViewById<ImageView>(R.id.ic_copy_all), tint)
        ImageViewCompat.setImageTintList(view.findViewById<ImageView>(R.id.ic_ai_visibility), tint)
        ImageViewCompat.setImageTintList(view.findViewById<ImageView>(R.id.ic_copy_selected), tint)

        val widthPx = (236 * anchor.resources.displayMetrics.density).toInt()
        val popup = PopupWindow(
            view,
            widthPx,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        )
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.elevation = 20f
        popup.animationStyle = R.style.PopupMenuAnim

        val sepRow = view.findViewById<View>(R.id.row_add_separator)
        if (showSeparator) {
            sepRow.setOnClickListener { popup.dismiss(); onAddSeparator() }
        } else {
            sepRow.visibility = View.GONE
        }
        view.findViewById<View>(R.id.row_import).setOnClickListener { popup.dismiss(); onImport() }
        view.findViewById<View>(R.id.row_ai_visibility).apply {
            visibility = if (showAiVisibility) View.VISIBLE else View.GONE
            if (showAiVisibility) setOnClickListener { popup.dismiss(); onAiVisibility() }
        }
        view.findViewById<View>(R.id.row_copy).setOnClickListener { popup.dismiss(); onCopy() }
        view.findViewById<View>(R.id.row_copy_all).setOnClickListener { popup.dismiss(); onCopyAll() }
        view.findViewById<View>(R.id.row_copy_selected).apply {
            visibility = if (onCopySelected != null) View.VISIBLE else View.GONE
            onCopySelected?.let { action -> setOnClickListener { popup.dismiss(); action() } }
        }

        val yOffset = (6 * anchor.resources.displayMetrics.density).toInt()
        popup.showAsDropDown(anchor, 0, yOffset, Gravity.END)
        popup.applyBlurBehind(24)
    }

    /**
     * PopupWindow exposes no blur setter, so the radius has to be pushed onto the window's
     * LayoutParams after it is attached. No-ops where the compositor has blur off
     * (battery saver, low-end GPU) — the popup then just renders on its own translucency.
     */
    private fun PopupWindow.applyBlurBehind(radiusDp: Int) {
        val root = contentView.rootView
        val wm = root.context.getSystemService(WindowManager::class.java) ?: return
        if (!wm.isCrossWindowBlurEnabled) return
        val lp = root.layoutParams as? WindowManager.LayoutParams ?: return
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        lp.blurBehindRadius = (radiusDp * root.resources.displayMetrics.density).toInt()
        wm.updateViewLayout(root, lp)
    }

    /** Gives a dialog a thin themed border (matching the 3-dot menu card) via its window bg. */
    fun applyBorderedBackground(dialog: androidx.appcompat.app.AlertDialog, themed: Context) {
        val inset = (16 * themed.resources.displayMetrics.density).toInt()
        dialog.window?.setBackgroundDrawable(
            android.graphics.drawable.InsetDrawable(
                androidx.core.content.ContextCompat.getDrawable(themed, R.drawable.bg_search_dialog),
                inset
            )
        )
    }

    /** Order and headings used both by "Kopiuj wszystkie listy" and by the picker. */
    private val COPY_ORDER = listOf(
        ListType.GENERAL   to "Ogólna",
        ListType.ROMANCE   to "Romans",
        ListType.MANGA     to "Manga",
        ListType.WATCHLIST to "Watchlist",
        ListType.READLIST  to "Readlist",
    )
    private const val KEY_COPY_SELECTION = "copy_lists_selection"

    private fun itemsFor(vm: AnimeViewModel, type: ListType): List<AnimeItem> = when (type) {
        ListType.GENERAL   -> vm.generalList.value
        ListType.ROMANCE   -> vm.romanceList.value
        ListType.MANGA     -> vm.mangaList.value
        ListType.WATCHLIST -> vm.watchlist.value
        ListType.READLIST  -> vm.readlist.value
    }.orEmpty()

    fun copyAllLists(context: Context, vm: AnimeViewModel) =
        copyLists(context, vm, COPY_ORDER.map { it.first }, "Wszystkie listy")

    /**
     * "Kopiuj wybrane listy…": a checkbox per list (with its size). The last choice is remembered,
     * so a recurring "just the tier lists" copy is one tap after the first time.
     */
    fun showCopyListsPicker(themed: Context, vm: AnimeViewModel) {
        val view = LayoutInflater.from(themed).inflate(R.layout.dialog_copy_lists, null)
        val container = view.findViewById<android.widget.LinearLayout>(R.id.llCopyLists)
        val prefs = themed.getSharedPreferences(AnimeAdapter.PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getStringSet(KEY_COPY_SELECTION, null)
        val density = themed.resources.displayMetrics.density

        val boxes = COPY_ORDER.map { (type, label) ->
            val count = itemsFor(vm, type).size
            val box = com.google.android.material.checkbox.MaterialCheckBox(themed).apply {
                text = "$label  ·  $count"
                setTextAppearance(R.style.TextAppearance_AnimeApp_Body)
                minHeight = (48 * density).toInt()
                isEnabled = count > 0
                alpha = if (count > 0) 1f else 0.4f
                isChecked = count > 0 && (saved == null || type.name in saved)
            }
            container.addView(box)
            box to type
        }

        val dialog = MaterialAlertDialogBuilder(themed)
            .setView(view)
            .setPositiveButton(R.string.action_kopiuj, null)
            .setNegativeButton(R.string.action_anuluj, null)
            .create()
        applyBorderedBackground(dialog, themed)
        dialog.show()

        val positive = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
        fun refresh() { positive?.isEnabled = boxes.any { it.first.isChecked } }
        boxes.forEach { (box, _) -> box.setOnCheckedChangeListener { _, _ -> refresh() } }
        refresh()
        positive?.setOnClickListener {
            val chosen = boxes.filter { it.first.isChecked }.map { it.second }
            prefs.edit().putStringSet(KEY_COPY_SELECTION, chosen.map { it.name }.toSet()).apply()
            copyLists(themed, vm, chosen, "Wybrane listy")
            dialog.dismiss()
        }
    }

    private fun copyLists(context: Context, vm: AnimeViewModel, types: List<ListType>, clipLabel: String) {
        val chosen = COPY_ORDER.filter { it.first in types }
            .map { (type, title) -> Triple(type, title, itemsFor(vm, type)) }
            .filter { it.third.isNotEmpty() }
        if (chosen.isEmpty()) {
            Toast.makeText(context, "Wybrane listy są puste!", Toast.LENGTH_SHORT).show()
            return
        }
        val sb = StringBuilder()
        // The rating legend only means something when a rated (tier) list is in the copy.
        val anyTierList = chosen.any { !it.first.isFlatQueue() }
        if (anyTierList) EnjoymentRating.appendExplanation(sb)
        for ((type, title, items) in chosen) {
            val includeEnjoyment = !type.isFlatQueue()
            sb.append("=== $title ===\n")
            items.forEachIndexed { i, item ->
                val tier  = item.tierLabel?.let { " ($it)" } ?: ""
                val score = if (item.malScore != null) "  [MAL: ${"%.2f".format(item.malScore)}]" else ""
                val enjoyment = if (includeEnjoyment) EnjoymentRating.suffix(item) else ""
                sb.appendLine("${i + 1}. ${item.title}$tier$enjoyment$score")
                if (includeEnjoyment) OpinionNotes.appendForCopy(sb, item)
            }
            sb.append("\n")
        }
        val total = chosen.sumOf { it.third.size }
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(clipLabel, sb.toString().trimEnd()))
        val what = PolishPlural.format(total, "pozycję", "pozycje", "pozycji")
        val from = if (types.size == COPY_ORDER.size) "ze wszystkich list"
                   else "z: " + chosen.joinToString(", ") { it.second }
        Toast.makeText(context, "Skopiowano $what $from", Toast.LENGTH_SHORT).show()
    }

    private fun ListType.isFlatQueue() = this == ListType.WATCHLIST || this == ListType.READLIST
}
