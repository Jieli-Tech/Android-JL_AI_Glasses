package com.jieli.ai.glasses.ui.ai.adapter

import android.content.Context
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.ai.AIRecordItem

/**
 * AI录音列表适配器
 *
 * @author zhanghuanming
 * @create 2026/8/6
 * @note 使用 BaseQuickAdapter 适配录音记录列表
 */
class AIRecordAdapter(
    private val onTranscribeClick: (AIRecordItem) -> Unit = {},
    private val onItemClick: (AIRecordItem) -> Unit = {}
) : BaseQuickAdapter<AIRecordItem, QuickViewHolder>() {

    /** 当前选中项ID集合 */
    val selectedIds: MutableSet<String> = mutableSetOf()

    /** 是否处于多选模式 */
    var isMultiSelectMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (!value) {
                    selectedIds.clear()
                }
                notifyDataSetChanged()
            }
        }

    override fun onBindViewHolder(
        holder: QuickViewHolder,
        position: Int,
        item: AIRecordItem?
    ) {
        if (item == null) return

        holder.setText(R.id.tvName, item.name)
        holder.setText(R.id.tvDate, item.date)

        val btnAction = holder.getView<TextView>(R.id.btnAction)
        val ivPlay = holder.getView<ImageView>(R.id.ivPlay)
        val ivChooseState = holder.getView<ImageView>(R.id.ivChooseState)

        if (isMultiSelectMode) {
            // 多选模式：隐藏操作按钮和播放图标，显示选择状态图标
            btnAction.visibility = android.view.View.GONE
            ivPlay.visibility = android.view.View.GONE
            ivChooseState.visibility = android.view.View.VISIBLE
            ivChooseState.setImageResource(
                if (isSelected(item.id)) R.drawable.ic_choose_sel
                else R.drawable.ic_choose_nor
            )
        } else {
            // 普通模式：隐藏选择状态图标，显示操作按钮
            ivChooseState.visibility = android.view.View.GONE
            if (item.hasTranscription) {
                btnAction.visibility = android.view.View.GONE
                ivPlay.visibility = android.view.View.VISIBLE
            } else {
                btnAction.visibility = android.view.View.VISIBLE
                ivPlay.visibility = android.view.View.GONE
                btnAction.setOnClickListener {
                    onTranscribeClick(item)
                }
            }
        }

        holder.itemView.setOnClickListener {
            onItemClick(item)
        }
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_ai_record, parent)

    /**
     * 切换某条记录的选择状态
     */
    fun toggleSelection(id: String) {
        if (isSelected(id)) {
            selectedIds.remove(id)
        } else {
            selectedIds.add(id)
        }
        notifyDataSetChanged()
    }

    /**
     * 全选
     */
    fun selectAll() {
        selectedIds.clear()
        items.forEach { selectedIds.add(it.id) }
        notifyDataSetChanged()
    }

    /**
     * 全不选
     */
    fun deselectAll() {
        selectedIds.clear()
        notifyDataSetChanged()
    }

    /**
     * 判断是否被选中
     */
    fun isSelected(id: String): Boolean = selectedIds.contains(id)

    /**
     * 当前选中数量
     */
    fun getSelectedCount(): Int = selectedIds.size
}
