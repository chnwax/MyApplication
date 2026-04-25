package com.example.animelist

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * Overlay drawn on top of a regular ImageView (scaleType=fitCenter).
 *
 * Shows the FULL image (letterboxed). A draggable yellow rectangle
 * represents exactly what the tier-list card (150dp tall, full-width)
 * will display. Dragging the rectangle updates cropCx/cropCy.
 *
 * Setup:
 *   1. setImageSize(intrinsicW, intrinsicH) — after image loads
 *   2. setCardHeight(pixels)               — call once after layout
 *   3. setPosition(cx, cy)                 — restore saved crop
 *   4. onPositionChanged callback          — live updates
 */
class CropOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    // ── Public state ──────────────────────────────────────────────────────────

    var cropCx: Float = 0.5f; private set
    var cropCy: Float = 0.5f; private set
    var onPositionChanged: ((Float, Float) -> Unit)? = null

    // ── Config ────────────────────────────────────────────────────────────────

    // Card height in screen pixels (set from SettingsFragment after layout)
    var cardHeightPx: Float = 0f
        set(value) { field = value; recompute() }

    // Kept for source-compat with old callers that set cropAspect
    @Suppress("UNUSED_PARAMETER")
    var cropAspect: Float
        get() = if (cardHeightPx > 0f && width > 0) width.toFloat() / cardHeightPx else 360f / 150f
        set(_) {} // ignored — we derive aspect from cardHeightPx + view width

    // ── Geometry ──────────────────────────────────────────────────────────────

    private var imgW = 0; private var imgH = 0

    // Where the image is rendered inside this view (fitCenter letterboxing)
    private val imgRect = RectF()

    // The draggable crop rectangle (subset of imgRect, card-aspect-ratio shaped)
    private val cropRect = RectF()

    // ── Paints ────────────────────────────────────────────────────────────────

    private val overlayPaint = Paint().apply {
        color = 0xCC000000.toInt(); style = Paint.Style.FILL
    }
    private val borderPaint = Paint().apply {
        color = 0xFFFFD600.toInt(); style = Paint.Style.STROKE
        strokeWidth = 5f; isAntiAlias = true
    }
    private val gridPaint = Paint().apply {
        color = 0x55FFD600.toInt(); style = Paint.Style.STROKE; strokeWidth = 1.5f
    }
    private val cornerPaint = Paint().apply {
        color = 0xFFFFD600.toInt(); style = Paint.Style.STROKE
        strokeWidth = 10f; strokeCap = Paint.Cap.ROUND; isAntiAlias = true
    }
    private val labelPaint = Paint().apply {
        color = 0xFFFFD600.toInt(); textSize = 26f; isAntiAlias = true
        typeface = Typeface.DEFAULT_BOLD
    }

    // ── Touch ─────────────────────────────────────────────────────────────────

    private var touchStartX = 0f; private var touchStartY = 0f
    private var cropRectStartLeft = 0f; private var cropRectStartTop = 0f

    // ── Public API ────────────────────────────────────────────────────────────

    fun setImageSize(intrinsicW: Int, intrinsicH: Int) {
        imgW = intrinsicW; imgH = intrinsicH
        recompute()
    }

    fun setPosition(cx: Float, cy: Float) {
        cropCx = cx.coerceIn(0f, 1f)
        cropCy = cy.coerceIn(0f, 1f)
        updateCropRectFromCxCy()
        invalidate()
    }

    // ── Layout ────────────────────────────────────────────────────────────────

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recompute()
    }

    private fun recompute() {
        computeImgRect()
        computeCropRect()
        invalidate()
    }

    /**
     * Compute where the image is rendered inside this view using fitCenter math —
     * same as ImageView(scaleType=fitCenter): image fits entirely, letterboxed.
     */
    private fun computeImgRect() {
        if (imgW <= 0 || imgH <= 0 || width <= 0 || height <= 0) return
        val vw = width.toFloat(); val vh = height.toFloat()
        val scale = minOf(vw / imgW, vh / imgH)          // fitCenter
        val dw = imgW * scale; val dh = imgH * scale
        imgRect.set((vw - dw) / 2f, (vh - dh) / 2f,
                    (vw + dw) / 2f, (vh + dh) / 2f)
    }

    /**
     * Compute the crop box from current cropCx/cropCy.
     *
     * Box size = card aspect ratio (viewWidth × cardHeightPx), scaled to fit in imgRect.
     * - If card aspect ≤ image aspect: box is full-height, partial-width
     * - If card aspect > image aspect: box is full-width, partial-height (common for landscape images)
     */
    private fun computeCropRect() {
        if (imgRect.isEmpty) return
        val iw = imgRect.width(); val ih = imgRect.height()

        // Use actual view width as card width (both are match_parent)
        val cardH = if (cardHeightPx > 0f) cardHeightPx else ih * 0.75f
        val cardW = width.toFloat()

        // Scale the card box to fit inside imgRect, preserving card aspect
        val cardAspect = cardW / cardH          // e.g. 360dp / 150dp = 2.4
        var boxW = iw                           // start: fill imgRect width
        var boxH = boxW / cardAspect
        if (boxH > ih) {                        // won't fit → constrain by height instead
            boxH = ih
            boxW = boxH * cardAspect
        }

        // Centre of crop in imgRect coords
        val cx = imgRect.left + cropCx * iw
        val cy = imgRect.top  + cropCy * ih

        // Clamp so box stays within imgRect
        val left = (cx - boxW / 2f)
            .coerceIn(imgRect.left, (imgRect.right  - boxW).coerceAtLeast(imgRect.left))
        val top  = (cy - boxH / 2f)
            .coerceIn(imgRect.top,  (imgRect.bottom - boxH).coerceAtLeast(imgRect.top))

        cropRect.set(left, top, left + boxW, top + boxH)
    }

    /** Update cropCx/cropCy from the current cropRect position. */
    private fun updateCxCyFromCropRect() {
        val iw = imgRect.width(); val ih = imgRect.height()
        if (iw <= 0f || ih <= 0f) return
        cropCx = ((cropRect.centerX() - imgRect.left) / iw).coerceIn(0f, 1f)
        cropCy = ((cropRect.centerY() - imgRect.top)  / ih).coerceIn(0f, 1f)
    }

    /** Move cropRect to match current cropCx/cropCy (inverse of above). */
    private fun updateCropRectFromCxCy() {
        computeCropRect()
    }

    // ── Drawing ───────────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        if (imgRect.isEmpty || cropRect.isEmpty) return

        // Dark overlay: four rectangles around the crop box, clipped to imgRect
        val l = imgRect.left; val t = imgRect.top; val r = imgRect.right; val b = imgRect.bottom
        val cl = cropRect.left; val ct = cropRect.top; val cr = cropRect.right; val cb = cropRect.bottom
        canvas.drawRect(l,  t,  r,  ct, overlayPaint)   // top strip
        canvas.drawRect(l,  cb, r,  b,  overlayPaint)   // bottom strip
        canvas.drawRect(l,  ct, cl, cb, overlayPaint)   // left strip
        canvas.drawRect(cr, ct, r,  cb, overlayPaint)   // right strip

        // Rule-of-thirds grid
        val w3 = cropRect.width() / 3f; val h3 = cropRect.height() / 3f
        for (i in 1..2) {
            canvas.drawLine(cl + w3*i, ct, cl + w3*i, cb, gridPaint)
            canvas.drawLine(cl, ct + h3*i, cr, ct + h3*i, gridPaint)
        }

        // Yellow crop border
        canvas.drawRect(cropRect, borderPaint)

        // Corner handles
        val cs = 36f
        canvas.apply {
            drawLine(cl, ct+cs, cl, ct, cornerPaint); drawLine(cl, ct, cl+cs, ct, cornerPaint)
            drawLine(cr-cs, ct, cr, ct, cornerPaint); drawLine(cr, ct, cr, ct+cs, cornerPaint)
            drawLine(cl, cb-cs, cl, cb, cornerPaint); drawLine(cl, cb, cl+cs, cb, cornerPaint)
            drawLine(cr-cs, cb, cr, cb, cornerPaint); drawLine(cr, cb, cr, cb-cs, cornerPaint)
        }

        // Label
        val label = "WIDOCZNY OBSZAR"
        canvas.drawText(label,
            cropRect.centerX() - labelPaint.measureText(label) / 2f,
            cropRect.top + 30f, labelPaint)
    }

    // ── Touch: drag the crop rectangle ───────────────────────────────────────

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                touchStartX = event.x; touchStartY = event.y
                cropRectStartLeft = cropRect.left; cropRectStartTop = cropRect.top
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - touchStartX
                val dy = event.y - touchStartY
                val bw = cropRect.width(); val bh = cropRect.height()

                val newLeft = (cropRectStartLeft + dx)
                    .coerceIn(imgRect.left, (imgRect.right  - bw).coerceAtLeast(imgRect.left))
                val newTop  = (cropRectStartTop  + dy)
                    .coerceIn(imgRect.top,  (imgRect.bottom - bh).coerceAtLeast(imgRect.top))

                cropRect.set(newLeft, newTop, newLeft + bw, newTop + bh)
                updateCxCyFromCropRect()
                onPositionChanged?.invoke(cropCx, cropCy)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
