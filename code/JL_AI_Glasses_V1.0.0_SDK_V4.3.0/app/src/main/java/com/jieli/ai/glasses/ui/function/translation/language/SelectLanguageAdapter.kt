package com.jieli.ai.glasses.ui.function.translation.language

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.translation.LanguageItem
import com.jieli.ai.glasses.util.hide
import com.jieli.ai.glasses.util.show

/**
 * SelectLanguageAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/11 14:04
 * note: 选择语言适配器
 */
class SelectLanguageAdapter : BaseQuickAdapter<LanguageItem, QuickViewHolder>() {

    /**
     * 选择语言
     */
    var selectedItem: LanguageItem? = null
        @SuppressLint("NotifyDataSetChanged")
        set(value) {
            if (value != field) {
                field = value
                notifyDataSetChanged()

                val position = items.indexOf(value)
                val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
                val firstVisible = layoutManager.findFirstVisibleItemPosition()
                val lastVisible = layoutManager.findLastVisibleItemPosition()
                // 选中语言不在显示范围内时，滑动到选中语言位置
                if (position !in firstVisible..lastVisible) {
                    recyclerView.smoothScrollToPosition(position)
                }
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
        holder.getView<TextView>(R.id.tvLetterHeader).let {
            it.text = item.firstLetter
            if (item.isShowLetter) it.show() else it.hide()
        }
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_language_row, parent)
}