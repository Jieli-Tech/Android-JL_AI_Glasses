package com.jieli.ai.glasses.ui.widget.dialog.select

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R

/**
 * SelectParamAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/5 15:02
 * note: 选择参数适配器
 */
class SelectParamAdapter : BaseQuickAdapter<SelectParam, QuickViewHolder>() {

    /**
     * 选择Item
     */
    var selectedItem: SelectParam? = null
        @SuppressLint("NotifyDataSetChanged")
        set(value) {
            if (value != field) {
                field = value
                notifyDataSetChanged()
            }
        }

    override fun onBindViewHolder(
        holder: QuickViewHolder,
        position: Int,
        item: SelectParam?
    ) {
        if (item == null) return
        val isSelectedItem = isSelectedItem(item)
        holder.setText(R.id.tvName, item.name)
        holder.setTextColorRes(
            R.id.tvName, if (isSelectedItem) {
                R.color.blue_3D9AFF
            } else {
                R.color.text_color
            }
        )
        holder.setGone(R.id.ivStatus, !isSelectedItem)
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_select_param, parent)

    fun isSelectedItem(item: SelectParam): Boolean = selectedItem != null && selectedItem == item
}