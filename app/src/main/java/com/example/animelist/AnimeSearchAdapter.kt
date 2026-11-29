package com.example.animelist

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import coil.load

class AnimeSearchAdapter(
    private val accent: Int,
    private val onSelected: (AnimeSearchResult) -> Unit
) : ListAdapter<AnimeSearchResult, AnimeSearchAdapter.VH>(Diff()) {

    private var selectedId: Int? = null

    /** A new result list starts unselected — the old highlight must not carry over. */
    override fun submitList(list: List<AnimeSearchResult>?) {
        selectedId = null
        super.submitList(list)
    }

    inner class VH(view: View) : RecyclerView.ViewHolder(view) {
        val poster:   ImageView = view.findViewById(R.id.ivPoster)
        val titleEn:  TextView  = view.findViewById(R.id.tvTitleEn)
        val titleJp:  TextView  = view.findViewById(R.id.tvTitleJp)
        val episodes: TextView  = view.findViewById(R.id.tvEpisodes)
        val year:     TextView  = view.findViewById(R.id.tvYear)
        val status:   TextView  = view.findViewById(R.id.tvStatus)
        val score:    TextView  = view.findViewById(R.id.tvScore)

        init {
            itemView.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val item = getItem(pos)
                val prev = currentList.indexOfFirst { it.malId == selectedId }
                selectedId = item.malId
                notifyItemChanged(pos)
                if (prev != -1 && prev != pos) notifyItemChanged(prev)
                onSelected(item)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_search_result, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)

        // Selection highlight
        val card = holder.itemView as MaterialCardView
        val ctx = holder.itemView.context
        val density = ctx.resources.displayMetrics.density
        val selected = item.malId == selectedId
        card.strokeColor = if (selected) accent else ThemeManager.glassStrokeColor(ctx)
        card.strokeWidth = ((if (selected) 2 else 1) * density).toInt()
        card.setCardBackgroundColor(
            if (selected) ColorUtils.setAlphaComponent(accent, 38)
            else ThemeManager.glassCardColor(ctx)
        )

        holder.titleEn.text = item.titleEn.ifBlank { item.titleJp }
        holder.titleJp.text = item.titleJp.takeIf { it.isNotBlank() && it != item.titleEn } ?: ""
        holder.titleJp.visibility = if (holder.titleJp.text.isNotEmpty()) View.VISIBLE else View.GONE

        // Episodes + duration
        val epsText = buildString {
            if (item.episodes != null) append("${item.episodes} ${if (item.isManga) "rozdz." else "ep"}")
            if (item.durationMin != null) {
                if (isNotEmpty()) append(" · ")
                append("${item.durationMin}min")
            }
        }
        holder.episodes.text = epsText
        holder.episodes.visibility = if (epsText.isNotEmpty()) View.VISIBLE else View.GONE

        holder.year.text = item.year?.toString() ?: ""
        holder.year.visibility = if (item.year != null) View.VISIBLE else View.GONE

        // Status label — show only for airing
        val airing = item.status.equals("Currently Airing", ignoreCase = true)
        holder.status.text = if (airing) "NA BIEŻĄCO" else ""
        holder.status.visibility = if (airing) View.VISIBLE else View.GONE

        // Score
        holder.score.text = if (item.score != null) "★ ${"%.1f".format(item.score)}" else ""
        holder.score.visibility = if (item.score != null) View.VISIBLE else View.GONE

        // Poster image
        if (!item.imageUrl.isNullOrEmpty()) {
            holder.poster.load(item.imageUrl) {
                placeholder(R.drawable.bg_backdrop_placeholder)
                error(R.drawable.bg_backdrop_placeholder)
            }
        } else {
            holder.poster.setImageResource(R.drawable.bg_backdrop_placeholder)
        }
    }

    class Diff : DiffUtil.ItemCallback<AnimeSearchResult>() {
        override fun areItemsTheSame(a: AnimeSearchResult, b: AnimeSearchResult) = a.malId == b.malId
        override fun areContentsTheSame(a: AnimeSearchResult, b: AnimeSearchResult) = a == b
    }
}
