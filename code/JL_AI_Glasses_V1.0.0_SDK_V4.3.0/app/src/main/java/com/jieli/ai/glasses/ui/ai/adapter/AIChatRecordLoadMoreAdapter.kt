package com.jieli.ai.glasses.ui.ai.adapter

import android.view.ViewGroup
import com.chad.library.adapter.base.loadState.LoadState
import com.chad.library.adapter.base.loadState.leading.LeadingLoadStateAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R

/**
 * AIChatRecordLoadMoreAdapter - AI对话记录「加载更早记录」状态适配器
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 对话记录列表首部的加载状态提示(加载中…)
 * @since 2026/9/2
 */
class AIChatRecordLoadMoreAdapter : LeadingLoadStateAdapter<QuickViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, loadState: LoadState): QuickViewHolder {
        return QuickViewHolder(R.layout.item_chat_loading, parent)
    }

    override fun onBindViewHolder(holder: QuickViewHolder, loadState: LoadState) {
        // 该行仅在加载中显示, 无需按状态更新样式
    }

    override fun getStateViewType(loadState: LoadState): Int = R.layout.item_chat_loading

    /**
     * 仅在「加载中」时作为列表项显示 (不显示错误态)
     */
    override fun displayLoadStateAsItem(loadState: LoadState): Boolean {
        return loadState is LoadState.Loading
    }
}
