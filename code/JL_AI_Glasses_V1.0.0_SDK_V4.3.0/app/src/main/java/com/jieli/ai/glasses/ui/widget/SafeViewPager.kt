package com.jieli.ai.glasses.ui.widget

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.viewpager.widget.ViewPager

/**
 *
 * @ClassName:      SafeViewPager
 * @Description:     支持滚动开关的 ViewPager，横屏全屏时禁用滑动切换
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/29 17:35
 */
class SafeViewPager @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ViewPager(context, attrs) {

    /** 是否允许滚动切换页面，默认 true */
    var isScrollable = true

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        return try {
            isScrollable && super.onInterceptTouchEvent(ev)
        } catch (e: IllegalArgumentException) {
            false  // 多指触控指针越界，静默忽略
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        return try {
            isScrollable && super.onTouchEvent(ev)
        } catch (e: IllegalArgumentException) {
            false
        }
    }
}
