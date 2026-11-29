package com.example.animelist

import com.google.android.material.card.MaterialCardView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView

/**
 * ItemTouchHelper callback supporting:
 *  - Drag UP / DOWN to reorder
 *  - Swipe LEFT to delete (optional)
 *
 * [longPressDrag] must stay false on any list whose rows also handle long-press
 * themselves — otherwise ItemTouchHelper starts a drag at the same moment the
 * row's OnLongClickListener opens its menu, and both gestures run at once.
 */
class DragDropCallback(
    private val isRomance: Boolean = false,
    private val enableSwipeDelete: Boolean = true,
    private val longPressDrag: Boolean = true
) : ItemTouchHelper.SimpleCallback(
    ItemTouchHelper.UP or ItemTouchHelper.DOWN,
    if (enableSwipeDelete) ItemTouchHelper.LEFT else 0
) {
    private var activeAdapter: DragDropAdapter? = null
    private var restingElevation = 0f

    override fun onMove(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        target: RecyclerView.ViewHolder
    ): Boolean {
        val adapter1 = viewHolder.bindingAdapter as? DragDropAdapter ?: return false
        val adapter2 = target.bindingAdapter as? DragDropAdapter ?: return false
        if (adapter1 != adapter2) return false
        adapter1.onItemMove(viewHolder.bindingAdapterPosition, target.bindingAdapterPosition)
        return true
    }

    override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
        val adapter = viewHolder.bindingAdapter as? DragDropAdapter ?: return
        // A swipe only *proposes* a delete — the list asks for confirmation first. ItemTouchHelper
        // parks the dismissed view off-screen and only resets its translation once the row is
        // detached, so on a cancelled delete the row would stay invisible until the list is rebuilt.
        val v = viewHolder.itemView
        v.post { v.translationX = 0f; v.translationY = 0f }
        adapter.onItemSwiped(viewHolder.bindingAdapterPosition)
    }

    override fun isLongPressDragEnabled() = longPressDrag
    override fun isItemViewSwipeEnabled() = enableSwipeDelete

    override fun getDragDirs(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder): Int =
        if (viewHolder is NonDraggable || viewHolder.bindingAdapter !is DragDropAdapter) 0
        else ItemTouchHelper.UP or ItemTouchHelper.DOWN

    /**
     * Only list rows swipe. The header (title + all the buttons) sits in the same RecyclerView
     * through ConcatAdapter, and without this a sideways swipe on the watchlist/readlist flung the
     * whole header off screen — onSwiped then found no DragDropAdapter and left it gone.
     */
    override fun getSwipeDirs(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder): Int =
        if (viewHolder is NonDraggable || viewHolder.bindingAdapter !is DragDropAdapter) 0
        else super.getSwipeDirs(recyclerView, viewHolder)

    override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
        super.onSelectedChanged(viewHolder, actionState)
        // Hero rows rest higher than normal rows, so remember what this one had
        // instead of flattening everything back to a single value in clearView().
        if (actionState != ItemTouchHelper.ACTION_STATE_IDLE) {
            (viewHolder?.itemView as? MaterialCardView)?.let { restingElevation = it.cardElevation }
        }
        when (actionState) {
            ItemTouchHelper.ACTION_STATE_DRAG -> {
                activeAdapter = viewHolder?.bindingAdapter as? DragDropAdapter
                activeAdapter?.onDragStarted(viewHolder!!.bindingAdapterPosition)

                viewHolder?.itemView?.let { v ->
                    v.animate().scaleX(1.04f).scaleY(1.04f).setDuration(150).start()
                    if (v is MaterialCardView) {
                        if (isRomance) {
                            // Jaśniejszy róż podczas przeciągania
                            v.setCardBackgroundColor(android.graphics.Color.parseColor("#44FFB7C5"))
                        } else {
                            v.setCardBackgroundColor(android.graphics.Color.argb(42, 255, 255, 255))
                        }
                        v.strokeColor = ThemeManager.primaryColor(v.context)
                        v.strokeWidth = (2 * v.context.resources.displayMetrics.density).toInt()
                        // A row that rests flat is a glass row, and a translucent card must not be
                        // raised — see CardDepth. Lifting it here would paint the same shadow-ring
                        // artifact through the card, only four times wider. Its lift is carried by
                        // the scale and the stroke instead.
                        if (restingElevation > 0f) v.setCardElevationDp(CardDepth.DRAGGING_DP)
                    }
                    v.alpha = 0.95f
                }
            }
            ItemTouchHelper.ACTION_STATE_IDLE -> {
                activeAdapter?.onDragComplete()
                activeAdapter = null
            }
        }
    }

    override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
        super.clearView(recyclerView, viewHolder)
        viewHolder.itemView.let { v ->
            v.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
            if (v is MaterialCardView) {
                if (isRomance) {
                    v.setCardBackgroundColor(ContextCompat.getColor(v.context, R.color.glass_romance_card))
                    v.strokeColor = ContextCompat.getColor(v.context, R.color.glass_romance_stroke)
                } else {
                    v.setCardBackgroundColor(ThemeManager.glassCardColor(v.context))
                    v.strokeColor = GLASS_STROKE_COLOR
                }
                v.strokeWidth = (1 * v.context.resources.displayMetrics.density).toInt()
                v.cardElevation = restingElevation
            }
            v.alpha = 1f
        }
    }

    companion object {
        private val GLASS_STROKE_COLOR = android.graphics.Color.parseColor("#33FFFFFF")
    }
}

/**
 * MaterialCardView.cardElevation is in raw pixels, so every value here is converted at the call site.
 *
 * [GLASS_DP] is zero and has to stay zero. A translucent card cannot cast a shadow. HWUI assumes
 * every shadow caster is an opaque occluder, so it culls the shadow only across the outline's
 * inner rect — the rounded rect inset by its own corner radius, nudged down by the spot light —
 * and paints the leftover ring *underneath* the card. Every colorGlassCard is #7A…, i.e. 48%
 * alpha, so that ring shows straight through as a hard-edged dark frame hugging the inside of the
 * row. The eye reads the un-shadowed middle as a lighter rectangle floating inside the card, which
 * is exactly the artifact this used to produce at 2dp.
 *
 * Glass rows get their depth from the hairline stroke and the top shimmer instead. Only the hero
 * card is raised, and only because it is filled with an opaque colour behind an opaque backdrop.
 */
object CardDepth {
    const val GLASS_DP    = 0f
    const val HERO_DP     = 6f
    const val DRAGGING_DP = 14f
}

fun MaterialCardView.setCardElevationDp(dp: Float) {
    cardElevation = dp * resources.displayMetrics.density
}

interface DragDropAdapter {
    fun onDragStarted(position: Int)
    fun onItemMove(from: Int, to: Int)
    fun onItemSwiped(position: Int)
    fun onDragComplete()
}

interface NonDraggable
