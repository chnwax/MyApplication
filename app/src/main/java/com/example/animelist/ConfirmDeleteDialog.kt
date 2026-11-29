package com.example.animelist

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Delete confirmation in the app's own card grammar rather than a stock title+message AlertDialog.
 *
 * Used only for tier separators, which have no undo (they were confirmed before the redesign too).
 * Anime rows are deleted immediately with a "Cofnij" snackbar — see [UndoSnackbar]; the user
 * explicitly rejected a confirmation step there.
 */
object ConfirmDeleteDialog {

    fun show(
        context: Context,
        itemTitle: String,
        eyebrow: String? = null,
        title: String? = null,
        confirmLabel: Int = R.string.menu_usun,
        /** Null hides the footnote — only the anime lists offer an undo Snackbar afterwards. */
        noteRes: Int? = R.string.msg_usuniecie_cofniesz,
        onConfirm: () -> Unit,
    ): AlertDialog {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_confirm_delete, null)
        view.findViewById<TextView>(R.id.tvItemTitle).text = itemTitle
        eyebrow?.let { view.findViewById<TextView>(R.id.tvEyebrow).text = it }
        title?.let { view.findViewById<TextView>(R.id.tvConfirmTitle).text = it }
        view.findViewById<TextView>(R.id.tvConfirmNote).apply {
            if (noteRes == null) visibility = View.GONE else setText(noteRes)
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setView(view)
            .setPositiveButton(confirmLabel) { _, _ -> onConfirm() }
            .setNegativeButton(R.string.action_anuluj, null)
            .create()
        ListOptionsPopup.applyBorderedBackground(dialog, context)
        dialog.show()
        // The theme paints both buttons with the tab accent; the destructive one has to opt out.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            ?.setTextColor(ContextCompat.getColor(context, R.color.col_delete))
        return dialog
    }
}
