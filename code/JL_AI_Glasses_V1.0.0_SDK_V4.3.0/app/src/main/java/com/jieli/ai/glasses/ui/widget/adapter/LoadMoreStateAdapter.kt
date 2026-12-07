package com.jieli.ai.glasses.ui.widget.adapter

import android.view.ViewGroup
import com.chad.library.adapter.base.loadState.LoadState
import com.chad.library.adapter.base.loadState.trailing.TrailingLoadStateAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R

/**
 * LoadMoreStateAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/9/28
 * note: 列表的「上拉加载」页脚（相册、AI 录音等分页列表共用）
 *
 * 「加载中」与「已到底」不作为内容项，改由 BRVAH 的 [TrailingLoadStateAdapter] 承担：它挂在
 * ConcatAdapter 的最后，**滚到可见时会自动回调 [OnTrailingListener.onLoad]**，因此列表页不必再
 * 自己写滚动监听。
 *
 * 布局是通用的两个（`item_load_state_loading` / `item_load_state_no_more`），与具体业务无关。
 */
class LoadMoreStateAdapter(
    onLoad: () -> Unit,
    onRetry: () -> Unit,
    /**
     * 是否允许继续加载
     *
     * 编辑模式传 false：那时只操作已加载的条目，不该再往列表里补数据（列表一变长，勾选范围
     * 就跟着变，用户根本没法确定自己选了多少）。
     */
    canLoad: () -> Boolean = { true },
) : TrailingLoadStateAdapter<QuickViewHolder>() {

    companion object {

        /**
         * 加载中
         */
        private const val TYPE_LOADING = 0

        /**
         * 已到底 / 失败（共用「没有更多」那套布局，只有一个文本，复用安全）
         */
        private const val TYPE_END = 1
    }

    init {
        setOnLoadMoreListener(object : OnTrailingListener {
            override fun onLoad() {
                onLoad.invoke()
            }

            override fun onFailRetry() {
                onRetry.invoke()
            }

            /**
             * 基类在 [loadAction] 里先问这里，false 就直接返回——自动补页与 `checkPreload` 一起被挡住
             */
            override fun isAllowLoading(): Boolean = canLoad.invoke()
        })
    }

    /**
     * 每个状态给一个**不同的 viewType**
     *
     * 基类默认恒返回 0，RecyclerView 就会跨状态复用同一个 holder —— 加载中与已到底用的是两套布局，
     * 复用会拿着加载圈那套去 setText「没有更多」，直接找不到控件。
     */
    override fun getStateViewType(loadState: LoadState): Int = when (loadState) {
        is LoadState.Loading -> TYPE_LOADING
        else -> TYPE_END
    }

    /**
     * 只在「加载中 / 失败重试 / 已到底」三种状态下显示页脚
     *
     * 基类对 `NotLoading(还有数据)` 也返回 true——它假设你会用 `preloadSize` 让页脚常驻当触发器。
     * 但页脚只有「加载中」和「已到底」两套布局，常驻就会把「还有数据」渲染成「全部加载完成」，
     * 文案是错的。这里收掉那一档：预加载由 `checkPreload`（最后一个内容项 attach 时触发）负责，
     * 不需要页脚常驻。
     */
    override fun displayLoadStateAsItem(loadState: LoadState): Boolean =
        loadState is LoadState.Loading ||
                loadState is LoadState.Error ||
                (loadState is LoadState.NotLoading && loadState.endOfPaginationReached)

    override fun onCreateViewHolder(parent: ViewGroup, loadState: LoadState): QuickViewHolder =
        when (loadState) {
            is LoadState.Loading -> QuickViewHolder(R.layout.item_load_state_loading, parent)
            else -> QuickViewHolder(R.layout.item_load_state_no_more, parent)
        }

    override fun onBindViewHolder(holder: QuickViewHolder, loadState: LoadState) {
        when {
            loadState is LoadState.Loading -> {

            }

            loadState is LoadState.Error -> {
                holder.setText(
                    R.id.tvText,
                    holder.itemView.resources.getString(R.string.retry)
                )
                holder.itemView.setOnClickListener { invokeFailRetry() }
            }

            //剩下的只会是 NotLoading(已到底)——见 displayLoadStateAsItem
            else -> holder.setText(
                R.id.tvText,
                holder.itemView.resources.getString(R.string.all_loaded)
            )
        }
    }
}
