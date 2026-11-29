package com.example.animelist

import android.graphics.Color
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

// ── Tier row types ────────────────────────────────────────────────────────────

sealed class TierRow {
    data class Header(val label: String) : TierRow()
    data class Separator(val sep: TierSeparator) : TierRow() {
        val id: Long      get() = sep.id
        val label: String get() = sep.label
    }
    /**
     * @param rank  Display rank among anime only (excludes separators).
     *              Equals anime.position in legacy mode (no separators).
     */
    data class Item(val anime: AnimeItem, val rank: Int = anime.position) : TierRow()
}

// ── Adapter ───────────────────────────────────────────────────────────────────

/**
 * FIX — why we replaced ListAdapter with RecyclerView.Adapter:
 *
 * ListAdapter keeps its own internal `currentList` that is only updated via
 * `submitList()`. During a drag we call `notifyItemMoved()` repeatedly (so
 * other items slide out of the way), but `currentList` is NEVER updated by
 * those calls. When the finger lifts and we commit the final order via
 * `submitList()`, DiffUtil diffs from the stale ORIGINAL `currentList` to the
 * new order and dispatches the same move events again — resulting in a double
 * animation or a "shake".
 *
 * With a self-managed `rows` list, `onItemMove()` modifies `rows` directly,
 * so it is always in sync with the RecyclerView's visual layout.
 * `onDragComplete()` only needs to update item *content* (positions, tiers,
 * ranks) in-place and call `notifyItemRangeChanged` — no move events, no jank.
 */
class AnimeAdapter(
    private val isRomance: Boolean = false,
    private val listType: ListType = ListType.GENERAL,
    private val onOrderChanged: (anime: List<AnimeItem>, separators: List<TierSeparator>) -> Unit,
    private val onItemDeleted: (AnimeItem) -> Unit,
    private val onSeparatorDeleted: (TierSeparator) -> Unit = {},
    private val onItemRenamed: (AnimeItem, String) -> Unit = { _, _ -> },
    private val onCropRequested: (AnimeItem) -> Unit = { _ -> },
    private val onHistoryMove: (AnimeItem, Int, Int) -> Unit = { _, _, _ -> },
    private val onShowDeleteDialog: ((AnimeItem, () -> Unit) -> Unit)? = null,
    private val onSeparatorDeleteDialog: ((TierSeparator, () -> Unit) -> Unit)? = null,
    private val onTierLabelChanged: ((AnimeItem, String?) -> Unit)? = null,
    private val onEnjoymentRatingRequested: (AnimeItem) -> Unit = {},
    private val onOpinionNoteRequested: (AnimeItem) -> Unit = {},
) : RecyclerView.Adapter<RecyclerView.ViewHolder>(), DragDropAdapter {

    companion object {
        private const val TYPE_TOP         = 1
        private const val TYPE_NORMAL      = 2
        private const val TYPE_TIER_HEADER = 3
        private const val TYPE_SEPARATOR   = 4

        const val TOP_LIMIT_DEFAULT  = AnimeRepository.BACKDROP_LIMIT
        const val PREFS_NAME         = "animelist_settings"
        const val KEY_BACKDROP_LIMIT = "backdrop_limit"
        const val PAYLOAD_OFFSET     = "OFFSET_CHANGED"

        val TIER_ORDER = listOf("SSS", "S", "A", "B", "C", "D", "E", "F")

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

        fun buildRows(anime: List<AnimeItem>, separators: List<TierSeparator>): List<TierRow> {
            if (separators.isNotEmpty()) {
                var rank = 0
                return TierOrder.displayOrder(anime, separators).map { row ->
                    when (row) {
                        is TierOrder.Row.Anime -> TierRow.Item(row.item, ++rank)
                        is TierOrder.Row.Sep   -> TierRow.Separator(row.sep)
                    }
                }
            }
            val byTier = anime.groupBy { it.tierLabel }
            val result = mutableListOf<TierRow>()
            for (tier in TIER_ORDER) {
                val group = byTier[tier] ?: continue
                result.add(TierRow.Header(tier))
                group.sortedBy { it.position }.forEach { result.add(TierRow.Item(it)) }
            }
            byTier[null]?.sortedBy { it.position }?.forEach { result.add(TierRow.Item(it)) }
            return result
        }

        fun rankColor(pos: Int, isRomance: Boolean = false): Int {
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

    private fun tabPrimaryColor(ctx: android.content.Context) =
        ThemeManager.primaryColorForTab(ctx, listType)

    var topLimit: Int = TOP_LIMIT_DEFAULT
    private var touchHelper: ItemTouchHelper? = null
    private var cachedGlassCardColor: Int? = null
    private var cachedGlassStrokeColor: Int? = null
    private var currentSeparators: List<TierSeparator> = emptyList()

    // ── Self-managed row list (replaces ListAdapter.currentList) ──────────────

    /** The live backing list — always in sync with what RecyclerView shows visually. */
    private val rows = mutableListOf<TierRow>()

    override fun getItemCount(): Int = rows.size

    private fun getItem(position: Int): TierRow = rows[position]

    /**
     * Replaces the displayed list using DiffUtil for smooth, correct animations.
     * Ignored during an active drag (caller should wait for [onDragComplete]).
     */
    fun setList(newList: List<TierRow>) {
        if (isDragging) return
        val oldList = rows.toList()
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize() = oldList.size
            override fun getNewListSize() = newList.size
            override fun areItemsTheSame(op: Int, np: Int): Boolean {
                val o = oldList[op]; val n = newList[np]
                return when {
                    o is TierRow.Header    && n is TierRow.Header    -> o.label == n.label
                    o is TierRow.Separator && n is TierRow.Separator -> o.sep.id == n.sep.id
                    o is TierRow.Item      && n is TierRow.Item      -> o.anime.id == n.anime.id
                    else -> false
                }
            }
            override fun areContentsTheSame(op: Int, np: Int) = oldList[op] == newList[np]
            override fun getChangePayload(op: Int, np: Int): Any? {
                val o = oldList[op]; val n = newList[np]
                if (o is TierRow.Item && n is TierRow.Item) {
                    val oa = o.anime; val na = n.anime
                    if (oa.backdropUrl != na.backdropUrl || oa.title != na.title ||
                        oa.position != na.position || oa.tierLabel != na.tierLabel) return null
                    if (oa.imageOffsetX != na.imageOffsetX || oa.imageOffsetY != na.imageOffsetY)
                        return PAYLOAD_OFFSET
                }
                return null
            }
        })
        rows.clear()
        rows.addAll(newList)
        diff.dispatchUpdatesTo(this)
    }

    fun attachTouchHelper(helper: ItemTouchHelper) { touchHelper = helper }

    // Row positions ≠ anime indexes: separator and tier-header rows sit between the anime, so any
    // "scroll to the Nth anime" or "which anime is on screen" lookup has to go through `rows`.

    /** Adapter position of the first anime row matching [predicate], or -1. */
    fun indexOfAnime(predicate: (AnimeItem) -> Boolean): Int =
        rows.indexOfFirst { it is TierRow.Item && predicate(it.anime) }

    /** The anime at [position], or the next one below it when that row is a separator/header. */
    fun animeAtOrAfter(position: Int): AnimeItem? {
        for (i in position.coerceAtLeast(0) until rows.size) {
            (rows[i] as? TierRow.Item)?.let { return it.anime }
        }
        return null
    }

    fun setItems(anime: List<AnimeItem>, separators: List<TierSeparator>) {
        currentSeparators = separators
        if (!isDragging) setList(buildRows(anime, separators))
    }

    // ── Item view types ───────────────────────────────────────────────────────

    override fun getItemViewType(position: Int): Int = when (val row = getItem(position)) {
        is TierRow.Header    -> TYPE_TIER_HEADER
        is TierRow.Separator -> TYPE_SEPARATOR
        is TierRow.Item      -> if (row.rank <= topLimit) TYPE_TOP else TYPE_NORMAL
    }

    // ── ViewHolders ───────────────────────────────────────────────────────────

    inner class TierHeaderVH(view: View) : RecyclerView.ViewHolder(view), NonDraggable {
        val tvLabel: TextView = view.findViewById(R.id.tvTierLabel)
        val tvCount: TextView = view.findViewById(R.id.tvTierCount)
    }

    inner class SeparatorVH(view: View) : RecyclerView.ViewHolder(view) {
        val viewAccent: View     = view.findViewById(R.id.viewAccent)
        val tvLabel:    TextView = view.findViewById(R.id.tvSectionTitle)
        var boundSep: TierSeparator? = null
        init {
            view.findViewById<View>(R.id.btnSearch).visibility = View.GONE
            view.findViewById<View>(R.id.btnScroll).visibility = View.GONE
            view.findViewById<ImageView>(R.id.ivSepDrag).let { handle ->
                handle.visibility = View.VISIBLE
                handle.bindAsDragHandle(this)
            }
            view.setOnLongClickListener {
                val sep = boundSep ?: return@setOnLongClickListener false
                showSeparatorMenu(view, sep); true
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
            ivDragHandle.visibility = View.VISIBLE
            ivDragHandle.bindAsDragHandle(this)
            position.setOnLongClickListener { boundItem?.let { showItemMenu(position, it) }; true }
            card.setOnLongClickListener { boundItem?.let { showItemMenu(position, it) }; true }
            val cropLambda = View.OnClickListener {
                val now = System.currentTimeMillis()
                if (now - lastClickTime < 350L) boundItem?.let { onCropRequested(it) }
                lastClickTime = now
            }
            title.setOnClickListener(cropLambda)
            backdrop.setOnClickListener(cropLambda)
            // Title and artwork fill the whole hero card and are clickable (double-tap → crop), so
            // they swallowed the long-press: on every hero row the menu only opened from the tiny
            // rank number. They forward it to the same menu as the rest of the row.
            val menuOnLongPress = View.OnLongClickListener {
                boundItem?.let { showItemMenu(position, it) }; true
            }
            title.setOnLongClickListener(menuOnLongPress)
            backdrop.setOnLongClickListener(menuOnLongPress)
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
            ivDragHandle.visibility = View.VISIBLE
            ivDragHandle.bindAsDragHandle(this)
            position.setOnLongClickListener { boundItem?.let { showItemMenu(position, it) }; true }
            card.setOnLongClickListener { boundItem?.let { showItemMenu(position, it) }; true }
        }
    }

    /**
     * Starts the drag on ACTION_DOWN. Long-press can't be used — the row's own
     * OnLongClickListener owns that gesture and opens the item menu.
     */
    @Suppress("ClickableViewAccessibility")
    private fun View.bindAsDragHandle(holder: RecyclerView.ViewHolder) {
        setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) touchHelper?.startDrag(holder)
            false
        }
    }

    private fun showItemMenu(anchor: View, item: AnimeItem) {
        RowOptionsPopup.show(
            anchor = anchor,
            title = item.title,
            accent = tabPrimaryColor(anchor.context),
            deleteLabelRes = R.string.menu_usun,
            showRename = true,
            showEnjoymentRating = true,
            showOpinionNote = true,
            onRename = { onItemRenamed(item, item.title) },
            onEnjoymentRating = { onEnjoymentRatingRequested(item) },
            onOpinionNote = { onOpinionNoteRequested(item) },
            onDelete = {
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
            },
        )
    }

    private fun showSeparatorMenu(anchor: View, sep: TierSeparator) {
        RowOptionsPopup.show(
            anchor = anchor,
            title = sep.label,
            accent = tabPrimaryColor(anchor.context),
            deleteLabelRes = R.string.menu_usun_separator,
            showRename = false,
            showEnjoymentRating = false,
            showOpinionNote = false,
            onRename = {},
            onEnjoymentRating = {},
            onOpinionNote = {},
            onDelete = {
                if (onSeparatorDeleteDialog != null) {
                    onSeparatorDeleteDialog.invoke(sep) { onSeparatorDeleted(sep) }
                } else {
                    MaterialAlertDialogBuilder(anchor.context)
                        .setTitle("Usuń separator")
                        .setMessage("Usunąć separator \"${sep.label}\"?")
                        .setPositiveButton("Usuń") { _, _ -> onSeparatorDeleted(sep) }
                        .setNegativeButton("Anuluj", null)
                        .show()
                }
            },
        )
    }

    private fun showTierPicker(anchor: View, item: AnimeItem) {
        val options = (TIER_ORDER + "Brak").toTypedArray()
        MaterialAlertDialogBuilder(anchor.context)
            .setTitle("Wybierz tier dla \"${item.title}\"")
            .setItems(options) { _, which ->
                val newTier = if (which < TIER_ORDER.size) TIER_ORDER[which] else null
                onTierLabelChanged?.invoke(item, newTier)
                val updated = rows.map { row ->
                    if (row is TierRow.Item && row.anime.id == item.id)
                        TierRow.Item(row.anime.copy(tierLabel = newTier))
                    else row
                }
                setList(buildRows(
                    updated.filterIsInstance<TierRow.Item>().map { it.anime },
                    currentSeparators
                ))
            }
            .show()
    }

    // ── Inflation ─────────────────────────────────────────────────────────────

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inf = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_TIER_HEADER -> TierHeaderVH(inf.inflate(R.layout.item_tier_label_header, parent, false))
            TYPE_SEPARATOR   -> SeparatorVH(inf.inflate(R.layout.item_section_header, parent, false))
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
        val ctx = holder.itemView.context
        val color = if (isRomance) tierColor(header.label) else tierColorThemed(header.label, ctx)
        setTieredBackground(holder.tvLabel, color)
        val count = rows.count { it is TierRow.Item && it.anime.tierLabel == header.label }
        holder.tvCount.text = "$count"
    }

    private fun bindSeparator(holder: SeparatorVH, row: TierRow.Separator) {
        holder.boundSep = row.sep
        val ctx = holder.itemView.context
        val accentColor = tabPrimaryColor(ctx)
        holder.tvLabel.setTextColor(accentColor)
        holder.tvLabel.text = row.label
        holder.viewAccent.background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(accentColor, 0x00000000.toInt())
        ).apply { cornerRadius = 3f * ctx.resources.displayMetrics.density }
    }

    /**
     * The trailing dot is what turns a floating figure into an ordinal — "2." is a
     * position in a chart, "2" is just a number that happens to sit near a title.
     * Only the tier lists use it; the watchlist keeps a bare number inside its pill,
     * where a dot would collide with the pill's right edge.
     */
    private fun rankLabel(rank: Int): String = "$rank."

    /**
     * Only the colour. The background belongs to the layout: plain rows show a
     * bare tabular number, the hero card shows a pill because its number sits
     * on artwork.
     */
    private fun applyRankBadge(view: TextView, rank: Int, ctx: android.content.Context) {
        val color = if (isRomance) {
            val p = tabPrimaryColor(ctx)
            when {
                rank == 1  -> RANK_GOLD
                rank <= 3  -> p
                rank <= 10 -> Color.argb(200, Color.red(p), Color.green(p), Color.blue(p))
                else       -> Color.argb(150, Color.red(p), Color.green(p), Color.blue(p))
            }
        } else {
            rankColor(rank, false)
        }
        view.setTextColor(color)
    }

    private fun tierColorThemed(label: String, ctx: android.content.Context): Int {
        val primary = ThemeManager.primaryColor(ctx)
        val dim     = ThemeManager.primaryDimColor(ctx)
        return when (label) {
            "SSS" -> primary
            "S"   -> blendColors(primary, dim, 0.85f)
            "A"   -> blendColors(primary, dim, 0.65f)
            "B"   -> blendColors(primary, dim, 0.48f)
            "C"   -> blendColors(primary, dim, 0.34f)
            "D"   -> blendColors(primary, dim, 0.22f)
            "E"   -> blendColors(primary, dim, 0.12f)
            "F"   -> dim
            else  -> dim
        }
    }

    private fun blendColors(c1: Int, c2: Int, ratio: Float): Int {
        val inv = 1f - ratio
        return Color.rgb(
            (Color.red(c1)   * ratio + Color.red(c2)   * inv).toInt(),
            (Color.green(c1) * ratio + Color.green(c2) * inv).toInt(),
            (Color.blue(c1)  * ratio + Color.blue(c2)  * inv).toInt()
        )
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

    private fun bindTop(holder: TopVH, row: TierRow.Item) {
        val item = row.anime
        holder.boundItem = item
        holder.card.scaleX = 1f; holder.card.scaleY = 1f; holder.card.alpha = 1f
        holder.card.setCardElevationDp(CardDepth.HERO_DP)
        if (cachedGlassCardColor == null) {
            cachedGlassCardColor   = ThemeManager.glassCardColor(holder.card.context)
            cachedGlassStrokeColor = ThemeManager.glassStrokeColor(holder.card.context)
        }
        holder.card.setCardBackgroundColor(cachedGlassCardColor!!)
        holder.card.strokeColor = cachedGlassStrokeColor!!
        holder.position.text = rankLabel(row.rank)
        holder.title.text    = item.title
        applyRankBadge(holder.position, row.rank, holder.itemView.context)
        holder.tvTierBadge.visibility = View.GONE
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
        if (imageSource == holder.lastImageSource) return
        holder.lastImageSource = imageSource
        holder.backdrop.load(imageSource) {
            placeholder(R.drawable.bg_backdrop_placeholder)
            error(R.drawable.bg_backdrop_placeholder)
            size(coil.size.ViewSizeResolver(holder.backdrop))
            target(
                onSuccess = { drawable ->
                    holder.backdrop.setImageDrawable(drawable)
                    holder.backdrop.applyMatrix()
                },
                onError = { error -> holder.backdrop.setImageDrawable(error) }
            )
        }
    }

    /**
     * FIX (Bug 2 — romance color lost after drag):
     * Always apply card background on every bind. The old `card.tag == null` guard
     * skipped re-applying colors after the first bind, but DragDropCallback.clearView()
     * overwrites every dragged card's background with the non-romance glass color (it has
     * no knowledge of the adapter's romance state). After a drag the tag was already set,
     * so the next bind silently skipped restoring the romance pink — permanently.
     * Removing the guard is safe: the color lookups are cheap and `cachedGlassCardColor`
     * still caches the result for the non-romance path.
     */
    private fun bindNormal(holder: NormalVH, row: TierRow.Item) {
        val item = row.anime
        holder.boundItem = item
        holder.card.scaleX = 1f; holder.card.scaleY = 1f; holder.card.alpha = 1f
        holder.card.setCardElevationDp(CardDepth.GLASS_DP)
        if (cachedGlassCardColor == null) {
            cachedGlassCardColor   = ThemeManager.glassCardColor(holder.card.context)
            cachedGlassStrokeColor = ThemeManager.glassStrokeColor(holder.card.context)
        }
        holder.card.setCardBackgroundColor(cachedGlassCardColor!!)
        holder.card.strokeColor = cachedGlassStrokeColor!!
        holder.position.text = rankLabel(row.rank)
        holder.title.text    = item.title
        applyRankBadge(holder.position, row.rank, holder.itemView.context)
        holder.tvTierBadge.visibility = View.GONE
    }

    // ── DragDropAdapter ───────────────────────────────────────────────────────

    private var isDragging   = false
    private var draggingItem: AnimeItem? = null

    override fun onDragStarted(position: Int) {
        if (isDragging) return
        val row = rows.getOrNull(position) ?: return
        if (row is TierRow.Header) return
        isDragging   = true
        draggingItem = if (row is TierRow.Item) row.anime else null
    }

    /**
     * FIX (Bug 1 — double animation / shake):
     * `rows` is updated in-place here, keeping it always in sync with the
     * RecyclerView's visual layout. When [onDragComplete] is called, `rows`
     * already reflects the correct final order, so we only need to update
     * item content (no move notifications → no animation replay).
     */
    override fun onItemMove(from: Int, to: Int) {
        if (!isDragging) onDragStarted(from)
        if (from < 0 || to < 0 || from >= rows.size || to >= rows.size) return
        if (rows[from] is TierRow.Header) return
        val moved = rows.removeAt(from)
        rows.add(to, moved)
        notifyItemMoved(from, to)
    }

    override fun onItemSwiped(position: Int) {
        val row = rows.getOrNull(position) ?: return
        if (row is TierRow.Item) onItemDeleted(row.anime)
    }

    /**
     * Called once when the drag gesture fully ends.
     * `rows` is already in the correct visual order from [onItemMove].
     * We only recompute positions/tiers/ranks and call [notifyItemRangeChanged]
     * — content-only update, no move events, no animation jank.
     */
    override fun onDragComplete() {
        val item = draggingItem
        isDragging   = false
        draggingItem = null

        var currentTier: String? = null
        var posCounter = 1
        val newAnime      = mutableListOf<AnimeItem>()
        val newSeparators = mutableListOf<TierSeparator>()

        for (row in rows) {
            when (row) {
                is TierRow.Header    -> currentTier = row.label
                is TierRow.Separator -> {
                    currentTier = row.sep.label
                    newSeparators.add(row.sep.copy(position = posCounter++))
                }
                is TierRow.Item -> newAnime.add(
                    row.anime.copy(position = posCounter++, tierLabel = currentTier)
                )
            }
        }

        val oldPos = item?.position
        val newPos = newAnime.firstOrNull { it.id == item?.id }?.position
        if (oldPos != null && newPos != null && oldPos != newPos) onHistoryMove(item, oldPos, newPos)

        currentSeparators = newSeparators
        val newRows = buildRows(newAnime, newSeparators)
        rows.clear()
        rows.addAll(newRows)
        notifyItemRangeChanged(0, rows.size)

        onOrderChanged(newAnime, newSeparators)
    }

    fun updateItems(anime: List<AnimeItem>, separators: List<TierSeparator> = currentSeparators) {
        setItems(anime, separators)
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        if (holder is TopVH) holder.lastImageSource = null
    }

    init { setHasStableIds(true) }

    override fun getItemId(position: Int): Long = when (val row = rows.getOrNull(position)) {
        is TierRow.Header    -> row.label.hashCode().toLong() or (3L shl 32)
        is TierRow.Separator -> row.sep.id or (2L shl 32)
        // Pre-insert items have id=0; mix in title hash + position so they don't all collide.
        is TierRow.Item      -> if (row.anime.id == 0L) {
            (row.anime.title.hashCode().toLong() and 0xFFFFFFFFL or
                ((row.anime.position.toLong() and 0xFFFFL) shl 32) or
                (1L shl 48))
        } else {
            row.anime.id or (1L shl 32)
        }
        null                 -> RecyclerView.NO_ID
    }
}
