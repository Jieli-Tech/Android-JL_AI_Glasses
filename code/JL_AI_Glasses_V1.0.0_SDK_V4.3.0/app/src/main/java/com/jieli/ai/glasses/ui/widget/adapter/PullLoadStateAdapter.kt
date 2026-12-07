package com.jieli.ai.glasses.ui.widget.adapter

import android.view.ViewGroup
import com.chad.library.adapter.base.loadState.LoadState
import com.chad.library.adapter.base.loadState.leading.LeadingLoadStateAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R

/**
 * PullLoadStateAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/9/29
 * note: 列表的「下拉加载」首项（相册、AI 录音等分页列表共用）
 *
 * 与 [LoadMoreStateAdapter] 对称：那个挂尾、这个挂头，都由 BRVAH 的 LoadState 适配器承载「加载中」
 * 这一项，列表页不必自己写滚动监听。下拉要拉的是**设备端文件**，所以加载中的样式复用页脚那套
 * （`item_load_state_loading`），视觉与上拉一致。
 *
 * **触发不走基类的自动机制**：那个机制挂在「首个内容项 attach 到窗口」上，进页面、数据变化后重新
 * 布局都会命中，拦不干净就会每次进页面都去查一遍设备端；而列表已经在顶部时 RecyclerView 根本不滚动，
 * 那个信号也表达不了「用户正在下拉」。所以页面把 `isAllowLoading()` 恒置 false，改由自己的下拉手势
 * 识别调用 [invokeLoad]——这里只负责状态机与「加载中」这一项的显隐。
 */
class PullLoadStateAdapter : LeadingLoadStateAdapter<QuickViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, loadState: LoadState): QuickViewHolder =
        QuickViewHolder(R.layout.item_load_state_loading, parent)

    override fun onBindViewHolder(holder: QuickViewHolder, loadState: LoadState) {
        //该行只在加载中出现，无需按状态更新样式
    }

    override fun getStateViewType(loadState: LoadState): Int = R.layout.item_load_state_loading

    /**
     * 只在「加载中」时作为列表项显示
     */
    override fun displayLoadStateAsItem(loadState: LoadState): Boolean =
        loadState is LoadState.Loading
}
