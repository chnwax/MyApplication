package com.example.animelist

import android.graphics.Bitmap
import android.graphics.RenderEffect
import android.graphics.Shader
import android.widget.ImageView
import coil.drawable.CrossfadeDrawable
import coil.load
import coil.request.ImageResult
import coil.request.SuccessResult
import coil.size.Scale
import coil.size.Size
import coil.transform.Transformation
import coil.transition.Transition
import coil.transition.TransitionTarget
import java.io.File
import kotlin.math.roundToInt

/**
 * Full-bleed blurred artwork behind a list, so the translucent cards have something to be
 * translucent *over*.
 *
 * Uses View.setRenderEffect (HWUI/Skia) rather than WindowManager.blurBehindRadius: window blur is
 * SurfaceFlinger-backed and silently no-ops wherever ro.surface_flinger.supports_background_blur is
 * 0 — which is the case on this project's target device. RenderEffect always renders.
 */
object AmbientBackdrop {

    /**
     * The source is decoded tiny and then stretched over the whole screen, so one source pixel row
     * covers ~23 screen pixels. At a small radius that turns any horizontal feature in the artwork
     * (a horizon, a character's shoulders) into a banded streak with a visible edge running straight
     * across the cards. The radius has to be large enough to smear across several *source* rows.
     */
    private const val BLUR_DP = 80f

    /** The bitmap gets blurred to mush anyway, so decoding it tiny keeps the effect near-free. */
    private const val DECODE_PX = 160

    private const val VISIBLE_ALPHA = 0.55f

    /** Slow on purpose: the backdrop is ambient, a quick swap reads as a flash behind the cards. */
    private const val CROSSFADE_MS = 700

    fun install(view: ImageView) {
        val r = BLUR_DP * view.resources.displayMetrics.density
        view.setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP))
        // Overscale so the blur's clamped edges stay off-screen instead of forming a visible seam.
        view.scaleX = 1.35f
        view.scaleY = 1.35f
        view.alpha = 0f
    }

    fun show(view: ImageView, item: AnimeItem?) {
        val source: Any? = item?.localImagePath?.takeIf { File(it).exists() }?.let { File(it) }
            ?: item?.backdropUrl
        if (source == null) {
            view.setTag(R.id.ambient_source_tag, null)
            view.animate().alpha(0f).setDuration(250).start()
            return
        }
        if (view.getTag(R.id.ambient_source_tag) == source.toString()) return
        view.setTag(R.id.ambient_source_tag, source.toString())
        // Coil clears the view to the placeholder when a request starts, and the default
        // placeholder is nothing: the backdrop went black and the next artwork faded in from
        // black. Keeping the current image as placeholder/error lets the new one fade in over it.
        val current = view.drawable
        view.load(source) {
            size(DECODE_PX, DECODE_PX)
            scale(Scale.FILL)
            placeholder(current)
            error(current)
            transformations(AspectCrop(screenAspect(view)))
            transitionFactory(OverlayCrossfade)
            listener(onSuccess = { _, _ ->
                view.animate().alpha(VISIBLE_ALPHA).setDuration(400).start()
            })
        }
    }

    private fun screenAspect(view: ImageView): Float {
        val w = view.width.takeIf { it > 0 } ?: view.resources.displayMetrics.widthPixels
        val h = view.height.takeIf { it > 0 } ?: view.resources.displayMetrics.heightPixels
        return w.toFloat() / h.coerceAtLeast(1)
    }

    /**
     * Fades the new artwork in *over* the old one instead of the stock crossfade, which also fades
     * the old one out — the two half-transparent layers let the black behind show through mid-way.
     * Runs for memory-cache hits too; the stock transition skips those and swaps in one frame.
     */
    private object OverlayCrossfade : Transition.Factory {
        override fun create(target: TransitionTarget, result: ImageResult): Transition =
            if (result is SuccessResult) {
                Transition {
                    target.onSuccess(
                        CrossfadeDrawable(
                            start = target.drawable,
                            end = result.drawable,
                            scale = Scale.FILL,
                            durationMillis = CROSSFADE_MS,
                            fadeStart = false,
                        )
                    )
                }
            } else {
                Transition.Factory.NONE.create(target, result)
            }
    }

    /**
     * Crops every artwork to the screen's aspect ratio before it reaches the view. Covers come in
     * all shapes, and two layers of different shape inside one crossfade are sized against each
     * other, so the backdrop visibly re-zoomed the moment a crossfade ended.
     */
    private class AspectCrop(private val aspect: Float) : Transformation {
        override val cacheKey = "ambient_aspect_${(aspect * 1000).roundToInt()}"

        override suspend fun transform(input: Bitmap, size: Size): Bitmap {
            val w = input.width
            val h = input.height
            val cropW: Int
            val cropH: Int
            if (w.toFloat() / h > aspect) {
                cropW = (h * aspect).roundToInt().coerceIn(1, w)
                cropH = h
            } else {
                cropW = w
                cropH = (w / aspect).roundToInt().coerceIn(1, h)
            }
            if (cropW == w && cropH == h) return input
            return Bitmap.createBitmap(input, (w - cropW) / 2, (h - cropH) / 2, cropW, cropH)
        }
    }
}
