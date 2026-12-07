package com.jieli.ai.glasses.ui.function.gesture.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.jieli.ai.glasses.databinding.ItemTrackpadGestureBinding
import com.jieli.ai.glasses.databinding.ItemTrackpadGestureTipBinding

/**
 * 手势列表项
 */
sealed class GestureItem {
    /**
     * 手势选项
     *
     * @param title     手势名称
     * @param value     手势对应功能
     * @param showArrow 是否展示右侧箭头（可点击设置）
     */
    data class Gesture(
        val title: String,
        val value: String,
        val hint: String? = null,
        val showArrow: Boolean = false
    ) : GestureItem()

    /** 说明文字 */
    data class Tip(val text: String) : GestureItem()
}

/**
 *
 * @ClassName:      GestureAdapter
 * @Description:     手势选项列表适配器
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/8/19
 */
class GestureAdapter(
    private var items: List<GestureItem> = emptyList(),
    private val onSelectClick: ((GestureItem.Gesture) -> Unit)? = null
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        private const val TYPE_GESTURE = 0
        private const val TYPE_TIP = 1
    }

    fun submitItems(newItems: List<GestureItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int {
        return when (items[position]) {
            is GestureItem.Gesture -> TYPE_GESTURE
            is GestureItem.Tip -> TYPE_TIP
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_TIP) {
            TipViewHolder(ItemTrackpadGestureTipBinding.inflate(inflater, parent, false))
        } else {
            GestureViewHolder(ItemTrackpadGestureBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is GestureItem.Gesture -> (holder as GestureViewHolder).bind(item)
            is GestureItem.Tip -> (holder as TipViewHolder).bind(item)
        }
    }

    override fun getItemCount(): Int = items.size

    private inner class GestureViewHolder(private val binding: ItemTrackpadGestureBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: GestureItem.Gesture) {
            binding.tvTitle.text = item.title
            binding.tvValue.text = item.value
            binding.ivArrow.visibility = if (item.showArrow) View.VISIBLE else View.GONE
            binding.root.isClickable = item.showArrow
            binding.root.setOnClickListener {
                if (item.showArrow) {
                    onSelectClick?.invoke(item)
                }
            }
            // hint 默认隐藏，仅当有内容时展示
            val hint = item.hint
            if (hint.isNullOrEmpty()) {
                binding.tvHint.visibility = View.GONE
            } else {
                binding.tvHint.visibility = View.VISIBLE
                binding.tvHint.text = hint
            }
        }
    }

    private inner class TipViewHolder(private val binding: ItemTrackpadGestureTipBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: GestureItem.Tip) {
            binding.tvTip.text = item.text
        }
    }
}
