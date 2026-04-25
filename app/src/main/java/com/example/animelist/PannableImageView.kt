package com.example.animelist

import android.content.Context
import android.graphics.Matrix
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageView

/**
 * ImageView that displays its image like centerCrop (fills the view)
 * but lets you set a normalized focal point (cropCx, cropCy) in [0..1]
 * that controls which part of the image is shown.
 *
 * Performance fixes:
 * - setFrame() is called on EVERY scroll frame for every visible item.
 *   We guard it so applyMatrix() only runs when dimensions actually change.
 * - applyMatrix() no longer calls invalidate() explicitly — imageMatrix
 *   setter already schedules a redraw internally.
 * - Reusable Matrix instance avoids allocation on every applyMatrix() call.
 */
class PannableImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : AppCompatImageView(context, attrs) {

    var cropCx: Float = 0.5f
        set(value) {
            field = value.coerceIn(0f, 1f)
            if (!batchingCropFocus) applyMatrix()
        }

    var cropCy: Float = 0.5f
        set(value) {
            field = value.coerceIn(0f, 1f)
            if (!batchingCropFocus) applyMatrix()
        }

    /**
     * Ustawia oba offsety naraz i wywołuje applyMatrix() tylko raz.
     * Użyj zamiast dwóch oddzielnych przypisań cropCx/cropCy — o połowę mniej
     * przeliczeń macierzy na każde bindowanie ViewHoldera.
     */
    private var batchingCropFocus = false

    fun setCropFocus(cx: Float, cy: Float) {
        batchingCropFocus = true
        cropCx = cx
        cropCy = cy
        batchingCropFocus = false
        applyMatrix()
    }

    // Guard: skip applyMatrix() in setFrame() when size hasn't changed.
    // During scroll, setFrame() fires every frame even though w/h stay constant.
    private var lastW = -1
    private var lastH = -1

    // Reuse a single Matrix object instead of allocating one per applyMatrix() call.
    private val reusableMatrix = Matrix()

    init {
        scaleType = ScaleType.MATRIX
    }

    override fun setScaleType(scaleType: ScaleType?) {
        // Force MATRIX regardless of what Coil or other libraries try to set
        super.setScaleType(ScaleType.MATRIX)
    }

    override fun setImageDrawable(drawable: Drawable?) {
        // Identity guard: during scroll the BackdropCache returns the same Drawable
        // instance for the same item. Re-applying it would trigger applyMatrix() and
        // invalidate() for nothing. Early return keeps the visual identical.
        if (drawable === this.drawable) return
        super.setImageDrawable(drawable)
        if (scaleType != ScaleType.MATRIX) super.setScaleType(ScaleType.MATRIX)
        applyMatrix()
        // doOnLayout { applyMatrix() } removed — onSizeChanged() and setFrame() already
        // re-run applyMatrix() once the view is laid out; calling it here again was
        // purely redundant (2 extra matrix passes per bind with no visual effect).
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        lastW = w
        lastH = h
        applyMatrix()
    }

    override fun setFrame(l: Int, t: Int, r: Int, b: Int): Boolean {
        val changed = super.setFrame(l, t, r, b)
        val w = r - l
        val h = b - t
        // Only recompute matrix if dimensions actually changed.
        // During scrolling this check filters out the vast majority of calls.
        if (w != lastW || h != lastH) {
            lastW = w
            lastH = h
            applyMatrix()
        }
        return changed
    }

    fun applyMatrix() {
        val d = drawable ?: return
        val vw = width.toFloat()
        val vh = height.toFloat()

        if (vw <= 0f || vh <= 0f) return

        val iw = d.intrinsicWidth.toFloat()
        val ih = d.intrinsicHeight.toFloat()
        if (iw <= 0f || ih <= 0f) return

        val fillScale = maxOf(vw / iw, vh / ih)
        val sw = iw * fillScale
        val sh = ih * fillScale

        var tx = vw / 2f - cropCx * sw
        var ty = vh / 2f - cropCy * sh

        tx = tx.coerceIn(minOf(vw - sw, 0f), maxOf(vw - sw, 0f))
        ty = ty.coerceIn(minOf(vh - sh, 0f), maxOf(vh - sh, 0f))

        reusableMatrix.setScale(fillScale, fillScale)
        reusableMatrix.postTranslate(tx, ty)

        // imageMatrix setter internally calls invalidate() — no need to call it again.
        imageMatrix = reusableMatrix
    }
}
