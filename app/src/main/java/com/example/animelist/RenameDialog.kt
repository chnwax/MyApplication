package com.example.animelist

import android.content.Context
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout

/**
 * "Zmień nazwę" in the shared dialog card (badge + eyebrow + title + outlined field). It used to be
 * a bare EditText with hard-coded pixel padding inside a stock AlertDialog — the one dialog in the
 * app that ignored the design system and the tab's motyw.
 */
object RenameDialog {

    /** [onSave] receives the trimmed new title; it is not called for an empty or unchanged one. */
    fun show(themed: Context, currentTitle: String, onSave: (String) -> Unit): AlertDialog {
        val view = LayoutInflater.from(themed).inflate(R.layout.dialog_rename, null)
        val til = view.findViewById<TextInputLayout>(R.id.tilRename)
        val et  = view.findViewById<EditText>(R.id.etRename)
        view.findViewById<TextView>(R.id.tvRenameCurrent).text = currentTitle
        et.setText(currentTitle)
        et.selectAll()

        val dialog = MaterialAlertDialogBuilder(themed)
            .setView(view)
            .setPositiveButton(R.string.action_zapisz, null)   // wired below: empty input stays open
            .setNegativeButton(R.string.action_anuluj, null)
            .create()
        ListOptionsPopup.applyBorderedBackground(dialog, themed)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)

        fun submit() {
            val newTitle = et.text?.toString()?.trim().orEmpty()
            when {
                newTitle.isEmpty()        -> til.error = themed.getString(R.string.msg_nazwa_pusta)
                newTitle == currentTitle  -> dialog.dismiss()
                else                      -> { onSave(newTitle); dialog.dismiss() }
            }
        }

        et.doAfterTextChanged { til.error = null }
        et.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_UP
            if (actionId == EditorInfo.IME_ACTION_DONE || enter) { submit(); true } else false
        }

        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener { submit() }
        et.requestFocus()
        return dialog
    }
}
