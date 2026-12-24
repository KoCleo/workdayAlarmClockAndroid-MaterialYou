package com.zyyme.workdayalarmclock

import android.graphics.Color
import android.util.TypedValue
import androidx.core.view.ViewCompat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView

/** 待播放列表适配器：DeskActivity 和 ClockActivity 共用 */
class PlayQueueAdapter(
    private val textSizeSp: Float = 15f,
    private val onClick: (PlayQueueItem) -> Unit
) : RecyclerView.Adapter<PlayQueueAdapter.Holder>() {

    private var items: List<PlayQueueItem> = emptyList()
    private var firstIndex = 0
    private var ink = Color.WHITE
    private var selectedFill = Color.TRANSPARENT
    private var selectedInk = Color.WHITE

    fun setPalette(ink: Int, selectedFill: Int, selectedInk: Int) {
        if (this.ink == ink && this.selectedFill == selectedFill && this.selectedInk == selectedInk) return
        this.ink = ink
        this.selectedFill = selectedFill
        this.selectedInk = selectedInk
        notifyDataSetChanged()
    }

    init {
        // 稳定 ID 让 RecyclerView 默认的 item 动画在列表刷新/高亮切换时生效
        setHasStableIds(true)
    }

    fun submit(list: List<PlayQueueItem>, first: Int) {
        if (list == items && first == firstIndex) return
        val oldItems = items
        val oldFirst = firstIndex
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldItems.size
            override fun getNewListSize(): Int = list.size
            override fun areItemsTheSame(oldPosition: Int, newPosition: Int): Boolean =
                oldItems[oldPosition].index == list[newPosition].index
            override fun areContentsTheSame(oldPosition: Int, newPosition: Int): Boolean {
                val old = oldItems[oldPosition]
                val new = list[newPosition]
                return old == new && (old.index == oldFirst) == (new.index == first)
            }
        })
        items = list
        firstIndex = first
        // Diff updates keep the RecyclerView anchor stable while pages load or the current
        // row moves; notifyDataSetChanged used to jump back to the first loaded row.
        diff.dispatchUpdatesTo(this)
    }

    override fun getItemCount(): Int = items.size

    override fun getItemId(position: Int): Long = items[position].index.toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_queue_row, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val current = item.index == firstIndex
        holder.name.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        holder.name.text = item.name.trim().ifEmpty { "歌曲 #${item.index + 1}" }
        holder.name.visibility = View.VISIBLE
        holder.name.alpha = 1f
        holder.name.isSelected = current
        val ink = if (current) selectedInk else this.ink
        holder.name.setTextColor(ink)
        ViewCompat.setBackground(holder.name, holder.name.context.materialStateLayer(
            if (current) selectedFill else Color.TRANSPARENT, ink, 0))
        holder.name.isFocusable = true
        holder.name.paint.isFakeBoldText = current
        // 正在播放的那条在右侧显示收藏红心
        holder.like.visibility = if (current) View.VISIBLE else View.GONE
        holder.like.setOnClickListener(if (current) {
            object : View.OnClickListener {
                override fun onClick(v: View?) {
                    MeService.me?.toGo("like")
                    Toast.makeText(holder.itemView.context, "收藏成功", Toast.LENGTH_SHORT).show()
                }
            }
        } else {
            null
        })
        holder.itemView.setOnClickListener { onClick(item) }
    }

    class Holder(root: View) : RecyclerView.ViewHolder(root) {
        val name: TextView = root.findViewById(R.id.tv_queue_name)
        val like: ImageView = root.findViewById(R.id.iv_queue_like)
    }
}
