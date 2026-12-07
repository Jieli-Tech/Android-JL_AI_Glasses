package com.jieli.ai.glasses.ui.function.translation.language

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.translation.LanguageItem

/**
 * CommonLanguageAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/11 14:24
 * note: 通用语言适配器
 */
class CommonLanguageAdapter : BaseQuickAdapter<LanguageItem, QuickViewHolder>() {

    /**
     * 选择语言
     */
    var selectedItem: LanguageItem? = null
        @SuppressLint("NotifyDataSetChanged")
        set(value) {
            if (value != field) {
                field = value
                notifyDataSetChanged()
            }
        }

    /**
     * 是否选中语言
     */
    fun isSelectedItem(item: LanguageItem?): Boolean = selectedItem != null && selectedItem == item

    fun setSelectedItemByCode(code: String) {
        val item = items.firstOrNull { it.code == code } ?: return
        selectedItem = item
    }

    override fun onBindViewHolder(
        holder: QuickViewHolder,
        position: Int,
        item: LanguageItem?
    ) {
        if (item == null) return
        val isSelectedItem = isSelectedItem(item)
        holder.setText(R.id.tvLanguageName, item.name)
        holder.setTextColorRes(
            R.id.tvLanguageName, if (isSelectedItem) {
                R.color.blue_3D9AFF
            } else {
                R.color.text_color
            }
        )
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_common_language, parent)
}