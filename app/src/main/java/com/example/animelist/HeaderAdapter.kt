package com.example.animelist

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView

class HeaderAdapter(
    private val layoutRes: Int,
    private val stableId: Long,
    private val onBind: (View) -> Unit
) : RecyclerView.Adapter<HeaderAdapter.VH>() {

    init { setHasStableIds(true) }

    inner class VH(view: View) : RecyclerView.ViewHolder(view)

    override fun getItemId(position: Int): Long = stableId

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(layoutRes, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        onBind(holder.itemView)
    }

    override fun getItemCount() = 1
}
