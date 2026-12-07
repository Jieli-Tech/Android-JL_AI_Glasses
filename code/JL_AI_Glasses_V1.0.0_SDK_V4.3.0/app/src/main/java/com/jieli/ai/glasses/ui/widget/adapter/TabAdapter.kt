package com.jieli.ai.glasses.ui.widget.adapter

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.translation.TabData

/**
 * TabAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/21 16:06
 * note: 标签页适配器
 *
 * 横排 Tab 的通用实现（配合 `item_tab` 布局与 `rvTab` 使用），翻译记录、日程提醒与相册共用。
 * 放在 `ui/widget/adapter` 而不是某个功能包下，就是为了避免功能之间互相依赖。
 */
class TabAdapter : BaseQuickAdapter<TabData, QuickViewHolder>() {

    /** 选中项 */
    var selectedItem: TabData? = null
        @SuppressLint("NotifyDataSetChanged")
        set(value) {
            if (value != field) {
                field = value
                notifyDataSetChanged()
            }
        }

    fun isSelectedItem(item: TabData?): Boolean = selectedItem != null && selectedItem == item

    override fun onBindViewHolder(
        holder: QuickViewHolder,
        position: Int,
        item: TabData?
    ) {
        if (null == item) return
        val isSelectedItem = isSelectedItem(item)
        holder.getView<TextView>(R.id.btnTab).apply {
            text = item.name
            setTextColor(
                ContextCompat.getColor(
                    context,
                    if (isSelectedItem) R.color.white_E6FFFFFF else R.color.black_CC000000
                )
            )
            setBackgroundResource(
                if (isSelectedItem) R.drawable.bg_btn_c25_blue_gray_selector else R.drawable.bg_btn_c25_gray_white_selector
            )
        }
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_tab, parent)
}