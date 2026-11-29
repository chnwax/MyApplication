package com.example.animelist

import android.content.ContextWrapper
import android.view.View
import com.google.android.material.snackbar.Snackbar

/** The single "Usunięto … / Cofnij" snackbar used by every list. */
object UndoSnackbar {
    fun show(view: View, message: String, onUndo: () -> Unit) {
        val bar = Snackbar.make(view, message, Snackbar.LENGTH_LONG)
            .setDuration(5000)
            .setAction("Cofnij") { onUndo() }
        // The snackbar lands at the bottom of the window, which is exactly where the floating tab
        // pill sits, so "Cofnij" was drawn on top of the tabs. Anchor it above the pill instead.
        view.findMainActivity()?.bottomChromeAnchor()?.let { bar.anchorView = it }
        bar.show()
    }

    /** List views are inflated through per-tab ContextThemeWrappers, so unwrap to the activity. */
    private fun View.findMainActivity(): MainActivity? {
        var ctx = context
        while (ctx is ContextWrapper) {
            if (ctx is MainActivity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }
}
