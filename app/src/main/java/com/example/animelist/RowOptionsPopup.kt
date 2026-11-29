package com.example.animelist

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.PopupWindow
import android.widget.TextView
import androidx.core.widget.ImageViewCompat

/** One contextual-menu implementation for tier-list, watchlist and readlist rows. */
object RowOptionsPopup {
    fun show(
        anchor: View,
        title: String,
        accent: Int,
        deleteLabelRes: Int,
        showRename: Boolean,
        showEnjoymentRating: Boolean,
        showOpinionNote: Boolean,
        onRename: () -> Unit,
        onEnjoymentRating: () -> Unit,
        onOpinionNote: () -> Unit,
        onDelete: () -> Unit,
    ) {
        val ctx = anchor.context
        val view = LayoutInflater.from(ctx).inflate(R.layout.popup_row_menu, null)
        view.findViewById<TextView>(R.id.tvRowTitle).text = title
        view.findViewById<TextView>(R.id.tvDeleteLabel).setText(deleteLabelRes)

        val tint = ColorStateList.valueOf(accent)
        ImageViewCompat.setImageTintList(view.findViewById<ImageView>(R.id.ic_rename), tint)
        ImageViewCompat.setImageTintList(view.findViewById<ImageView>(R.id.ic_enjoyment_rating), tint)
        ImageViewCompat.setImageTintList(view.findViewById<ImageView>(R.id.ic_opinion_note), tint)

        val density = ctx.resources.displayMetrics.density
        val popup = PopupWindow(
            view,
            (236 * density).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true,
        )
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.elevation = 20f
        popup.animationStyle = R.style.PopupMenuAnim

        view.findViewById<View>(R.id.row_rename).apply {
            visibility = if (showRename) View.VISIBLE else View.GONE
            if (showRename) setOnClickListener { popup.dismiss(); onRename() }
        }
        view.findViewById<View>(R.id.row_enjoyment_rating).apply {
            visibility = if (showEnjoymentRating) View.VISIBLE else View.GONE
            if (showEnjoymentRating) {
                setOnClickListener { popup.dismiss(); onEnjoymentRating() }
            }
        }
        view.findViewById<View>(R.id.row_opinion_note).apply {
            visibility = if (showOpinionNote) View.VISIBLE else View.GONE
            if (showOpinionNote) setOnClickListener { popup.dismiss(); onOpinionNote() }
        }
        view.findViewById<View>(R.id.row_delete).setOnClickListener {
            popup.dismiss()
            onDelete()
        }

        popup.showAsDropDown(anchor, 0, (6 * density).toInt(), Gravity.START)
    }
}
