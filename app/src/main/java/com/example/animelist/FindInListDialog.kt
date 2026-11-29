package com.example.animelist

import android.content.Context
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout

/** True when any of the row's titles (display, English, Japanese/romaji) contains [query]. */
fun AnimeItem.matchesQuery(query: String): Boolean =
    title.contains(query, ignoreCase = true) ||
        titleEn?.contains(query, ignoreCase = true) == true ||
        titleJp?.contains(query, ignoreCase = true) == true

/**
 * "Szukaj na liście" for every list. One implementation, because the two copies had drifted:
 * neither handled the keyboard's search key (the field asks for `actionSearch`, so the key showed
 * a magnifier and did nothing), only one opened the keyboard, and a miss closed the dialog and
 * threw the typed query away.
 */
object FindInListDialog {

    /**
     * @param find scrolls to the first match and returns true, or returns false on a miss — the
     *   dialog then stays open with an inline error so the query can be corrected.
     */
    fun show(themed: Context, find: (query: String) -> Boolean): AlertDialog {
        val view = LayoutInflater.from(themed).inflate(R.layout.dialog_find_anime, null)
        val til = view.findViewById<TextInputLayout>(R.id.tilFind)
        val et  = view.findViewById<EditText>(R.id.etFind)

        val dialog = MaterialAlertDialogBuilder(themed)
            .setView(view)
            .setPositiveButton("Szukaj", null)   // wired below so a miss does not dismiss
            .setNegativeButton("Anuluj", null)
            .create()
        ListOptionsPopup.applyBorderedBackground(dialog, themed)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)

        fun submit() {
            val query = et.text?.toString()?.trim().orEmpty()
            if (query.isEmpty()) return
            if (find(query)) dialog.dismiss() else til.error = "Nie znaleziono: $query"
        }

        et.doAfterTextChanged { til.error = null }
        et.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_UP
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) { submit(); true } else false
        }

        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener { submit() }
        et.requestFocus()
        return dialog
    }
}
