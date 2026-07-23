package com.example.animelist

import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView

class WatchlistAdapter(
    private val onOrderChanged: (List<AnimeItem>) -> Unit,
    private val onItemDeleted: (AnimeItem) -> Unit,
    private val onSwipeDelete: ((AnimeItem, Int) -> Unit)? = null,
    private val onItemClick: (AnimeItem) -> Unit = {}
) : ListAdapter<AnimeItem, WatchlistAdapter.VH>(AnimeDiffCallback()), DragDropAdapter {

    private var touchHelper: ItemTouchHelper? = null
    private var isDragging  = false
    private val dragList    = mutableListOf<AnimeItem>()
    private var dragStartPos: Int = -1
    private var draggingItem: AnimeItem? = null
    private var dragEnabled = true

    private var cachedGlassCardColor: Int? = null
    private var cachedStrokeColor: Int? = null
    private var cachedOngoingBadge: GradientDrawable? = null

    fun attachTouchHelper(helper: ItemTouchHelper) { touchHelper = helper }
    fun setDragEnabled(enabled: Boolean) { dragEnabled = enabled }

    inner class VH(view: View) : RecyclerView.ViewHolder(view) {
        val dragHandle:    ImageView        = view.findViewById(R.id.ivDragHandle)
        val number:        TextView         = view.findViewById(R.id.tvPosition)
        val title:         TextView         = view.findViewById(R.id.tvTitle)
        val ongoingBadge:  TextView         = view.findViewById(R.id.tvOngoingBadge)
        val btnRename:     ImageView        = view.findViewById(R.id.btnRename)
        val btnDelete:     ImageView        = view.findViewById(R.id.btnDelete)
        val card:          MaterialCardView = view as MaterialCardView
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_anime, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)

        holder.itemView.scaleX = 1f; holder.itemView.scaleY = 1f; holder.itemView.alpha = 1f

        // Glassmorphism: frosted glass card. Apply on every bind — DragDropCallback.clearView
        // overwrites the card colors after a drag, so a tag-based guard would let the
        // drag-time stroke color stick around permanently. Lookups are cached per-adapter.
        val ctx = holder.itemView.context
        if (cachedGlassCardColor == null) {
            cachedGlassCardColor = ThemeManager.glassCardColor(ctx)
            cachedStrokeColor = androidx.core.content.ContextCompat.getColor(ctx, R.color.glass_stroke)
        }
        holder.card.cardElevation = 0f
        holder.card.setCardBackgroundColor(cachedGlassCardColor!!)
        holder.card.strokeColor = cachedStrokeColor!!

        holder.number.text = (position + 1).toString()
        holder.number.setBackgroundResource(R.drawable.bg_badge_watchlist)
        holder.number.setTextColor(ContextCompat.getColor(holder.itemView.context, R.color.black))

        holder.title.text = item.title

        // Episode/status badge + optional MAL score
        val hasData = item.totalEpisodes != null || item.episodesAired != null || item.episodeDuration != null
        val scoreStr = if (item.malScore != null && item.malScore > 0.0) "  ★ ${"%.2f".format(item.malScore)}" else ""
        when {
            item.isOngoing == true -> {
                holder.ongoingBadge.text = buildEpisodeLabel(item) + scoreStr
                holder.ongoingBadge.background = getOngoingBadge(holder.itemView.context)
                holder.ongoingBadge.visibility = View.VISIBLE
            }
            item.isOngoing == false && hasData -> {
                holder.ongoingBadge.text = buildEpisodeLabel(item) + scoreStr
                holder.ongoingBadge.setBackgroundResource(R.drawable.bg_badge_general)
                holder.ongoingBadge.visibility = View.VISIBLE
            }
            scoreStr.isNotEmpty() -> {
                holder.ongoingBadge.text = scoreStr.trim()
                holder.ongoingBadge.setBackgroundResource(R.drawable.bg_badge_general)
                holder.ongoingBadge.visibility = View.VISIBLE
            }
            else -> holder.ongoingBadge.visibility = View.GONE
        }

        // Rename hidden on watchlist
        holder.btnRename.visibility = View.GONE

        holder.btnDelete.setOnClickListener { onItemDeleted(item) }
        holder.itemView.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) onItemClick(getItem(pos))
        }

        // Drag handle — enabled only in MANUAL sort mode
        holder.dragHandle.visibility = if (dragEnabled) View.VISIBLE else View.INVISIBLE
        holder.dragHandle.setOnTouchListener { _, event ->
            if (dragEnabled && event.actionMasked == MotionEvent.ACTION_DOWN) touchHelper?.startDrag(holder)
            false
        }
    }

    private fun getOngoingBadge(ctx: android.content.Context): GradientDrawable {
        return cachedOngoingBadge ?: run {
            val accent = ThemeManager.primaryColorForTab(ctx, ListType.WATCHLIST)
            val fill   = Color.argb(50,  Color.red(accent), Color.green(accent), Color.blue(accent))
            val stroke = Color.argb(100, Color.red(accent), Color.green(accent), Color.blue(accent))
            GradientDrawable().apply {
                cornerRadius = ctx.resources.displayMetrics.density * 40
                setColor(fill)
                setStroke((ctx.resources.displayMetrics.density + 0.5f).toInt(), stroke)
            }.also { cachedOngoingBadge = it }
        }
    }

    private fun buildEpisodeLabel(item: AnimeItem): String {
        val aired   = item.episodesAired
        val total   = item.totalEpisodes
        val ongoing = item.isOngoing == true

        if (!ongoing) return "✓"

        return when {
            aired != null && total != null -> "▶ $aired/$total"
            aired != null                  -> "▶ $aired"
            total != null                  -> "▶ ?/$total"
            else                           -> "▶ NA BIEŻĄCO"
        }
    }

    // ── DragDropAdapter ───────────────────────────────────────────────────────

    override fun onDragStarted(position: Int) {
        if (!isDragging) {
            isDragging    = true
            dragStartPos  = position
            draggingItem  = getItem(position)
            dragList.clear()
            dragList.addAll(currentList)
        }
    }

    override fun onItemMove(from: Int, to: Int) {
        if (!isDragging) onDragStarted(from)
        if (from < 0 || to < 0 || from >= dragList.size || to >= dragList.size) return
        dragList.add(to, dragList.removeAt(from))
        notifyItemMoved(from, to)
    }

    override fun onItemSwiped(position: Int) {
        if (position < 0 || position >= currentList.size) return
        val item = getItem(position)
        notifyItemChanged(position) // restore visual immediately
        onSwipeDelete?.invoke(item, position)
    }

    override fun onDragComplete() {
        if (!isDragging) return
        val from = dragStartPos
        val item = draggingItem
        isDragging   = false
        dragStartPos = -1
        draggingItem = null
        if (item == null || from == -1) { dragList.clear(); return }
        val newNumbered = dragList.mapIndexed { i, it -> it.copy(position = i + 1) }
        dragList.clear()
        submitList(newNumbered.toList())
        onOrderChanged(newNumbered)
    }

    /** Called from sorted modes — always submits, ignoring drag state. */
    fun submitListForced(items: List<AnimeItem>) {
        isDragging = false
        submitList(items.toList())
    }

    fun updateItems(newItems: List<AnimeItem>) {
        if (!isDragging) submitList(newItems)
    }

    class AnimeDiffCallback : DiffUtil.ItemCallback<AnimeItem>() {
        override fun areItemsTheSame(o: AnimeItem, n: AnimeItem) = o.id == n.id
        override fun areContentsTheSame(o: AnimeItem, n: AnimeItem) = o == n
    }
}
