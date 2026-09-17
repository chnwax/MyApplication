package com.example.animelist

import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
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
    private var ongoingFill: Int? = null
    private var ongoingStroke: Int? = null

    fun attachTouchHelper(helper: ItemTouchHelper) { touchHelper = helper }
    fun setDragEnabled(enabled: Boolean) { dragEnabled = enabled }

    inner class VH(view: View) : RecyclerView.ViewHolder(view) {
        val dragHandle:    ImageView        = view.findViewById(R.id.ivDragHandle)
        val number:        TextView         = view.findViewById(R.id.tvPosition)
        val title:         TextView         = view.findViewById(R.id.tvTitle)
        val rowContent:    LinearLayout     = view.findViewById(R.id.layoutAnimeRowContent)
        val metadata:      TextView         = view.findViewById(R.id.layoutWatchlistMetadata)
        val btnRename:     ImageView        = view.findViewById(R.id.btnRename)
        val btnDelete:     ImageView        = view.findViewById(R.id.btnDelete)
        val card:          MaterialCardView = view as MaterialCardView
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_anime, parent, false)
        val holder = VH(v)
        // The tier lists set a 4dp gap because their numeral is bare text. Here the same view wears
        // a filled pill, whose own edge lands closer to the title than the digits ever did, so the
        // title needs more room to read as a separate column. Set once, not per bind — a layoutParams
        // write forces a requestLayout.
        (holder.number.layoutParams as? android.widget.LinearLayout.LayoutParams)?.let { lp ->
            lp.marginEnd = v.resources.getDimensionPixelSize(R.dimen.space_3)
            holder.number.layoutParams = lp
        }
        // The compact metadata field can carry three 11sp lines. The shared tier-row layout has
        // 12dp vertical padding, which would make that field grow every watchlist card by 24dp.
        // Let row_min_height provide the breathing room here; AnimeAdapter keeps the tier padding.
        holder.rowContent.setPaddingRelative(
            holder.rowContent.paddingStart,
            0,
            holder.rowContent.paddingEnd,
            0
        )
        return holder
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)

        holder.itemView.scaleX = 1f; holder.itemView.scaleY = 1f; holder.itemView.alpha = 1f
        holder.itemView.translationX = 0f; holder.itemView.translationY = 0f

        // Glassmorphism: frosted glass card. Apply on every bind — DragDropCallback.clearView
        // overwrites the card colors after a drag, so a tag-based guard would let the
        // drag-time stroke color stick around permanently. Lookups are cached per-adapter.
        val ctx = holder.itemView.context
        if (cachedGlassCardColor == null) {
            cachedGlassCardColor = ThemeManager.glassCardColor(ctx)
            cachedStrokeColor = androidx.core.content.ContextCompat.getColor(ctx, R.color.glass_stroke)
        }
        holder.card.setCardElevationDp(CardDepth.GLASS_DP)
        holder.card.setCardBackgroundColor(cachedGlassCardColor!!)
        holder.card.strokeColor = cachedStrokeColor!!

        // item_anime.xml is shared with AnimeAdapter, whose numeral sits flush against the row's
        // leading edge. The watchlist paints a pill behind that same view, and inside a pill a
        // number hugging one edge reads as a mistake, so the gravity is pinned back to centre.
        // The title needs no override — both lists want it flush left.
        holder.number.text = (position + 1).toString()
        holder.number.gravity = Gravity.CENTER
        holder.number.setBackgroundResource(R.drawable.bg_badge_watchlist)
        holder.number.setTextColor(ContextCompat.getColor(holder.itemView.context, R.color.text_primary))

        holder.title.text = item.title

        // One TextView means one pill and one set of padding. Three short lines still fit inside
        // the row's normal height, while separate badges made the card grow and stole title width.
        val hasData = item.totalEpisodes != null || item.episodesAired != null || item.episodeDuration != null
        val scoreLabel = item.malScore
            ?.takeIf { it > 0.0 }
            ?.let { score -> "★ ${"%.2f".format(score)}" }
        val metadataLines = mutableListOf<String>()
        when {
            item.isOngoing == true -> {
                metadataLines += buildEpisodeLabel(item)
                scoreLabel?.let(metadataLines::add)
            }
            item.isOngoing == false && hasData -> {
                // A finished marker describes the same status summary as the score. Keeping both
                // on one line leaves room for AI visibility without growing the row.
                metadataLines += listOfNotNull("✓", scoreLabel).joinToString("  ")
            }
            else -> scoreLabel?.let(metadataLines::add)
        }
        if (item.listType == ListType.WATCHLIST && !item.isVisibleToAi) {
            metadataLines += holder.itemView.context.getString(R.string.label_ai_ukryte)
        }
        holder.metadata.text = metadataLines.joinToString("\n")
        holder.metadata.visibility = if (metadataLines.isEmpty()) View.GONE else View.VISIBLE
        if (item.isOngoing == true) {
            holder.metadata.background = getOngoingBadge(holder.itemView.context)
        } else {
            holder.metadata.setBackgroundResource(R.drawable.bg_badge_general)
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
     * A fresh instance every bind. A Drawable stores the bounds of whichever View last laid it out,
     * so a single shared instance draws at another row's size in every row but one — which is what
     * painted an accent-coloured rectangle across the middle of the cards.
     */
    private fun getOngoingBadge(ctx: android.content.Context): GradientDrawable {
        if (ongoingFill == null) {
            val accent = ThemeManager.primaryColorForTab(ctx, ListType.WATCHLIST)
            ongoingFill   = Color.argb(50,  Color.red(accent), Color.green(accent), Color.blue(accent))
            ongoingStroke = Color.argb(100, Color.red(accent), Color.green(accent), Color.blue(accent))
        }
        return GradientDrawable().apply {
            // A multi-line field needs real corners, not the 40dp capsule ends that cut through
            // the first and last line visually.
            cornerRadius = ctx.resources.displayMetrics.density * 12
            setColor(ongoingFill!!)
            setStroke((ctx.resources.displayMetrics.density + 0.5f).toInt(), ongoingStroke!!)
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
            else                           -> "▶ TRWA"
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
