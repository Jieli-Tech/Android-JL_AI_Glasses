package com.jieli.ai.glasses.ui.widget

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.appcompat.widget.AppCompatSeekBar
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import com.jieli.ai.glasses.R
import androidx.core.graphics.createBitmap
import androidx.core.graphics.toColorInt
import kotlin.math.abs

/**
 * VerticalSeekBar
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/6/3 16:24
 * note: 垂直SeekBar
 */
class VerticalSeekBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    companion object {
        private const val DEFAULT_BAR_WIDTH = 8 // dp
    }

    // 数据
    private var max = 100
    private var _progress = 0
    var progress: Int
        get() = _progress
        set(value) {
            val newProgress = value.coerceIn(0, max)
            if (_progress != newProgress) {
                _progress = newProgress
                updateThumbPosition()
                postInvalidateOnAnimation()   // 改用动画刷新
                onProgressChangedListener?.invoke(_progress, false)
            }
        }

    // 进度条背景与前景
    private var barBackgroundDrawable: Drawable? = null
    private var progressDrawable: Drawable? = null
    private var thumbDrawable: Drawable? = null

    // 轨道厚度（宽）
    private var barWidthPx = 0f

    // 是否反向增长（从下往上）
    private var reverse = false

    // 滑块位置（圆心坐标或矩形中心）
    private var thumbRect = RectF()
    private var thumbWidth = 0f
    private var thumbHeight = 0f

    // 有效轨道区域（扣除滑块半高后的滑动范围）
    private var trackTop = 0f
    private var trackBottom = 0f
    private var trackLength = 0f

    // 监听器
    private var onProgressChangedListener: ((progress: Int, fromUser: Boolean) -> Unit)? = null
    private var onStartTrackingTouchListener: (() -> Unit)? = null
    private var onStopTrackingTouchListener: (() -> Unit)? = null

    // 动画平滑过渡
    private var animator: ValueAnimator? = null

    private var lastY = 0f
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    var slidingEnabled: Boolean = true
        private set

    init {
        // 默认颜色
        val defaultBarBg = ContextCompat.getColor(context, R.color.gray_E5E9F0).toDrawable()
        val defaultProgress = ContextCompat.getColor(context, R.color.blue_3D9AFF).toDrawable()
        val defaultThumb = createDefaultThumb()

        context.obtainStyledAttributes(attrs, R.styleable.VerticalSeekBar).apply {
            max = getInt(R.styleable.VerticalSeekBar_max, 100)
            _progress = getInt(R.styleable.VerticalSeekBar_progress, 0).coerceIn(0, max)
            barBackgroundDrawable =
                getDrawable(R.styleable.VerticalSeekBar_barBackground) ?: defaultBarBg
            progressDrawable =
                getDrawable(R.styleable.VerticalSeekBar_progressDrawable) ?: defaultProgress
            thumbDrawable = getDrawable(R.styleable.VerticalSeekBar_thumb) ?: defaultThumb
            barWidthPx = getDimension(
                R.styleable.VerticalSeekBar_barWidth,
                dpToPx(DEFAULT_BAR_WIDTH.toFloat())
            )
            reverse = getBoolean(R.styleable.VerticalSeekBar_reverse, false)
            recycle()
        }

        // 确保滑块不为空
        if (thumbDrawable == null) thumbDrawable = defaultThumb

        // 获取滑块原始宽高（如果Drawable未设置bounds，先给一个默认）
        thumbDrawable?.let {
            thumbWidth = it.intrinsicWidth.toFloat()
            thumbHeight = it.intrinsicHeight.toFloat()
            if (thumbWidth <= 0) thumbWidth = dpToPx(24f)
            if (thumbHeight <= 0) thumbHeight = dpToPx(24f)
        }

        updateThumbPosition()
    }

    private fun createDefaultThumb(): Drawable {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            setShadowLayer(dpToPx(2f), 0f, dpToPx(2f), "#80000000".toColorInt())
        }
        val size = dpToPx(24f).toInt()
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        // 外描边
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#FF4081".toColorInt()
            style = Paint.Style.STROKE
            strokeWidth = dpToPx(2f)
        }
        canvas.drawCircle(size / 2f, size / 2f, size / 2f - dpToPx(1f), strokePaint)
        return bitmap.toDrawable(context.resources)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // 宽度 = max(bar宽度, 滑块宽度)
        val desiredWidth = maxOf(barWidthPx, thumbWidth).toInt()
        val width = resolveSize(desiredWidth + paddingLeft + paddingRight, widthMeasureSpec)

        // 高度 = 滑块高度 + 轨道滑动区，为了不让滑块被遮挡，高度至少需要 thumbHeight
        val desiredHeight = (thumbHeight + paddingTop + paddingBottom).toInt()
        val height = resolveSize(desiredHeight, heightMeasureSpec)

        setMeasuredDimension(width, height)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // 计算有效轨道范围（纵向可滑动区域）
        val halfThumb = thumbHeight / 2
        trackTop = paddingTop + halfThumb
        trackBottom = height - paddingBottom - halfThumb
        trackLength = trackBottom - trackTop
        updateThumbPosition()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawBar(canvas)
        drawThumb(canvas)
    }

    // 触摸事件
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent?): Boolean {
        if (null == event || !isEnabled || !slidingEnabled) {
            return false
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // 请求父布局不要拦截触摸事件，保证滑动流畅
                parent?.requestDisallowInterceptTouchEvent(true)
                // 仅在按下时振动一次
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onStartTrackingTouchListener?.invoke()
                updateProgressFromTouch(event)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                updateProgressFromTouch(event)
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                onStopTrackingTouchListener?.invoke()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    // 公共API
    fun setMax(max: Int) {
        this.max = max
        progress = _progress.coerceIn(0, max)
        requestLayout()
    }

    fun setBarBackground(drawable: Drawable?) {
        barBackgroundDrawable = drawable
        invalidate()
    }

    fun setProgressDrawable(drawable: Drawable?) {
        progressDrawable = drawable
        invalidate()
    }

    fun setThumb(drawable: Drawable?) {
        thumbDrawable = drawable
        drawable?.let {
            thumbWidth = it.intrinsicWidth.toFloat()
            thumbHeight = it.intrinsicHeight.toFloat()
            if (thumbWidth <= 0) thumbWidth = dpToPx(24f)
            if (thumbHeight <= 0) thumbHeight = dpToPx(24f)
        }
        requestLayout()
    }

    fun setBarWidth(widthDp: Float) {
        barWidthPx = dpToPx(widthDp)
        requestLayout()
    }

    fun setReverse(reverse: Boolean) {
        this.reverse = reverse
        updateThumbPosition()
        invalidate()
    }

    fun setSlidingEnabled(enabled: Boolean) {
        slidingEnabled = enabled
        // 可选：禁用时改变滑块透明度反馈
        thumbDrawable?.alpha = if (enabled) 255 else 100
        invalidate()
    }

    fun setOnSeekBarChangeListener(
        onProgressChanged: ((progress: Int, fromUser: Boolean) -> Unit)? = null,
        onStartTrackingTouch: (() -> Unit)? = null,
        onStopTrackingTouch: (() -> Unit)? = null
    ) {
        onProgressChangedListener = onProgressChanged
        onStartTrackingTouchListener = onStartTrackingTouch
        onStopTrackingTouchListener = onStopTrackingTouch
    }

    // 带动画的进度设置
    fun setProgressAnimated(progress: Int) {
        animator?.cancel()
        val start = _progress
        val end = progress.coerceIn(0, max)
        if (start == end) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 200
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener {
                val fraction = it.animatedFraction
                val newProgress = (start + (end - start) * fraction).toInt()
                _progress = newProgress
                updateThumbPosition()
                postInvalidateOnAnimation()
                onProgressChangedListener?.invoke(_progress, false)
            }
            start()
        }
    }

    private fun dpToPx(dp: Float): Float {
        return dp * context.resources.displayMetrics.density
    }

    private fun updateThumbPosition() {
        if (trackLength <= 0) return
        // 计算滑块中心Y坐标
        val fraction = if (max > 0) _progress.toFloat() / max else 0f
        val y = if (reverse) {
            trackTop + fraction * trackLength   // 从下往上时 0进度在底部
        } else {
            trackBottom - fraction * trackLength  // 从上往下时 0进度在顶部
        }
        thumbRect.set(
            paddingLeft + (measuredWidth - thumbWidth) / 2f,
            y - thumbHeight / 2,
            paddingLeft + (measuredWidth + thumbWidth) / 2f,
            y + thumbHeight / 2
        )
    }

    private fun drawBar(canvas: Canvas) {
        val left = (paddingLeft + (measuredWidth - barWidthPx) / 2)
        val right = left + barWidthPx
        // 轨道背景（整个滑动范围，扣除滑块半高区域）
        val bgTop = trackTop - thumbHeight / 2 + (thumbHeight / 2 - barWidthPx / 2)
        val bgBottom = trackBottom + thumbHeight / 2 - (thumbHeight / 2 - barWidthPx / 2)
        barBackgroundDrawable?.setBounds(
            left.toInt(),
            bgTop.toInt(),
            right.toInt(),
            bgBottom.toInt()
        )
        barBackgroundDrawable?.draw(canvas)

        // 进度前景（只绘制从起点到当前滑块位置）
        val progressTop = if (reverse) {
            trackTop - thumbHeight / 2 + (thumbHeight / 2 - barWidthPx / 2)
        } else {
            thumbRect.centerY()
        }
        val progressBottom = if (reverse) {
            thumbRect.centerY()
        } else {
            trackBottom + thumbHeight / 2 - (thumbHeight / 2 - barWidthPx / 2)
        }
        if (progressBottom > progressTop) {
            progressDrawable?.setBounds(
                left.toInt(),
                progressTop.toInt(),
                right.toInt(),
                progressBottom.toInt()
            )
            progressDrawable?.draw(canvas)
        }
    }

    private fun drawThumb(canvas: Canvas) {
        thumbDrawable?.setBounds(
            thumbRect.left.toInt(),
            thumbRect.top.toInt(),
            thumbRect.right.toInt(),
            thumbRect.bottom.toInt()
        )
        thumbDrawable?.draw(canvas)
    }

    // 提取更新进度的逻辑
    private fun updateProgressFromTouch(event: MotionEvent) {
        val y = event.y.coerceIn(trackTop, trackBottom)
        if (event.actionMasked == MotionEvent.ACTION_MOVE && abs(y - lastY) < touchSlop) {
            return  // 移动幅度太小，不更新进度
        }
        lastY = y
        val fraction = if (reverse) {
            (y - trackTop) / trackLength
        } else {
            (trackBottom - y) / trackLength
        }
        val newProgress = (fraction * max).toInt().coerceIn(0, max)

        if (_progress != newProgress) {
            _progress = newProgress
            updateThumbPosition()
            // 使用动画刷新而不是立即重绘
            postInvalidateOnAnimation()
            onProgressChangedListener?.invoke(_progress, true)
        }
    }
}