package com.example.animelist

import android.content.ContextWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.TextView
import com.google.android.material.snackbar.BaseTransientBottomBar
import com.google.android.material.snackbar.Snackbar

/**
 * The single "Usunięto … / Cofnij" snackbar used by every list.
 *
 * Behaviour is the stock Snackbar's (queueing, timeout, accessibility-extended timeout, dismiss on
 * a new delete); only its look is replaced with [R.layout.snackbar_undo]. The layout is inflated
 * from the list's own view, which carries the tab's theme, so the accent follows that tab's motyw.
 */
object UndoSnackbar {

    private const val DURATION_MS = 5000

    fun show(view: View, title: String, onUndo: () -> Unit) {
        val bar = Snackbar.make(view, title, Snackbar.LENGTH_LONG)
            .setDuration(DURATION_MS)
            // The stock action is hidden below, but setting it keeps Snackbar's longer
            // accessibility timeout for bars that carry an action.
            .setAction(R.string.action_cofnij) { onUndo() }

        val host = bar.view as ViewGroup
        host.background = null
        host.elevation = 0f
        host.setPadding(0, 0, 0, 0)
        host.clipChildren = false
        for (i in 0 until host.childCount) host.getChildAt(i).visibility = View.GONE

        val content = LayoutInflater.from(view.context).inflate(R.layout.snackbar_undo, host, false)
        content.findViewById<TextView>(R.id.tvUndoTitle).text = title
        content.findViewById<View>(R.id.btnUndo).setOnClickListener {
            onUndo()
            bar.dismiss()
        }
        host.addView(content)

        val timer = content.findViewById<View>(R.id.vUndoTimer)
        timer.pivotX = 0f
        bar.addCallback(object : BaseTransientBottomBar.BaseCallback<Snackbar>() {
            override fun onShown(transientBottomBar: Snackbar) {
                // bar.duration already includes the accessibility extension, so the line runs
                // out exactly when the bar goes away.
                timer.animate()
                    .scaleX(0f)
                    .setDuration(transientBottomBar.duration.toLong())
                    .setInterpolator(LinearInterpolator())
                    .start()
            }
        })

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
