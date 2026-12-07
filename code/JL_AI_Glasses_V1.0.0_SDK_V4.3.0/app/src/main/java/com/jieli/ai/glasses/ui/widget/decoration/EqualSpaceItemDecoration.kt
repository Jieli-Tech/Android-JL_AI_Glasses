package com.jieli.ai.glasses.ui.widget.decoration

import android.view.View
import android.view.ViewTreeObserver
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * EqualSpaceLayoutHelper
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/6/4 11:24
 * note: 等分Item间距分割器
 */
class EqualSpaceLayoutHelper(
    /**
     * 目标 RecyclerView（必须使用 LinearLayoutManager）
     */
    private val recyclerView: RecyclerView,
    /**
     *等分方向，RecyclerView.HORIZONTAL 或 VERTICAL，默认 HORIZONTAL
     */
    private var orientation: Int = RecyclerView.HORIZONTAL,
    /**
     * 最小尺寸（宽或高），-1 表示无限制
     */
    private var minItemSize: Int = -1,
    /**
     * 等分个数，<=0 时不做等分；若大于 Adapter 的实际 itemCount，则按 itemCount 等分
     */
    private var divideCount: Int = 0
) {

    private var globalLayoutListener: ViewTreeObserver.OnGlobalLayoutListener? = null
    private var dataObserver: RecyclerView.AdapterDataObserver? = null

    init {
        if (recyclerView.layoutManager !is LinearLayoutManager) {
            throw IllegalArgumentException("EqualSpaceLayoutHelper requires LinearLayoutManager")
        }
        startObserving()
    }

    // ---------- 公开方法 ----------
    fun setOrientation(orientation: Int) {
        this.orientation = orientation
        applyEqualSpace()
    }

    fun setMinItemSize(minItemSize: Int) {
        this.minItemSize = minItemSize
        applyEqualSpace()
    }

    fun setDivideCount(divideCount: Int) {
        this.divideCount = divideCount
        applyEqualSpace()
    }

    fun refresh() {
        applyEqualSpace()
    }


    /**
     * 释放资源，移除所有监听器，防止内存泄漏
     * 应在不再使用 Helper 时调用（如 Activity.onDestroy）
     */
    fun release() {
        globalLayoutListener?.let {
            recyclerView.viewTreeObserver.removeOnGlobalLayoutListener(it)
        }
        dataObserver?.let {
            recyclerView.adapter?.unregisterAdapterDataObserver(it)
        }

        globalLayoutListener = null
        dataObserver = null
    }

    // ---------- 监听器注册 ----------

    private fun initGlobalLayoutListener() {
        globalLayoutListener = ViewTreeObserver.OnGlobalLayoutListener {
            if (getContainerSize(recyclerView) > 0) {
                applyEqualSpace()
            }
        }
    }

    private fun initDataObserver() {
        dataObserver = object : RecyclerView.AdapterDataObserver() {
            override fun onChanged() = applyEqualSpace()
            override fun onItemRangeChanged(positionStart: Int, itemCount: Int) = applyEqualSpace()
            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = applyEqualSpace()
            override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = applyEqualSpace()
            override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) =
                applyEqualSpace()
        }
    }

    private fun startObserving() {
        initGlobalLayoutListener()
        initDataObserver()

        globalLayoutListener?.let {
            recyclerView.viewTreeObserver.addOnGlobalLayoutListener(it)
        }
        dataObserver?.let {
            recyclerView.adapter?.registerAdapterDataObserver(it)
        }

        // 初始应用
        applyEqualSpace()
    }

    // ---------- 核心等分逻辑 ----------
    private fun applyEqualSpace() {
        val adapter = recyclerView.adapter ?: return

        val containerSize = getContainerSize(recyclerView)
        if (containerSize <= 0) return

        val effectiveDivideCount = getEffectiveDivideCount(adapter.itemCount) ?: return
        if (effectiveDivideCount <= 0) return

        val availableSize = containerSize - getContainerPadding(recyclerView)
        var targetSize = availableSize / effectiveDivideCount

        if (minItemSize > 0 && targetSize < minItemSize) {
            targetSize = minItemSize
        }
        if (targetSize <= 0) targetSize = 1

        for (i in 0 until recyclerView.childCount) {
            val child = recyclerView.getChildAt(i)
            applySizeToChild(child, targetSize)
        }
    }

    private fun getEffectiveDivideCount(itemCount: Int): Int? {
        if (divideCount <= 0) return null
        return if (divideCount > itemCount) itemCount else divideCount
    }

    private fun applySizeToChild(child: View, targetSize: Int) {
        val params = child.layoutParams
        when (orientation) {
            RecyclerView.HORIZONTAL -> {
                if (params.width == targetSize) return
                params.width = targetSize
            }

            RecyclerView.VERTICAL -> {
                if (params.height == targetSize) return
                params.height = targetSize
            }

            else -> return
        }
        child.layoutParams = params
        child.requestLayout()
    }

    private fun getContainerSize(recyclerView: RecyclerView): Int {
        return if (orientation == RecyclerView.HORIZONTAL) {
            recyclerView.width
        } else {
            recyclerView.height
        }
    }

    private fun getContainerPadding(recyclerView: RecyclerView): Int {
        return if (orientation == RecyclerView.HORIZONTAL) {
            recyclerView.paddingLeft + recyclerView.paddingRight
        } else {
            recyclerView.paddingTop + recyclerView.paddingBottom
        }
    }
}