package com.example.animelist

import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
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

    // Kolor karty obliczany raz przy pierwszym bindowaniu i cachowany.
    // ThemeManager.glassCardColor() robi resolveAttribute + getColor przy każdym
    // wywołaniu — zbyt drogie przy każdym przewijaniu.
    private var cachedGlassCardColor: Int? = null
    private var cachedStrokeColor: Int? = null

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

        // Glassmorphism: frosted glass card — stylizuj tylko raz na ViewHolder
        if (holder.card.tag == null) {
            val ctx = holder.itemView.context
            if (cachedGlassCardColor == null) {
                cachedGlassCardColor = ThemeManager.glassCardColor(ctx)
                cachedStrokeColor = androidx.core.content.ContextCompat.getColor(ctx, R.color.glass_stroke)
            }
            holder.card.cardElevation = 0f
            holder.card.setCardBackgroundColor(cachedGlassCardColor!!)
            holder.card.strokeColor = cachedStrokeColor!!
            holder.card.tag = true
        }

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
                holder.ongoingBadge.setBackgroundResource(R.drawable.bg_badge_ongoing)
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

    /**
     * Builds the badge label for an ongoing anime.
     * Shows "Ep X" or "Ep X / Y" when total is known, with duration when available.
     */
    private fun buildEpisodeLabel(item: AnimeItem): String {
        val aired  = item.episodesAired
        val total  = item.totalEpisodes
        val dur    = item.episodeDuration
        val ongoing = item.isOngoing == true

        val epPart = when {
            ongoing && aired != null && total != null -> "▶ $aired / $total ep"
            ongoing && aired != null                  -> "▶ $aired ep"
            ongoing && total != null                  -> "▶ .../$total ep"
            ongoing                                   -> "▶ NA BIEŻĄCO"
            total != null                             -> "✓ $total ep"
            else                                      -> "✓"
        }

        val timePart = if (dur != null && total != null) {
            val mins = total * dur
            val h = mins / 60; val m = mins % 60
            if (h > 0) " · ${h}h${m}min" else " · ${m}min"
        } else if (dur != null && aired != null) {
            val mins = aired * dur
            val h = mins / 60; val m = mins % 60
            if (h > 0) " · ${h}h${m}min" else " · ${m}min"
        } else ""

        return "$epPart$timePart"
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
