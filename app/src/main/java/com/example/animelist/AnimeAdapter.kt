package com.example.animelist

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

// ── Tier row types ────────────────────────────────────────────────────────────

sealed class TierRow {
    data class Header(val label: String) : TierRow()
    /** User-placed draggable separator. Carries full AnimeItem so we can persist position. */
    data class Separator(val item: AnimeItem) : TierRow() {
        val id: Long    get() = item.id
        val label: String get() = item.title
    }
    /**
     * @param rank  Display rank among anime only (excludes separators).
     *              Equals anime.position in legacy mode (no separators).
     */
    data class Item(val anime: AnimeItem, val rank: Int = anime.position) : TierRow()
}

// ── Adapter ───────────────────────────────────────────────────────────────────

class AnimeAdapter(
    private val isRomance: Boolean = false,
    private val onOrderChanged: (List<AnimeItem>) -> Unit,
    private val onItemDeleted: (AnimeItem) -> Unit,
    private val onItemRenamed: (AnimeItem, String) -> Unit = { _, _ -> },
    private val onCropRequested: (AnimeItem) -> Unit = { _ -> },
    private val onHistoryMove: (AnimeItem, Int, Int) -> Unit = { _, _, _ -> },
    private val onShowDeleteDialog: ((AnimeItem, () -> Unit) -> Unit)? = null,
    private val onTierLabelChanged: ((AnimeItem, String?) -> Unit)? = null
) : ListAdapter<TierRow, RecyclerView.ViewHolder>(TierRowDiff()), DragDropAdapter {

    companion object {
        private const val TYPE_TOP         = 1
        private const val TYPE_NORMAL      = 2
        private const val TYPE_TIER_HEADER = 3
        private const val TYPE_SEPARATOR   = 4

        const val TOP_LIMIT_DEFAULT  = 10
        const val PREFS_NAME         = "animelist_settings"
        const val KEY_BACKDROP_LIMIT = "backdrop_limit"
        const val PAYLOAD_OFFSET     = "OFFSET_CHANGED"

        val TIER_ORDER = listOf("SSS", "S", "A", "B", "C", "D", "E", "F")

        // Tier header colors (used only for the auto-generated legacy headers)
        private val TIER_SSS = android.graphics.Color.parseColor("#FFD700")
        private val TIER_S   = android.graphics.Color.parseColor("#C8A850")
        private val TIER_A   = android.graphics.Color.parseColor("#4A90D9")
        private val TIER_B   = android.graphics.Color.parseColor("#4CAF70")
        private val TIER_C   = android.graphics.Color.parseColor("#CDB640")
        private val TIER_D   = android.graphics.Color.parseColor("#D07830")
        private val TIER_E   = android.graphics.Color.parseColor("#A050C0")
        private val TIER_F   = android.graphics.Color.parseColor("#C04848")

        fun tierColor(label: String): Int = when (label) {
            "SSS" -> TIER_SSS; "S" -> TIER_S; "A" -> TIER_A; "B" -> TIER_B
            "C"   -> TIER_C;   "D" -> TIER_D; "E" -> TIER_E; "F" -> TIER_F
            else  -> Color.GRAY
        }

        /**
         * Builds the display list from raw DB items.
         *
         * - If separators exist: position-based order; rank = anime-only counter (no gaps).
         * - If no separators: legacy tier-grouping by tierLabel field.
         */
        fun buildRows(items: List<AnimeItem>): List<TierRow> {
            if (items.any { it.isSeparator }) {
                // Position-based: separators inline, rank excludes separators
                var rank = 0
                return items.sortedBy { it.position }.map { item ->
                    if (item.isSeparator) TierRow.Separator(item)
                    else TierRow.Item(item, ++rank)
                }
            }
            // Legacy: auto-group by tierLabel; rank == position (already correct)
            val byTier = items.groupBy { it.tierLabel }
            val result = mutableListOf<TierRow>()
            for (tier in TIER_ORDER) {
                val group = byTier[tier] ?: continue
                result.add(TierRow.Header(tier))
                group.sortedBy { it.position }.forEach { result.add(TierRow.Item(it)) }
            }
            byTier[null]?.sortedBy { it.position }?.forEach { result.add(TierRow.Item(it)) }
            return result
        }

        fun rankColor(context: android.content.Context, pos: Int, isRomance: Boolean = false): Int {
            return if (isRomance) {
                when { pos == 1 -> RANK_GOLD; pos <= 3 -> COLOR_ROMANCE_TOP3
                       pos <= 10 -> COLOR_ROMANCE_TOP10; else -> COLOR_ROMANCE_REST }
            } else {
                when { pos == 1 -> RANK_GOLD; pos <= 3 -> COLOR_TIER_TOP3
                       pos <= 10 -> COLOR_TIER_TOP10;  else -> COLOR_TIER_REST }
            }
        }

        private val RANK_GOLD           = android.graphics.Color.parseColor("#FFD700")
        private val COLOR_ROMANCE_TOP3  = android.graphics.Color.parseColor("#ffb7c5")
        private val COLOR_ROMANCE_TOP10 = android.graphics.Color.parseColor("#ffc8d4")
        private val COLOR_ROMANCE_REST  = android.graphics.Color.parseColor("#cc8899")
        private val COLOR_TIER_TOP3     = android.graphics.Color.parseColor("#c9a86c")
        private val COLOR_TIER_TOP10    = android.graphics.Color.parseColor("#a89070")
        private val COLOR_TIER_REST     = android.graphics.Color.parseColor("#6e5c44")
    }

    // Separator accent/label color: matches the section header color for this list type.
    // General → gold #c9a86c   |   Romance → pink #ffb7c5
    private val separatorAccentColor =
        if (isRomance) android.graphics.Color.parseColor("#ffb7c5")
        else           android.graphics.Color.parseColor("#c9a86c")

    var topLimit: Int = TOP_LIMIT_DEFAULT
    private var touchHelper: ItemTouchHelper? = null
    private var cachedGlassCardColor: Int? = null

    fun attachTouchHelper(helper: ItemTouchHelper) { touchHelper = helper }

    // ── Item view types ───────────────────────────────────────────────────────

    override fun getItemViewType(position: Int): Int = when (val row = getItem(position)) {
        is TierRow.Header    -> TYPE_TIER_HEADER
        is TierRow.Separator -> TYPE_SEPARATOR
        // Use the anime-only rank (not DB position) to decide backdrop vs normal card
        is TierRow.Item      -> if (row.rank <= topLimit) TYPE_TOP else TYPE_NORMAL
    }

    // ── ViewHolders ───────────────────────────────────────────────────────────

    inner class TierHeaderVH(view: View) : RecyclerView.ViewHolder(view), NonDraggable {
        val tvLabel: TextView = view.findViewById(R.id.tvTierLabel)
        val tvCount: TextView = view.findViewById(R.id.tvTierCount)
    }

    inner class SeparatorVH(view: View) : RecyclerView.ViewHolder(view) {
        val viewAccent: View     = view.findViewById(R.id.viewSeparatorAccent)
        val tvLabel:    TextView = view.findViewById(R.id.tvSeparatorLabel)

        var boundItem: AnimeItem? = null

        init {
            view.setOnLongClickListener {
                val item = boundItem ?: return@setOnLongClickListener false
                showSeparatorMenu(view, item)
                true
            }
        }
    }

    inner class TopVH(view: View) : RecyclerView.ViewHolder(view) {
        val backdrop:     PannableImageView = view.findViewById(R.id.ivBackdrop)
        val position:     TextView          = view.findViewById(R.id.tvPosition)
        val title:        TextView          = view.findViewById(R.id.tvTitle)
        val tvTierBadge:  TextView          = view.findViewById(R.id.tvTierBadge)
        val ivDragHandle: ImageView         = view.findViewById(R.id.ivDragHandle)
        val btnRename:    ImageView         = view.findViewById(R.id.btnRename)
        val btnDelete:    ImageView         = view.findViewById(R.id.btnDelete)
        val card:         MaterialCardView  = view as MaterialCardView

        var boundItem: AnimeItem? = null
        var lastImageSource: Any? = null
        private var lastClickTime = 0L

        init {
            position.setOnLongClickListener {
                boundItem?.let { showItemMenu(position, it) }; true
            }
            card.setOnLongClickListener {
                boundItem?.let { showItemMenu(position, it) }; true
            }
            val cropLambda = View.OnClickListener {
                val now = System.currentTimeMillis()
                if (now - lastClickTime < 350L) boundItem?.let { onCropRequested(it) }
                lastClickTime = now
            }
            title.setOnClickListener(cropLambda)
            backdrop.setOnClickListener(cropLambda)
        }
    }

    inner class NormalVH(view: View) : RecyclerView.ViewHolder(view) {
        val position:     TextView         = view.findViewById(R.id.tvPosition)
        val title:        TextView         = view.findViewById(R.id.tvTitle)
        val tvTierBadge:  TextView         = view.findViewById(R.id.tvTierBadge)
        val ivDragHandle: ImageView        = view.findViewById(R.id.ivDragHandle)
        val btnRename:    ImageView        = view.findViewById(R.id.btnRename)
        val btnDelete:    ImageView        = view.findViewById(R.id.btnDelete)
        val card:         MaterialCardView = view as MaterialCardView

        var boundItem: AnimeItem? = null

        init {
            position.setOnLongClickListener {
                boundItem?.let { showItemMenu(position, it) }; true
            }
        }
    }

    private fun showItemMenu(anchor: View, item: AnimeItem) {
        val popup = PopupMenu(anchor.context, anchor)
        popup.menu.add(0, 1, 0, "✏️  Zmień nazwę")
        popup.menu.add(0, 3, 1, "🗑️  Usuń")
        popup.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                1 -> { onItemRenamed(item, item.title); true }
                3 -> {
                    if (onShowDeleteDialog != null) {
                        onShowDeleteDialog.invoke(item) { onItemDeleted(item) }
                    } else {
                        MaterialAlertDialogBuilder(anchor.context)
                            .setTitle("Potwierdzenie")
                            .setMessage("Na pewno usunąć \"${item.title}\"?")
                            .setPositiveButton("Usuń") { _, _ -> onItemDeleted(item) }
                            .setNegativeButton("Anuluj", null)
                            .show()
                    }
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun showSeparatorMenu(anchor: View, item: AnimeItem) {
        val popup = PopupMenu(anchor.context, anchor)
        popup.menu.add(0, 1, 0, "🗑️  Usuń separator")
        popup.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                1 -> {
                    if (onShowDeleteDialog != null) {
                        onShowDeleteDialog.invoke(item) { onItemDeleted(item) }
                    } else {
                        MaterialAlertDialogBuilder(anchor.context)
                            .setTitle("Usuń separator")
                            .setMessage("Usunąć separator \"${item.title}\"?")
                            .setPositiveButton("Usuń") { _, _ -> onItemDeleted(item) }
                            .setNegativeButton("Anuluj", null)
                            .show()
                    }
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun showTierPicker(anchor: View, item: AnimeItem) {
        val options = (TIER_ORDER + "Brak").toTypedArray()
        MaterialAlertDialogBuilder(anchor.context)
            .setTitle("Wybierz tier dla \"${item.title}\"")
            .setItems(options) { _, which ->
                val newTier = if (which < TIER_ORDER.size) TIER_ORDER[which] else null
                onTierLabelChanged?.invoke(item, newTier)
                val updated = currentList.map { row ->
                    if (row is TierRow.Item && row.anime.id == item.id)
                        TierRow.Item(row.anime.copy(tierLabel = newTier))
                    else row
                }
                submitList(buildRows(updated.filterIsInstance<TierRow.Item>().map { it.anime }))
            }
            .show()
    }

    // ── Inflation ─────────────────────────────────────────────────────────────

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inf = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_TIER_HEADER -> TierHeaderVH(inf.inflate(R.layout.item_tier_label_header, parent, false))
            TYPE_SEPARATOR   -> SeparatorVH(inf.inflate(R.layout.item_separator, parent, false))
            TYPE_TOP         -> TopVH(inf.inflate(R.layout.item_anime_top, parent, false))
            else             -> NormalVH(inf.inflate(R.layout.item_anime, parent, false))
        }
    }

    // ── Binding ───────────────────────────────────────────────────────────────

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is TierRow.Header    -> bindHeader(holder as TierHeaderVH, row)
            is TierRow.Separator -> bindSeparator(holder as SeparatorVH, row)
            is TierRow.Item      -> when (holder) {
                is TopVH    -> bindTop(holder, row)
                is NormalVH -> bindNormal(holder, row)
                else        -> {}
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) { onBindViewHolder(holder, position); return }
        val row = getItem(position)
        if (row is TierRow.Item) {
            payloads.forEach { payload ->
                if (payload == PAYLOAD_OFFSET && holder is TopVH) {
                    holder.backdrop.setCropFocus(row.anime.imageOffsetX, row.anime.imageOffsetY)
                }
            }
        }
    }

    private fun bindHeader(holder: TierHeaderVH, header: TierRow.Header) {
        holder.tvLabel.text = header.label
        setTieredBackground(holder.tvLabel, tierColor(header.label))
        val count = currentList.count { it is TierRow.Item && it.anime.tierLabel == header.label }
        holder.tvCount.text = "$count"
    }

    private fun bindSeparator(holder: SeparatorVH, row: TierRow.Separator) {
        holder.boundItem = row.item
        // Exact same color as section header: gold for General, pink for Romance
        holder.tvLabel.setTextColor(separatorAccentColor)
        holder.tvLabel.text = row.label
        // Use the same gradient drawable as the section header accent bar
        holder.viewAccent.setBackgroundResource(
            if (isRomance) R.drawable.bg_section_accent_romance
            else           R.drawable.bg_section_accent_gold
        )
    }

    private fun applyRankBadge(view: TextView, rank: Int) {
        if (view.tag != "soft") {
            view.setBackgroundResource(R.drawable.bg_rank_badge_soft)
            view.tag = "soft"
        }
        view.setTextColor(rankColor(view.context, rank, isRomance))
    }

    private fun bindTierBadge(badge: TextView, item: AnimeItem) {
        badge.visibility = View.GONE
    }

    private fun setTieredBackground(view: android.view.View, color: Int) {
        val d = view.background
        if (d is android.graphics.drawable.GradientDrawable) {
            d.setColor(color)
        } else {
            val gd = android.graphics.drawable.GradientDrawable()
            gd.shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            gd.cornerRadius = 8f * view.resources.displayMetrics.density
            gd.setColor(color)
            view.background = gd
        }
    }

    /** Bind backdrop (TOP) card. Uses [row.rank] for display number and badge colors. */
    private fun bindTop(holder: TopVH, row: TierRow.Item) {
        val item = row.anime
        holder.boundItem = item
        holder.card.scaleX = 1f; holder.card.scaleY = 1f; holder.card.alpha = 1f

        holder.position.text = row.rank.toString()   // ← anime-only rank, no separator gaps
        holder.title.text    = item.title
        applyRankBadge(holder.position, row.rank)
        bindTierBadge(holder.tvTierBadge, item)

        holder.backdrop.setCropFocus(item.imageOffsetX, item.imageOffsetY)

        val imageSource: Any? = when {
            !item.localImagePath.isNullOrEmpty() -> java.io.File(item.localImagePath)
            !item.backdropUrl.isNullOrEmpty()    -> item.backdropUrl
            else                                 -> null
        }

        if (imageSource == null) {
            holder.lastImageSource = null
            holder.backdrop.setImageResource(R.drawable.bg_backdrop_placeholder)
            return
        }

        val cacheKey = imageSource.toString()

        val cached = BackdropCache.get(cacheKey)
        if (cached != null) {
            holder.lastImageSource = imageSource
            holder.backdrop.setImageDrawable(cached)
            return
        }

        if (imageSource == holder.lastImageSource) return

        holder.lastImageSource = imageSource
        holder.backdrop.load(imageSource) {
            placeholder(R.drawable.bg_backdrop_placeholder)
            error(R.drawable.bg_backdrop_placeholder)
            size(coil.size.ViewSizeResolver(holder.backdrop))
            target(
                onSuccess = { drawable ->
                    BackdropCache.put(cacheKey, drawable)
                    holder.backdrop.setImageDrawable(drawable)
                    holder.backdrop.applyMatrix()
                },
                onError = { error -> holder.backdrop.setImageDrawable(error) }
            )
        }
    }

    /** Bind normal (non-backdrop) card. Uses [row.rank] for display number. */
    private fun bindNormal(holder: NormalVH, row: TierRow.Item) {
        val item = row.anime
        holder.boundItem = item
        holder.card.scaleX = 1f; holder.card.scaleY = 1f; holder.card.alpha = 1f

        if (holder.card.tag == null) {
            holder.card.cardElevation = 0f
            if (isRomance) {
                holder.card.setCardBackgroundColor(
                    ContextCompat.getColor(holder.card.context, R.color.glass_romance_card))
                holder.card.strokeColor =
                    ContextCompat.getColor(holder.card.context, R.color.glass_romance_stroke)
            } else {
                if (cachedGlassCardColor == null) {
                    cachedGlassCardColor = ThemeManager.glassCardColor(holder.card.context)
                }
                holder.card.setCardBackgroundColor(cachedGlassCardColor!!)
                holder.card.strokeColor = ContextCompat.getColor(holder.card.context, R.color.glass_stroke)
            }
            holder.card.tag = true
        }

        holder.position.text = row.rank.toString()   // ← anime-only rank, no separator gaps
        holder.title.text    = item.title
        applyRankBadge(holder.position, row.rank)
        bindTierBadge(holder.tvTierBadge, item)
    }

    // ── DragDropAdapter ───────────────────────────────────────────────────────

    private var isDragging   = false
    private val dragList     = mutableListOf<TierRow>()
    private var dragStartPos = -1
    private var draggingItem: AnimeItem? = null   // null when dragging a separator

    override fun onDragStarted(position: Int) {
        if (isDragging) return
        val row = if (position in 0 until currentList.size) currentList[position] else return
        if (row is TierRow.Header) return  // auto-generated headers are not draggable
        isDragging = true
        dragStartPos = position
        draggingItem = if (row is TierRow.Item) row.anime else null
        dragList.clear()
        dragList.addAll(currentList)
    }

    override fun onItemMove(from: Int, to: Int) {
        if (!isDragging) onDragStarted(from)
        if (from < 0 || to < 0 || from >= dragList.size || to >= dragList.size) return
        if (dragList[from] is TierRow.Header) return
        val moved = dragList.removeAt(from)
        dragList.add(to, moved)
        notifyItemMoved(from, to)
    }

    override fun onItemSwiped(position: Int) {
        val row = if (position in 0 until currentList.size) currentList[position] else return
        if (row is TierRow.Item) onItemDeleted(row.anime)
    }

    override fun onDragComplete() {
        val item     = draggingItem
        isDragging   = false
        dragStartPos = -1
        draggingItem = null

        // Walk the dragged list; assign tier from the nearest separator/header above each item.
        // Position counter covers ALL rows (anime + separators) — DB positions include both.
        var currentTier: String? = null
        var posCounter = 1
        val newItems = mutableListOf<AnimeItem>()

        for (row in dragList) {
            when (row) {
                is TierRow.Header    -> currentTier = row.label   // legacy auto-header
                is TierRow.Separator -> {
                    currentTier = row.label
                    newItems.add(row.item.copy(position = posCounter++))
                }
                is TierRow.Item      -> newItems.add(
                    row.anime.copy(position = posCounter++, tierLabel = currentTier)
                )
            }
        }
        dragList.clear()

        val oldPos = item?.position
        val newPos = if (item != null) newItems.firstOrNull { it.id == item.id }?.position else null
        if (oldPos != null && newPos != null && oldPos != newPos) onHistoryMove(item, oldPos, newPos)

        submitList(buildRows(newItems))
        onOrderChanged(newItems)
    }

    fun updateItems(newItems: List<AnimeItem>) {
        if (!isDragging) submitList(buildRows(newItems))
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        if (holder is TopVH) holder.lastImageSource = null
    }

    // ── DiffUtil ──────────────────────────────────────────────────────────────

    class TierRowDiff : DiffUtil.ItemCallback<TierRow>() {
        override fun areItemsTheSame(old: TierRow, new: TierRow): Boolean = when {
            old is TierRow.Header    && new is TierRow.Header    -> old.label == new.label
            old is TierRow.Separator && new is TierRow.Separator -> old.item.id == new.item.id
            old is TierRow.Item      && new is TierRow.Item      -> old.anime.id == new.anime.id
            else -> false
        }
        override fun areContentsTheSame(old: TierRow, new: TierRow) = old == new
        override fun getChangePayload(old: TierRow, new: TierRow): Any? {
            if (old is TierRow.Item && new is TierRow.Item) {
                val o = old.anime; val n = new.anime
                if (o.backdropUrl != n.backdropUrl || o.title != n.title ||
                    o.position != n.position || o.tierLabel != n.tierLabel) return null
                if (o.imageOffsetX != n.imageOffsetX || o.imageOffsetY != n.imageOffsetY)
                    return PAYLOAD_OFFSET
            }
            return null
        }
    }
}
