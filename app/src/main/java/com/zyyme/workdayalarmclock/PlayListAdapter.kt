package com.zyyme.workdayalarmclock

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.core.content.ContextCompat

/** 独立播放列表页的适配器：每行可聚焦，方便按键机上下浏览、确认键切歌 */
class PlayListAdapter(
    private val onClick: (PlayQueueItem) -> Unit
) : RecyclerView.Adapter<PlayListAdapter.Holder>() {

    private var items: List<PlayQueueItem> = emptyList()
    private var firstIndex = 0

    init {
        setHasStableIds(true)
    }

    fun submit(list: List<PlayQueueItem>, first: Int) {
        if (list == items && first == firstIndex) return
        items = list
        firstIndex = first
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun getItemId(position: Int): Long = items[position].index.toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_playlist_row, parent, false)
        return Holder(view as TextView)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val current = item.index == firstIndex
        holder.name.text = item.name.trim().ifEmpty { "歌曲 #${item.index + 1}" }
        holder.name.visibility = View.VISIBLE
        holder.name.alpha = 1f
        holder.name.isSelected = current
        holder.name.setTextColor(ContextCompat.getColor(
            holder.name.context,
            if (current) R.color.playlist_row_text_current else R.color.playlist_row_text_normal
        ))
        holder.name.paint.isFakeBoldText = current
        holder.name.setOnClickListener { onClick(item) }
    }

    override fun onViewRecycled(holder: Holder) {
        holder.name.setOnClickListener(null)
        super.onViewRecycled(holder)
    }

    class Holder(val name: TextView) : RecyclerView.ViewHolder(name)
}
