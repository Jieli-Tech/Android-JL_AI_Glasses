package com.jieli.ai.glasses.ui.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import com.jieli.ai.glasses.R
import kotlin.math.min

/**
 * CircleProgressView
 * — 圆形进度条，中间显示百分比文字。
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/15
 * note: 自定义圆形进度条
 */
@Suppress("DEPRECATION")
class CircleProgressView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        /** 默认进度条宽度(dp) */
        private const val DEFAULT_STROKE_WIDTH = 10f

        /** 默认文字大小(sp) — 数字 */
        private const val DEFAULT_TEXT_SIZE = 44f

        /** 默认百分号文字大小(sp) */
        private const val DEFAULT_PERCENT_TEXT_SIZE = 22f

        /** 默认副标题文字大小(sp) */
        private const val DEFAULT_SUBTITLE_TEXT_SIZE = 13f

        /** 起始角度：正上方(12点钟方向) */
        private const val START_ANGLE = -90f
    }

    // ── 属性 ──────────────────────────────────────────────
    private var max = 100
    private var _progress = 0

    var progress: Int
        get() = _progress
        set(value) {
            _progress = value.coerceIn(0, max)
            invalidate()
        }

    private var strokeWidth = 0f         // px
    private var textSize = 0f            // px

    private var progressColor = 0
    private var backgroundColor = 0
    private var textColor = 0
    private var percentTextSize = 0f      // px，百分号文字大小

    /** 渐变起始色（0 表示未设置/纯色模式） */
    private var gradientStartColor = 0

    /** 渐变结束色 */
    private var gradientEndColor = 0

    /** 副标题文字（如"已使用 27.5 GB/32 GB"），为空时不绘制 */
    private var subtitleText: CharSequence = ""

    /** 副标题文字大小(px) */
    private var subtitleTextSize = 0f

    /** 副标题文字颜色 */
    private var subtitleTextColor = 0

    // ── Paint ─────────────────────────────────────────────
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
    }
    private val percentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
    }
    private val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    // ── 圆弧绘制区域 ──────────────────────────────────────
    private val arcRect = RectF()

    // ── 动画 ──────────────────────────────────────────────
    private var animator: ValueAnimator? = null

    init {
        val density = context.resources.displayMetrics.density

        // 默认值
        val defaultStrokeWidth = DEFAULT_STROKE_WIDTH * density
        val defaultTextSize = DEFAULT_TEXT_SIZE * context.resources.displayMetrics.scaledDensity
        val defaultPercentTextSize = DEFAULT_PERCENT_TEXT_SIZE * context.resources.displayMetrics.scaledDensity
        val defaultSubtitleTextSize = DEFAULT_SUBTITLE_TEXT_SIZE * context.resources.displayMetrics.scaledDensity
        val defaultProgressColor = ContextCompat.getColor(context, R.color.blue_3D9AFF)
        val defaultBgColor = ContextCompat.getColor(context, R.color.gray_EBECF1)
        val defaultTextColor = ContextCompat.getColor(context, R.color.text_color)
        val defaultSubtitleTextColor = ContextCompat.getColor(context, R.color.gray_80000000)

        context.obtainStyledAttributes(attrs, R.styleable.CircleProgressView).apply {
            max = getInt(R.styleable.CircleProgressView_cpvMax, 100)
            _progress = getInt(R.styleable.CircleProgressView_cpvProgress, 0).coerceIn(0, max)

            strokeWidth = getDimension(
                R.styleable.CircleProgressView_cpvStrokeWidth,
                defaultStrokeWidth
            )
            textSize = getDimension(
                R.styleable.CircleProgressView_cpvTextSize,
                defaultTextSize
            )
            progressColor = getColor(
                R.styleable.CircleProgressView_cpvProgressColor,
                defaultProgressColor
            )
            backgroundColor = getColor(
                R.styleable.CircleProgressView_cpvBackgroundColor,
                defaultBgColor
            )
            textColor = getColor(
                R.styleable.CircleProgressView_cpvTextColor,
                defaultTextColor
            )
            percentTextSize = getDimension(
                R.styleable.CircleProgressView_cpvPercentTextSize,
                defaultPercentTextSize
            )
            subtitleText = getString(R.styleable.CircleProgressView_cpvSubtitleText) ?: ""
            subtitleTextSize = getDimension(
                R.styleable.CircleProgressView_cpvSubtitleTextSize,
                defaultSubtitleTextSize
            )
            subtitleTextColor = getColor(
                R.styleable.CircleProgressView_cpvSubtitleTextColor,
                defaultSubtitleTextColor
            )
            gradientStartColor = getColor(
                R.styleable.CircleProgressView_cpvGradientStartColor,
                0
            )
            gradientEndColor = getColor(
                R.styleable.CircleProgressView_cpvGradientEndColor,
                0
            )
            recycle()
        }

        bgPaint.strokeWidth = strokeWidth
        bgPaint.color = backgroundColor

        progressPaint.strokeWidth = strokeWidth
        progressPaint.color = progressColor

        textPaint.textSize = textSize
        textPaint.color = textColor
        textPaint.typeface = Typeface.DEFAULT_BOLD

        percentPaint.textSize = percentTextSize
        percentPaint.color = textColor
        percentPaint.typeface = Typeface.DEFAULT_BOLD

        subtitlePaint.textSize = subtitleTextSize
        subtitlePaint.color = subtitleTextColor
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val halfStroke = strokeWidth / 2f
        val minSide = min(w, h).toFloat()
        // 留出 stroke 一半的空间，避免圆弧被裁切
        val inset = halfStroke + 1f
        arcRect.set(
            inset,
            inset,
            minSide - inset,
            minSide - inset
        )
        // 渐变 shader 依赖 view 尺寸，尺寸变化时重建
        updateGradientShader()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        if (arcRect.isEmpty) return

        // 1) 灰色底环
        canvas.drawArc(arcRect, START_ANGLE, 360f, false, bgPaint)

        // 2) 蓝色进度弧
        val sweepAngle = if (max > 0) (360f * _progress / max) else 0f
        if (sweepAngle > 0f) {
            canvas.drawArc(arcRect, START_ANGLE, sweepAngle, false, progressPaint)
        }

        // 3) 中间文字（数字 + % 分开绘制，不同字号，基线对齐）
        val numberText = _progress.toString()
        val percentSign = "%"

        val numberWidth = textPaint.measureText(numberText)
        val percentWidth = percentPaint.measureText(percentSign)
        val gap = percentWidth * 0.15f  // 数字和%之间的小间距
        val totalWidth = numberWidth + gap + percentWidth

        // 计算副标题高度（含间距）
        val hasSubtitle = subtitleText.isNotEmpty()
        val subtitleHeight = if (hasSubtitle) {
            subtitlePaint.descent() - subtitlePaint.ascent()
        } else 0f
        // 主文字与副标题之间的间距
        val subtitleGap = if (hasSubtitle) dpToPx(4f) else 0f

        // 整个文字块（百分比 + 副标题）的总高度，用于垂直居中
        val percentBlockHeight = textPaint.descent() - textPaint.ascent()
        val totalTextBlockHeight = percentBlockHeight + subtitleGap + subtitleHeight

        // 文字块顶部的 Y 坐标（整体垂直居中）
        val textBlockTop = height / 2f - totalTextBlockHeight / 2f

        // 数字和%共用的基线 Y
        val baselineY = textBlockTop - textPaint.ascent()

        // 从水平中心向左偏移半个总宽度，绘制
        val startX = width / 2f - totalWidth / 2f
        canvas.drawText(numberText, startX, baselineY, textPaint)
        canvas.drawText(percentSign, startX + numberWidth + gap, baselineY, percentPaint)

        // 4) 副标题（绘制在百分比下方，水平居中）
        if (hasSubtitle) {
            val subtitleBaselineY = textBlockTop + percentBlockHeight + subtitleGap - subtitlePaint.ascent()
            canvas.drawText(
                subtitleText.toString(),
                width / 2f,
                subtitleBaselineY,
                subtitlePaint
            )
        }
    }

    // ── 公共 API ──────────────────────────────────────────

    fun setMax(max: Int) {
        this.max = max
        progress = _progress.coerceIn(0, max)
    }

    /** 带动画地设置进度 */
    fun setProgressAnimated(target: Int) {
        animator?.cancel()
        val start = _progress
        val end = target.coerceIn(0, max)
        if (start == end) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 300
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener {
                _progress = (start + (end - start) * it.animatedFraction).toInt()
                invalidate()
            }
            start()
        }
    }

    /** 设置纯色进度条颜色（会清除渐变效果） */
    fun setProgressColor(color: Int) {
        progressColor = color
        progressPaint.color = color
        gradientStartColor = 0
        gradientEndColor = 0
        progressPaint.shader = null
        invalidate()
    }

    /** 设置渐变进度条颜色 */
    fun setGradientColors(startColor: Int, endColor: Int) {
        gradientStartColor = startColor
        gradientEndColor = endColor
        updateGradientShader()
        invalidate()
    }

    override fun setBackgroundColor(color: Int) {
        backgroundColor = color
        bgPaint.color = color
        invalidate()
    }

    fun setTextColor(color: Int) {
        textColor = color
        textPaint.color = color
        invalidate()
    }

    fun setStrokeWidthDp(dp: Float) {
        strokeWidth = dp * context.resources.displayMetrics.density
        bgPaint.strokeWidth = strokeWidth
        progressPaint.strokeWidth = strokeWidth
        requestLayout()
    }

    fun setTextSizeSp(sp: Float) {
        textSize = sp * context.resources.displayMetrics.scaledDensity
        textPaint.textSize = textSize
        invalidate()
    }

    /** 设置副标题文字（如"已使用 27.5 GB/32 GB"），传 null 或空串则隐藏 */
    fun setSubtitleText(text: CharSequence?) {
        subtitleText = text ?: ""
        invalidate()
    }

    /** 设置副标题文字大小(sp) */
    fun setSubtitleTextSizeSp(sp: Float) {
        subtitleTextSize = sp * context.resources.displayMetrics.scaledDensity
        subtitlePaint.textSize = subtitleTextSize
        invalidate()
    }

    /** 设置副标题文字颜色 */
    fun setSubtitleTextColor(color: Int) {
        subtitleTextColor = color
        subtitlePaint.color = color
        invalidate()
    }

    private fun dpToPx(dp: Float): Float {
        return dp * context.resources.displayMetrics.density
    }

    /** 根据当前渐变颜色构建 SweepGradient 并应用到进度 Paint */
    private fun updateGradientShader() {
        if (gradientStartColor != 0 && gradientEndColor != 0) {
            val cx = width / 2f
            val cy = height / 2f
            if (cx <= 0f || cy <= 0f) return  // 尚未完成测量
            val shader = SweepGradient(
                cx, cy,
                intArrayOf(gradientStartColor, gradientEndColor, gradientStartColor),
                floatArrayOf(0f, 0.95f, 1f)
            )
            // SweepGradient 原生 0° 在 3 点钟方向，旋转使起始色对齐 12 点钟
            val matrix = Matrix()
            matrix.setRotate(START_ANGLE, cx, cy)
            shader.setLocalMatrix(matrix)
            progressPaint.shader = shader
        } else {
            progressPaint.shader = null
        }
    }
}
