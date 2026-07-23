package com.example.animelist

import com.google.android.material.card.MaterialCardView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView

/**
 * ItemTouchHelper callback supporting:
 *  - Drag UP / DOWN to reorder
 *  - Swipe LEFT to delete (optional)
 */
class DragDropCallback(
    private val isRomance: Boolean = false,
    private val enableSwipeDelete: Boolean = true
) : ItemTouchHelper.SimpleCallback(
    ItemTouchHelper.UP or ItemTouchHelper.DOWN,
    if (enableSwipeDelete) ItemTouchHelper.LEFT else 0
) {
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

    override fun getDragDirs(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder): Int =
        if (viewHolder is NonDraggable) 0 else ItemTouchHelper.UP or ItemTouchHelper.DOWN

    override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
        super.onSelectedChanged(viewHolder, actionState)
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
                        v.cardElevation = 12f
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
    fun onDragComplete()
}

interface NonDraggable
