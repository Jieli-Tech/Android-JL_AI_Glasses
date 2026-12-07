package com.jieli.ai.glasses.ui.ai.adapter

import android.content.Context
import android.view.ViewGroup
import com.chad.library.adapter.base.BaseSingleItemAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R

/**
 * AIChatRecordFooterAdapter
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc AI对话记录尾部适配器
 * @since 2026/9/2
 */
class AIChatRecordFooterAdapter : BaseSingleItemAdapter<Unit, QuickViewHolder>() {

    override fun onCreateViewHolder(
        context: Context, parent: ViewGroup, viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_chat_footer, parent)

    override fun onBindViewHolder(holder: QuickViewHolder, item: Unit?) {
        // 固定文案, 无需绑定数据
    }
}
