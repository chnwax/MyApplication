package com.example.animelist

import com.google.android.material.card.MaterialCardView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView

/**
 * ItemTouchHelper callback supporting:
 *  - Drag UP / DOWN to reorder — fixed multi-position drag
 *  - Swipe LEFT to delete (optional)
 *
 * ROOT CAUSE OF DRAG BUG (was: "can only move one position"):
 *   ItemTouchHelper calls clearView() after every intermediate onMove() animation frame,
 *   not just when the finger lifts. The old code called onDragComplete() from clearView(),
 *   which reset isDragging=false. The NEXT onItemMove() then re-entered onDragStarted()
 *   using the RecyclerView's NEW visual position as the start, but dragList was cleared,
 *   so it reset to a 1-item displacement every time.
 *
 * FIX: We hold a reference to the active adapter during drag and call onDragComplete()
 *   from onSelectedChanged(ACTION_STATE_IDLE) — which fires exactly ONCE when the
 *   gesture fully ends (finger up + settling animation done). clearView() only resets
 *   visual state (scale/elevation/alpha).
 */
class DragDropCallback(
    private val enableSwipeDelete: Boolean = true
) : ItemTouchHelper.SimpleCallback(
    ItemTouchHelper.UP or ItemTouchHelper.DOWN,
    if (enableSwipeDelete) ItemTouchHelper.LEFT else 0
) {
    /** Held for the duration of a drag gesture; null otherwise. */
    private var activeAdapter: DragDropAdapter? = null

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
        (viewHolder.bindingAdapter as? DragDropAdapter)
            ?.onItemSwiped(viewHolder.bindingAdapterPosition)
    }

    override fun isLongPressDragEnabled() = true
    override fun isItemViewSwipeEnabled() = enableSwipeDelete

    override fun getDragDirs(recyclerView: androidx.recyclerview.widget.RecyclerView, viewHolder: androidx.recyclerview.widget.RecyclerView.ViewHolder): Int =
        if (viewHolder is NonDraggable) 0 else ItemTouchHelper.UP or ItemTouchHelper.DOWN

    override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
        super.onSelectedChanged(viewHolder, actionState)
        when (actionState) {
            ItemTouchHelper.ACTION_STATE_DRAG -> {
                // Cache the adapter reference — viewHolder is non-null here
                activeAdapter = viewHolder?.bindingAdapter as? DragDropAdapter
                activeAdapter?.onDragStarted(viewHolder!!.bindingAdapterPosition)
                // Lift visual
                viewHolder?.itemView?.let { v ->
                    v.animate().scaleX(1.04f).scaleY(1.04f).setDuration(150).start()
                    if (v is MaterialCardView) {
                        // Glassmorphism drag: elevated glass tint + theme accent stroke
                        v.setCardBackgroundColor(android.graphics.Color.argb(42, 255, 255, 255))
                        v.strokeColor = ThemeManager.primaryColor(v.context)
                        v.strokeWidth = (2 * v.context.resources.displayMetrics.density).toInt()
                        v.cardElevation = 12f
                    }
                    v.alpha = 0.95f
                }
            }
            ItemTouchHelper.ACTION_STATE_IDLE -> {
                // Fires exactly ONCE when the finger lifts and the drop animation finishes.
                // This is the correct place to commit the reorder.
                activeAdapter?.onDragComplete()
                activeAdapter = null
            }
        }
    }

    override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
        super.clearView(recyclerView, viewHolder)
        // Visual-only reset — DO NOT call onDragComplete() here.
        // clearView() fires after every intermediate onMove() frame, not just at drop.
        viewHolder.itemView.let { v ->
            v.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
            if (v is MaterialCardView) {
                // Restore glass card style
                v.setCardBackgroundColor(ThemeManager.glassCardColor(v.context))
                v.strokeColor = GLASS_STROKE_COLOR
                v.strokeWidth = (1 * v.context.resources.displayMetrics.density).toInt()
                v.cardElevation = 0f
            }
            v.alpha = 1f
        }
    }

    companion object {
        private val GLASS_STROKE_COLOR = android.graphics.Color.parseColor("#33FFFFFF")
    }
}

interface DragDropAdapter {
    fun onDragStarted(position: Int)
    fun onItemMove(from: Int, to: Int)
    fun onItemSwiped(position: Int)
    /** Called exactly once when the drag gesture fully ends. */
    fun onDragComplete()
}

/** Implement on ViewHolder subclasses that must never be drag-started. */
interface NonDraggable
