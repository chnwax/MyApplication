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
    ) {
        val view = LayoutInflater.from(anchor.context).inflate(R.layout.popup_list_menu, null)
        val tint = ColorStateList.valueOf(accent)
        ImageViewCompat.setImageTintList(view.findViewById<ImageView>(R.id.ic_separator), tint)
        ImageViewCompat.setImageTintList(view.findViewById<ImageView>(R.id.ic_import), tint)
        ImageViewCompat.setImageTintList(view.findViewById<ImageView>(R.id.ic_copy), tint)
        ImageViewCompat.setImageTintList(view.findViewById<ImageView>(R.id.ic_copy_all), tint)
        ImageViewCompat.setImageTintList(view.findViewById<ImageView>(R.id.ic_ai_visibility), tint)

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

    fun copyAllLists(context: Context, vm: AnimeViewModel) {
        val general = vm.generalList.value.orEmpty()
        val romance = vm.romanceList.value.orEmpty()
        val watch   = vm.watchlist.value.orEmpty()
        if (general.isEmpty() && romance.isEmpty() && watch.isEmpty()) {
            Toast.makeText(context, "Wszystkie listy są puste!", Toast.LENGTH_SHORT).show()
            return
        }
        val sb = StringBuilder()
        fun appendList(title: String, items: List<AnimeItem>) {
            if (items.isEmpty()) return
            sb.append("=== $title ===\n")
            items.forEachIndexed { i, item ->
                val tier  = item.tierLabel?.let { " ($it)" } ?: ""
                val score = if (item.malScore != null) "  [MAL: ${"%.2f".format(item.malScore)}]" else ""
                sb.append("${i + 1}. ${item.title}$tier$score\n")
            }
            sb.append("\n")
        }
        appendList("Ogólna", general)
        appendList("Romans", romance)
        appendList("Watchlist", watch)
        val total = general.size + romance.size + watch.size
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Wszystkie listy", sb.toString().trimEnd()))
        Toast.makeText(context, "Skopiowano $total anime z 3 list!", Toast.LENGTH_SHORT).show()
    }
}
