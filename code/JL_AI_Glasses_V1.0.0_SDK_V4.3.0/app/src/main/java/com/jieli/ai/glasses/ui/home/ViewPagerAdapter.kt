package com.jieli.ai.glasses.ui.home

import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.viewpager2.adapter.FragmentStateAdapter
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.bluetooth.utils.JL_Log

/**
 * ViewPagerAdapter
 * @author zqjasonZhong
 * @since 2024/5/14
 * @email zhongzhuocheng@zh-jieli.com
 * @desc ViewPager默认适配器
 */
class ViewPagerAdapter(
    fragmentManager: FragmentManager,
    lifecycle: Lifecycle,
    private val fragmentCreators: List<() -> BaseFragment>
) :
    FragmentStateAdapter(fragmentManager, lifecycle) {
    override fun getItemCount(): Int = fragmentCreators.size

    /**
     * 每次都造一个新的 Fragment 实例，**不能缓存实例重复返回**。
     *
     * Activity 带 savedInstanceState 重建时（进程被杀后从最近任务恢复、切深色模式等），
     * [FragmentStateAdapter.restoreState] 会直接从 FragmentManager 里把旧的 Fragment 捞回来塞进它
     * 内部的 mFragments，根本不会调到这里。此时若外部还攥着一份自己 new 的实例，那份实例从头到尾
     * 没被 attach 过——onViewCreated 没跑、lateinit 成员还是空的，拿它调任何方法都会崩。
     */
    override fun createFragment(position: Int): BaseFragment = fragmentCreators[position]().also {
        JL_Log.d(
            javaClass.simpleName,
            "createFragment",
            "position : $position, fragment size = ${fragmentCreators.size}"
        )
    }
}
