package com.jieli.ai.glasses.ui.function.translation.language

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R

/**
 * LanguageIndexAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/11 14:35
 * note: 语言索引适配器
 */
class LanguageIndexAdapter : BaseQuickAdapter<String, QuickViewHolder>() {

    /**
     * 选择索引
     */
    var selectedItem: String? = null
        @SuppressLint("NotifyDataSetChanged")
        set(value) {
            if (value != field) {
                field = value
                notifyDataSetChanged()
            }
        }

    fun isSelectedItem(index: String?): Boolean = selectedItem != null && selectedItem == index

    override fun onBindViewHolder(
        holder: QuickViewHolder,
        position: Int,
        item: String?
    ) {
        if (item == null) return
        val isSelectedItem = isSelectedItem(item)
        holder.setText(R.id.tvIndex, item)
        holder.setTextColorRes(
            R.id.tvIndex, if (isSelectedItem) {
                R.color.blue_3D9AFF
            } else {
                R.color.black_CC000000
            }
        )
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_language_index, parent)
}