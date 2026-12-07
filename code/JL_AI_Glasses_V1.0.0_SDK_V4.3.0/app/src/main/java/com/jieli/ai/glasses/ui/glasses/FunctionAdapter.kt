package com.jieli.ai.glasses.ui.glasses

import android.content.Context
import android.view.ViewGroup
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.device.FunctionItem

/**
 * FunctionAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/5 9:54
 * note: 功能适配器
 */
class FunctionAdapter : BaseQuickAdapter<FunctionItem, QuickViewHolder>() {

    override fun onBindViewHolder(
        holder: QuickViewHolder,
        position: Int,
        item: FunctionItem?
    ) {
        if (item == null) return
        holder.setText(R.id.tvTitle, item.name)
        item.iconRes?.let {
            holder.setImageResource(R.id.ivImage, it)
        }
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_func, parent)
}