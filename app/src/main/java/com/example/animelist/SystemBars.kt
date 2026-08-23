package com.example.animelist

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams

/**
 * Helpers for drawing the app underneath the status and navigation bars.
 *
 * The window is edge-to-edge and both system bars are transparent, so the blurred [AmbientBackdrop]
 * artwork and the list cards scroll behind them. Content is kept clear of the bars with padding
 * instead of window insets, which is what lets the artwork show through up top rather than the flat
 * band the status bar used to be.
 */
object SystemBars {

    /** Height of the status bar, in px, or 0 before the first inset pass. */
    fun statusTop(view: View): Int =
        ViewCompat.getRootWindowInsets(view)
            ?.getInsets(WindowInsetsCompat.Type.systemBars())?.top ?: 0

    /**
     * Pads [view] down by the status bar height, preserving whatever padding it already had.
     * Insets are re-read on every pass because the bar height changes with rotation and with
     * display cutout mode.
     */
    fun padTop(view: View) {
        val basePadding = view.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePaddingRelativeTop(basePadding + bars.top)
            insets
        }
        // Seeded from the root insets the moment the view attaches, instead of waiting for the
        // listener above. The listener fires a frame or two later, and a list whose rows are
        // already laid out does not move when its padding grows: LinearLayoutManager anchors a
        // relayout to the current top of the first child, not to the padding edge. So a padding
        // that lands late reads as a list that opens scrolled — header tucked under the status
        // bar — and which list it hits depends only on which one's data arrived first.
        view.requestApplyInsetsWhenAttached { v -> v.updatePaddingRelativeTop(basePadding + statusTop(v)) }
    }

    /** Same as [padTop] but also keeps the bottom clear of the gesture bar. */
    fun padTopAndBottom(view: View) {
        val baseTop = view.paddingTop
        val baseBottom = view.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(v.paddingLeft, baseTop + bars.top, v.paddingRight, baseBottom + bars.bottom)
            insets
        }
        view.requestApplyInsetsWhenAttached()
    }

    /** Grows [view]'s bottom margin by the navigation bar height on top of [baseMarginPx]. */
    fun marginBottom(view: View, baseMarginPx: Int) {
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updateLayoutParams<android.view.ViewGroup.MarginLayoutParams> {
                bottomMargin = baseMarginPx + bars.bottom
            }
            insets
        }
        view.requestApplyInsetsWhenAttached()
    }

    /** Grows [view]'s height by the navigation bar height on top of [baseHeightPx]. */
    fun heightPlusNav(view: View, baseHeightPx: Int) {
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updateLayoutParams { height = baseHeightPx + bars.bottom }
            insets
        }
        view.requestApplyInsetsWhenAttached()
    }

    /**
     * Sizes [scrim] to the status bar and fills it with a fade from [color] to transparent, so the
     * clock and icons stay readable over bright artwork without turning the strip back into a solid
     * block. Passing a per-tab colour keeps the top in the same key as the rest of the screen.
     */
    fun tintTopScrim(scrim: View, color: Int) {
        val top = Color.argb(
            (0.82f * 255).toInt(), Color.red(color), Color.green(color), Color.blue(color)
        )
        val mid = Color.argb(
            (0.45f * 255).toInt(), Color.red(color), Color.green(color), Color.blue(color)
        )
        scrim.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(top, mid, Color.TRANSPARENT)
        )
    }

    /**
     * Flat fill instead of [tintTopScrim]'s fade. The fade exists to let artwork show through the
     * status bar on the list screens; the settings and AI screens have no artwork, just a solid
     * background, and there a fade only paints a lighter band across the top that does not match
     * the page under it. Pass the page's own background colour and the strip disappears.
     */
    fun solidTopScrim(scrim: View, color: Int) {
        scrim.background = null
        scrim.setBackgroundColor(color)
    }

    /**
     * The scrim reaches past the status bar so the fade has room to disappear gradually; a strip
     * exactly one status bar tall ends in a visible hard edge.
     */
    fun sizeTopScrim(scrim: View, extraPx: Int) {
        ViewCompat.setOnApplyWindowInsetsListener(scrim) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updateLayoutParams { height = bars.top + extraPx }
            insets
        }
        scrim.requestApplyInsetsWhenAttached()
    }

    private fun View.updatePaddingRelativeTop(top: Int) =
        setPadding(paddingLeft, top, paddingRight, paddingBottom)

    /**
     * A view that is not attached yet never receives an inset pass, so the listener would sit idle
     * until something else triggered one.
     *
     * [seed] runs the instant the view is attached, one frame before the requested pass arrives.
     * Callers that must not be caught mid-layout by a late inset use it to read the root insets
     * directly; the rest leave it at the no-op default.
     */
    private fun View.requestApplyInsetsWhenAttached(seed: (View) -> Unit = {}) {
        if (isAttachedToWindow) {
            seed(this)
            ViewCompat.requestApplyInsets(this)
        } else {
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    seed(v)
                    ViewCompat.requestApplyInsets(v)
                }
                override fun onViewDetachedFromWindow(v: View) = Unit
            })
        }
    }
}
