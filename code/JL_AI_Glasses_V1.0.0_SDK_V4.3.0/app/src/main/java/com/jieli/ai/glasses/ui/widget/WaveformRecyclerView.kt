package com.jieli.ai.glasses.ui.widget

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.LinearGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.HORIZONTAL
import com.jieli.ai.glasses.R
import kotlin.math.absoluteValue
import kotlin.math.log

// ═══════════════════════════════════════════════════════
// WaveformRecyclerView — 基于 RecyclerView 的波形图组件
// ═══════════════════════════════════════════════════════

/**
 * 基于 RecyclerView 的录音波形图组件，支持长时间音频（1h+）
 *
 * 架构：
 *   FrameLayout
 *   ├── RecyclerView (水平, 隐式)
 *   │    └── WaveformPageView × N  (每页 100 根振幅条)
 *   ├── MaskOverlay (左右边缘渐变透明遮罩)
 *   └── CursorOverlay (光标线 + 指针图标 + 底部时间轴)
 *
 * API 与旧 WaveformView 兼容：
 *   setAmplitudes(data)   — 设置幅度数据
 *   setTotalDuration(ms)  — 设置总时长
 *   setProgress(pct)      — 设置播放进度 0..1
 *   onProgressChanged     — 用户拖动波形时回调新的 progress
 */
class WaveformRecyclerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    companion object {
        /** 每页绘制的振幅条数 */
        private const val BARS_PER_PAGE = 100

        // ── 外观 ──
        private val BAR_WIDTH_DP = 2f
        private val BAR_GAP_DP = 2f
        private val TIMELINE_HEIGHT_DP = 32f

        /**
         * 静音段的基线半高（条以中线为心，上下各画这么高）
         *
         * 振幅为 0 时条高也是 0，整段看着是**空白**而不是一条线 —— 静音段也该有可见的基线。
         */
        private val MIN_BAR_HALF_HEIGHT_DP = 0.5f

        // ── 颜色 ──
        private val COLOR_PLAYED = Color.parseColor("#448EFF")
        private val COLOR_UNPLAYED = Color.parseColor("#D0D8E8")
        private val COLOR_CURSOR = Color.parseColor("#448EFF")
        private val COLOR_TICK_MAJOR = Color.parseColor("#CCCCCC")
        private val COLOR_TICK_MINOR = Color.parseColor("#E0E0E0")
        private val COLOR_TICK_TEXT = Color.parseColor("#999999")
    }

    // ── 密度 ──
    private val density: Float get() = context.resources.displayMetrics.density
    private val barW: Float get() = BAR_WIDTH_DP * density
    private val barG: Float get() = BAR_GAP_DP * density
    private val barStep: Float get() = barW + barG
    private val pageW: Float get() = BARS_PER_PAGE * barStep
    private val timelineH: Float get() = TIMELINE_HEIGHT_DP * density

    // ── 数据 ──
    private var totalBars: Int = 0
    private var totalDurationMs: Long = 0L
    private var progress: Float = 0f
    private var isDraggingProgress = false

    /** 标记正在从滚动同步进度（防止 SeekBar 反馈回路） */
    private var isSyncing = false

    /** 用户手动拖动波形时回调 */
    var onProgressChanged: ((Float) -> Unit)? = null

    // ── 子 View ──
    private val recyclerView: RecyclerView
    private val maskOverlay: MaskOverlay
    private val cursorOverlay: CursorOverlay
    private val adapter: PageAdapter

    // ── 指针图标 ──
    private val pointerBitmap = runCatching {
        BitmapFactory.decodeResource(resources, R.drawable.ic_record_pointer)
    }.getOrNull()

    init {
        // 关闭裁剪，避免游标/时间轴被裁切
        clipChildren = false
        clipToPadding = false

        // RecyclerView
        adapter = PageAdapter()
        recyclerView = RecyclerView(context).apply {
//            layoutManager = object : LinearLayoutManager(context, HORIZONTAL, false) {
//                override fun generateDefaultLayoutParams() = RecyclerView.LayoutParams(
//                    pageW.toInt(), ViewGroup.LayoutParams.MATCH_PARENT
//                )
//            }
            layoutManager = LinearLayoutManager(context, HORIZONTAL, false)
            this@apply.adapter = this@WaveformRecyclerView.adapter
            overScrollMode = View.OVER_SCROLL_NEVER
            isHorizontalScrollBarEnabled = false
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                    if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                        isDraggingProgress = true
                    } else if (newState == RecyclerView.SCROLL_STATE_IDLE && isDraggingProgress) {
                        isDraggingProgress = false
                        syncProgressFromScroll()
                    }
                }

                override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                    cursorOverlay.invalidate()
                    if (isDraggingProgress) syncProgressFromScroll()
                }
            })
            addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
                override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                    // 允许父 View 拦截触摸（传递给底层 SeekBar 等）
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return false
                }
            })
        }
        addView(recyclerView, LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // 波形区域左右边缘透明度遮罩
        maskOverlay = MaskOverlay(context)
        addView(maskOverlay, LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // 游标叠加层
        cursorOverlay = CursorOverlay(context)
        addView(cursorOverlay, LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    // ═══════════════════════════════════════
    // 公共 API
    // ═══════════════════════════════════════

    /**
     * 设置幅度数据（0.0 ~ 1.0），重新构建页面
     */
    fun setAmplitudes(data: List<Float>) {
        totalBars = data.size
        val pages = mutableListOf<FloatArray>()
        var i = 0
        while (i < data.size) {
            val end = minOf(i + BARS_PER_PAGE, data.size)
            pages.add(FloatArray(end - i) { offset -> data[i + offset] })
            i = end
        }
//        Log.d("WaveformRecyclerView", "setAmplitudes: totalBars=$totalBars, pageCount=${pages.size}, barsPerPage=$BARS_PER_PAGE")
        adapter.setPages(pages)
        // 延迟设置 padding（需要等 layout 完成）
        post {
            val halfW = width / 2
            recyclerView.setPadding(halfW, 0, halfW, 0)
            recyclerView.clipToPadding = false
            // 确保初始化时滚动偏移为 0，时间轴 00:00 刻度对齐屏幕中心
            if (recyclerView.computeHorizontalScrollOffset() != 0) {
                recyclerView.scrollBy(-recyclerView.computeHorizontalScrollOffset(), 0)
            }
            cursorOverlay.invalidate()
        }
    }

    /**
     * 精准更新单条振幅数据，仅 invalidate 该条所在页面，不触发全局刷新。
     * 用于波形渐进渲染场景，不影响滚动位置。
     */
    fun updateAmplitude(index: Int, value: Float) {
        if (index < 0 || index >= totalBars) return
        adapter.updateBar(index / BARS_PER_PAGE, index % BARS_PER_PAGE, value)
    }

    /**
     * 设置总时长（毫秒），供时间轴渲染
     */
    fun setTotalDuration(ms: Long) {
        totalDurationMs = ms
        cursorOverlay.invalidate()
    }

    /**
     * 设置播放进度 0.0 ~ 1.0
     *
     * @param pct          播放进度 (0.0 ~ 1.0)
     * @param fromPlayback 是否来自播放进度更新（非用户交互）。
     *                     播放时使用 scrollBy() 做轻量增量滚动，避免频繁触发完整布局。
     */
    fun setProgress(pct: Float, fromPlayback: Boolean = false) {
        val prevProgress = progress
        progress = pct.coerceIn(0f, 1f)
        cursorOverlay.invalidate()
        if (!isDraggingProgress && !isSyncing) {
            if (fromPlayback) {
                scrollToProgressBy(prevProgress, progress)
            } else {
                scrollToProgress()
            }
        }
    }

    // ═══════════════════════════════════════
    // 滚动同步
    // ═══════════════════════════════════════

    private fun scrollToProgress() {
        if (totalBars == 0) return

        if (progress >= 1.0f) {
            // progress == 1.0：滚动到最大偏移，最后一页右边缘对齐 viewport 右边缘
            val lastPageIndex = (adapter.itemCount - 1).coerceAtLeast(0)
            val lastPageStartIdx = lastPageIndex * BARS_PER_PAGE
            val lastPageBars = totalBars - lastPageStartIdx
            val lastPageWidth = (lastPageBars * barStep).toInt()
            val viewportW = width - recyclerView.paddingLeft - recyclerView.paddingRight
            val offset = (viewportW - lastPageWidth).coerceAtMost(0)
            (recyclerView.layoutManager as LinearLayoutManager)
                .scrollToPositionWithOffset(lastPageIndex, offset)
        } else if (progress == 0.0f) {
//            val targetBarIndex = (progress * (totalBars - 1)).toInt().coerceIn(0, totalBars - 1)
//            val pageIndex = targetBarIndex / BARS_PER_PAGE
//            val barInPage = (targetBarIndex % BARS_PER_PAGE)
//            val offset = -(barInPage * barStep).toInt()
            (recyclerView.layoutManager as LinearLayoutManager)
                .scrollToPositionWithOffset(0, 0)
        } else {
            // 正常情况：将目标 bar 居中
            val targetBarIndex = (progress * (totalBars - 1)).toInt().coerceIn(0, totalBars - 1)
            val pageIndex = targetBarIndex / BARS_PER_PAGE
            val barInPage = (targetBarIndex % BARS_PER_PAGE) + 1
            val offset = -(barInPage * barStep).toInt()
            (recyclerView.layoutManager as LinearLayoutManager)
                .scrollToPositionWithOffset(pageIndex, offset)
        }
    }

    /**
     * 播放进度增量滚动 — 使用 scrollBy() 做轻量位移，避免 scrollToPositionWithOffset() 频繁触发布局传递
     */
    private fun scrollToProgressBy(fromPct: Float, toPct: Float) {
        if (totalBars == 0) return
        val targetScrollX = toPct * (totalBars - 1) * barStep
        val currentScrollX = getContentScrollX()
        val dx = (targetScrollX - currentScrollX).toInt()
        if (dx != 0) {
            recyclerView.scrollBy(dx, 0)
        }
    }

    /** 获取当前内容滚动偏移（像素），复用 syncProgressFromScroll 的计算逻辑 */
    private fun getContentScrollX(): Float {
        val layoutManager = recyclerView.layoutManager as? LinearLayoutManager
        val firstChild = layoutManager?.getChildAt(0)
        return if (firstChild != null) {
            val firstPos = layoutManager.getPosition(firstChild)
            (firstPos * pageW - firstChild.left + recyclerView.paddingLeft).toFloat()
        } else {
            recyclerView.computeHorizontalScrollOffset().toFloat()
        }
    }

    private fun syncProgressFromScroll() {
        if (totalBars == 0 || isSyncing) return
        isSyncing = true

        val realOffset = getContentScrollX()
        val totalContentPx = totalBars * barStep
        val newProgress = if (totalContentPx > 0) {
            (realOffset / totalContentPx).coerceIn(0f, 1f)
        } else {
            0f
        }

        Log.d(
            "TAG",
            "syncProgressFromScroll: $newProgress (offset=$realOffset, totalPx=$totalContentPx)"
        )
        if ((newProgress - progress).absoluteValue > 0.001f) {
            progress = newProgress
            onProgressChanged?.invoke(progress)
            cursorOverlay.invalidate()
        }
        isSyncing = false
    }

    // ═══════════════════════════════════════
    // PageAdapter
    // ═══════════════════════════════════════

    private inner class PageAdapter : RecyclerView.Adapter<PageViewHolder>() {
        private var pages: List<FloatArray> = emptyList()

        fun setPages(list: List<FloatArray>) {
            pages = list
            notifyDataSetChanged()
        }

        /** 精准更新单页中单条振幅，只 invalidate 该页面 */
        fun updateBar(pageIndex: Int, barInPage: Int, value: Float) {
            if (pageIndex < 0 || pageIndex >= pages.size) return
            val page = pages[pageIndex]
            if (barInPage < 0 || barInPage >= page.size) return
            page[barInPage] = value
            notifyItemChanged(pageIndex)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
            val view = WaveformPageView(context)
            view.layoutParams = RecyclerView.LayoutParams(
                pageW.toInt(), ViewGroup.LayoutParams.MATCH_PARENT
            )
            return PageViewHolder(view)
        }

        override fun onBindViewHolder(holder: PageViewHolder, pos: Int) {
            val startIdx = pos * BARS_PER_PAGE
            val isLastPage = pos == pages.size - 1
            // 本页实际 bar 数：最后一页可能不足 BARS_PER_PAGE
            val actualBars = if (isLastPage) totalBars - startIdx else BARS_PER_PAGE
            // 每次 bind 都按实际 bar 数重设宽度。
            // 关键：RecyclerView 复用 view 时，会沿用上一次 bind 的窄宽度（例如占位数据只有 4 根时被压到 16dp），
            // 若不重设，复用后的整页仍然只显示 4 根。这里强制恢复宽度。
            holder.itemView.layoutParams.width = (actualBars * barStep).toInt()
            holder.itemView.requestLayout()
            holder.bind(pages[pos], startIdx, totalBars)

            holder.itemView.translationX = -1 * density
        }

        override fun getItemCount(): Int = pages.size
    }

    private inner class PageViewHolder(itemView: WaveformPageView) :
        RecyclerView.ViewHolder(itemView) {
        fun bind(data: FloatArray, startIdx: Int, total: Int) {
            (itemView as WaveformPageView).setData(data, startIdx, total)
        }
    }

    // ═══════════════════════════════════════
    // WaveformPageView — 绘制单页振幅条
    // ═══════════════════════════════════════

    private inner class WaveformPageView(context: Context) : View(context) {
        private val barPlayedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_PLAYED
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.FILL
        }
        private val barUnplayedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_UNPLAYED
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.FILL
        }

        private var myData: FloatArray = FloatArray(0)
        private var startIndex: Int = 0
        private var totalCount: Int = 0

        fun setData(data: FloatArray, startIdx: Int, total: Int) {
            myData = data
            startIndex = startIdx
            totalCount = total
            invalidate()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // 使用 LayoutParams 宽度（最后一页可能已调整为实际 bar 数对应的宽度）
            setMeasuredDimension(
                MeasureSpec.getSize(widthMeasureSpec),
                MeasureSpec.getSize(heightMeasureSpec)
            )
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (myData.isEmpty()) return

            val h = height.toFloat()
            val waveformAreaH = h - timelineH  // 波形区域高度（排除底部时间轴）
            val maxBarH = waveformAreaH * 0.45f
            val midY = waveformAreaH - maxBarH  // 条以这条线为心、上下对称
            val minBarH = MIN_BAR_HALF_HEIGHT_DP * density
            val currentPlayedIdx = (progress * totalCount).toInt()

            for (i in myData.indices) {
                val amp = myData[i].coerceIn(0f, 1f)
                // 静音（amp=0）时条高为 0、整段看着是空白，兜一条细基线
                val barH0 = (amp * maxBarH).coerceAtLeast(minBarH)
                val x = i * barStep
                val globalIdx = startIndex + i
//                val paint = if (globalIdx <= currentPlayedIdx) barPlayedPaint else barUnplayedPaint
                val paint = barUnplayedPaint
                canvas.drawRoundRect(
                    RectF(x, midY - barH0, x + barW, midY + barH0),
                    barW / 2f, barW / 2f,
                    paint
                )
            }
        }
    }

    // ═══════════════════════════════════════
    // MaskOverlay — 波形区域左右边缘渐变透明遮罩
    // ═══════════════════════════════════════

    private inner class MaskOverlay(context: Context) : View(context) {
        /** 渐变区域宽度 (dp) */
        private val fadeWidthDp = 48f
        private val fadeWidthPx: Float get() = fadeWidthDp * density

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val waveformAreaH = height.toFloat() - timelineH
            if (waveformAreaH <= 0) return

            val fadePx = fadeWidthPx

            // ── 左侧渐变：不透明 → 透明 ──
            val leftShader = LinearGradient(
                0f, 0f, fadePx, 0f,
                intArrayOf(Color.WHITE, Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP
            )
            val fadePaint = Paint().apply { shader = leftShader }
            canvas.drawRect(0f, 0f, fadePx, waveformAreaH, fadePaint)

            // ── 右侧渐变：透明 → 不透明 ──
            val rightShader = LinearGradient(
                w - fadePx, 0f, w, 0f,
                intArrayOf(Color.TRANSPARENT, Color.WHITE),
                null,
                Shader.TileMode.CLAMP
            )
            fadePaint.shader = rightShader
            canvas.drawRect(w - fadePx, 0f, w, waveformAreaH, fadePaint)
        }
    }

    // ═══════════════════════════════════════
    // CursorOverlay — 游标 + 时间轴
    // ═══════════════════════════════════════

    private inner class CursorOverlay(context: Context) : View(context) {
        private val tickMajorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TICK_MAJOR
            strokeWidth = 1.5f * density
            style = Paint.Style.STROKE
        }
        private val tickMinorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TICK_MINOR
            strokeWidth = 1f * density
            style = Paint.Style.STROKE
        }
        private val tickTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TICK_TEXT
            textSize = 10f * context.resources.displayMetrics.scaledDensity
            textAlign = Paint.Align.CENTER
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()

            // ──  指针图标 ──
            val cx = w / 2f

            pointerBitmap?.let { bmp ->
                // 指针图标仅在波形区域（时间轴上方）显示和居中
                val waveformAreaH = height.toFloat() - timelineH
                val bmpHeight = bmp.height.toFloat()

                // 如果 Bitmap 高度超过波形区域高度，按比例缩放
                val scale = if (bmpHeight > waveformAreaH) {
                    waveformAreaH / bmpHeight * 0.9f  // 留 10% 边距
                } else {
                    1f
                }

                val scaledWidth = bmp.width * scale
                val scaledHeight = bmp.height * scale
                val left = cx - scaledWidth / 2f

                // 指针图标底部紧贴时间轴顶部
                val top = waveformAreaH - scaledHeight

                val matrix = Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(left, top)
                }

                canvas.drawBitmap(bmp, matrix, null)
            }

            // ── 时间轴 ──
            if (totalDurationMs <= 0 || totalBars == 0) return

            val timelineTop = h - timelineH
            // 每像素对应毫秒数（总时长 / 总像素宽度）
            val msPerPx: Float = totalDurationMs.toFloat() / (totalBars * barStep)
            val scrollX = getContentScrollX()
            val centerTimeMs = scrollX * msPerPx

            //log
            Log.d("TAG", "onDraw: " + scrollX)
            // 可见时间范围裁剪到 [0, totalDurationMs]，不显示无数据部分
            val leftTimeMs = (centerTimeMs - cx * msPerPx).coerceAtLeast(0f)
            val rightTimeMs = (centerTimeMs + cx * msPerPx).coerceAtMost(totalDurationMs.toFloat())
            val pxPerMs = 1f / msPerPx

            val minorStepMs = 500L
            val majorStepMs = 2000L

            var tickMs = ((leftTimeMs.toLong()) / minorStepMs) * minorStepMs
            if (tickMs < 0) tickMs = 0L
            while (tickMs <= rightTimeMs.toLong()) {
                val tickX = cx + (tickMs - centerTimeMs.toLong()) * pxPerMs
                if (tickX < -50 || tickX > w + 50) {
                    tickMs += minorStepMs
                    continue
                }
                val isMajor = tickMs % majorStepMs == 0L
                if (isMajor) {
                    canvas.drawLine(
                        tickX,
                        timelineTop,
                        tickX,
                        timelineTop + 15f * density,
                        tickMajorPaint
                    )
                    val min = tickMs / 60000
                    val sec = (tickMs % 60000) / 1000
                    canvas.drawText(
                        String.format("%02d:%02d", min, sec),
                        tickX,
                        timelineTop + 27f * density,
                        tickTextPaint
                    )
                } else {
                    canvas.drawLine(
                        tickX,
                        timelineTop,
                        tickX,
                        timelineTop + 8f * density,
                        tickMinorPaint
                    )
                }
                tickMs += minorStepMs
            }
        }
    }

    // ── 清理 ──
    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // RecyclerView 不需要手动清理，GC 自动处理
    }
}
