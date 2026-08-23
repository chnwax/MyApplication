package com.example.animelist

import android.graphics.RenderEffect
import android.graphics.Shader
import android.widget.ImageView
import coil.load
import coil.size.Scale
import java.io.File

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
        view.load(source) {
            size(DECODE_PX, DECODE_PX)
            scale(Scale.FILL)
            crossfade(400)
            listener(onSuccess = { _, _ ->
                view.animate().alpha(VISIBLE_ALPHA).setDuration(400).start()
            })
        }
    }
}
