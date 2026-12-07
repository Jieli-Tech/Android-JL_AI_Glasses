package com.jieli.ai.glasses.ui.widget.visualizer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.TypedArray
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.RectF
import android.media.audiofx.Visualizer
import android.media.audiofx.Visualizer.OnDataCaptureListener
import android.util.AttributeSet
import android.util.TypedValue
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.core.content.ContextCompat
import com.jieli.ai.glasses.R
import com.jieli.bluetooth.utils.JL_Log
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 音频振幅可视化控件 (SurfaceView)
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/11
 * note: ported from PiHome VisualizeView.java
 */
open class VisualizeView : SurfaceView, SurfaceHolder.Callback {

    companion object {
        /** 最大采样数 */
        private const val MAX_SAMPLES = 320

        /** 目标帧间隔 (ms) */
        private const val TARGET_FRAME_TIME_MS = 112L

        /** dp 转 px */
        fun dp2px(context: Context, dp: Int): Int {
            return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp.toFloat(),
                context.resources.displayMetrics
            ).toInt()
        }

        /** px 转 dp */
        fun pxToDp(context: Context, px: Float): Float {
            val density = context.resources.displayMetrics.density
            if (density == 0f) return 0f
            return px / density
        }
    }

    protected val TAG = this::class.simpleName

    /** 频谱数量 */
    protected var spectrumCount: Int = 0

    /** 相邻频谱间距 */
    protected var itemMargin: Float = 0f

    /** 频谱比例 (0.0f - 2.0f) */
    protected var spectrumRatio: Float = 1.0f

    /** 每条频谱宽度 */
    protected var strokeWidth: Float = 0f

    /** 频谱颜色 */
    protected var visualizeColor: Int = Color.WHITE

    /** 是否启用可视化 */
    @Volatile
    protected var isVisualizationEnabled: Boolean = true

    /** 音频振幅数据 */
    protected val rawAudioBytes = FloatArray(MAX_SAMPLES)

    /** 绘制区域 */
    protected var rect: RectF = RectF()

    /** 画笔 */
    protected var paint: Paint = Paint()

    /** 路径 */
    protected var path: Path = Path()

    /** 中心X */
    protected var centerX: Float = 0f

    /** 中心Y */
    protected var centerY: Float = 0f

    /** 音频可视化工具 */
    private var visualizer: Visualizer? = null

    /** 渲染线程 */
    private var renderThread: RenderThread? = null

    /** 线程是否运行中 */
    @Volatile
    private var isRunning: Boolean = false

    /** 默认线条高度 */
    private var lineHeight: Int = 0

    constructor(context: Context) : super(context) {
        init(context, null, 0)
    }

    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs) {
        init(context, attrs, 0)
    }

    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) : super(
        context,
        attrs,
        defStyleAttr
    ) {
        init(context, attrs, defStyleAttr)
    }

    private fun init(context: Context, attrs: AttributeSet?, defStyle: Int) {
        val ta: TypedArray =
            context.theme.obtainStyledAttributes(attrs, R.styleable.VisualizeView, defStyle, 0)
        try {
            visualizeColor = ta.getColor(R.styleable.VisualizeView_visualize_color, Color.WHITE)
            strokeWidth =
                ta.getInteger(R.styleable.VisualizeView_visualize_item_width, dp2px(context, 2))
                    .toFloat()
            spectrumRatio = ta.getFloat(R.styleable.VisualizeView_visualize_ratio, 1.0f)
            itemMargin = ta.getDimension(
                R.styleable.VisualizeView_visualize_item_margin,
                dp2px(context, 2).toFloat()
            )
        } catch (_: Exception) {
        } finally {
            ta.recycle()
        }

        paint = Paint().apply {
            style = Paint.Style.FILL
            this.strokeWidth = this@VisualizeView.strokeWidth
            color = visualizeColor
            strokeCap = Paint.Cap.ROUND
            isAntiAlias = true
            maskFilter = BlurMaskFilter(5f, BlurMaskFilter.Blur.SOLID)
        }

        rect = RectF()
        path = Path()
        lineHeight = dp2px(context, 2)

        val holder = holder
        holder.addCallback(this)
        setZOrderOnTop(true)
        holder.setFormat(PixelFormat.TRANSPARENT)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        JL_Log.d(
            TAG, "surfaceCreated",
            "getWidth : $width, getHeight : $height --> ${pxToDp(context, height.toFloat())}"
        )
        rect.set(
            paddingLeft.toFloat(), paddingTop.toFloat(),
            (width - paddingRight).toFloat(), (height - paddingBottom).toFloat()
        )
        centerX = rect.width() / 2f
        centerY = height / 2f
        spectrumCount =
            ((rect.width() - strokeWidth) / (itemMargin + strokeWidth)).roundToInt() + 1
        renderThread = RenderThread(holder)
        isRunning = true
        renderThread?.start()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        JL_Log.d(
            TAG, "surfaceChanged",
            "width : $width, height : $height, getWidth : ${this.width}, getHeight : ${this.height} --> ${
                pxToDp(
                    context,
                    this.height.toFloat()
                )
            }"
        )
        rect.set(
            paddingLeft.toFloat(), paddingTop.toFloat(),
            (width - paddingRight).toFloat(), (height - paddingBottom).toFloat()
        )
        centerX = rect.width() / 2f
        centerY = height / 2f
        spectrumCount =
            ((rect.width() - strokeWidth) / (itemMargin + strokeWidth)).roundToInt() + 1
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        isRunning = false
        renderThread?.let {
            try {
                it.join()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            renderThread = null
        }
    }

    open fun release() {
        releaseVisualizer()
        setRawAudioBytes(FloatArray(0))
    }

    /** 设置原始音频振幅数据，供渲染线程消费 */
    fun setRawAudioBytes(data: FloatArray) {
        if (data.isEmpty() || spectrumCount <= 0) return
        synchronized(rawAudioBytes) {
            val itemCount = spectrumCount.coerceAtMost(MAX_SAMPLES)
            for (i in 0 until itemCount) {
                rawAudioBytes[i] = if (i < data.size) data[i] else 0f
            }
        }
    }

    fun setAudioSessionId(audioSessionId: Int): Boolean {
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        releaseVisualizer()
        //初始化
        Visualizer(audioSessionId).let {
            visualizer = it
            it.captureSize = Visualizer.getCaptureSizeRange()[1]
            //设置数据回调
            it.setDataCaptureListener(object : OnDataCaptureListener {
                override fun onWaveFormDataCapture(
                    visualizer: Visualizer?,
                    waveform: ByteArray?,
                    samplingRate: Int
                ) {
                }

                override fun onFftDataCapture(
                    visualizer: Visualizer?,
                    fft: ByteArray,
                    samplingRate: Int
                ) {
                    val n = fft.size
                    val magnitudes = FloatArray(n / 2 + 1)
                    magnitudes[0] = abs(fft[0].toInt()).toFloat() // DC
                    magnitudes[n / 2] = abs(fft[1].toInt()).toFloat() // Nyquist
                    for (k in 1..<n / 2) {
                        val i = k * 2
                        //优化振幅效果，频幅/2
                        magnitudes[k] =
                            hypot(fft[i].toDouble(), fft[i + 1].toDouble()).toFloat() / 2f
                    }
                    setRawAudioBytes(magnitudes)
                }
            }, Visualizer.getMaxCaptureRate() / 2, false, true)
            it.setEnabled(true) //开启采集
        }
        return true
    }

    private fun drawView(canvas: Canvas) {
        if (!isVisualizationEnabled || spectrumCount <= 0) return
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        val localData: FloatArray
        synchronized(rawAudioBytes) {
            localData = rawAudioBytes.clone()
        }

        val maxUpY = paddingTop.toFloat()
        var maxBottomY = (paddingTop + rect.height()).toInt()
        if (maxBottomY > (height - paddingBottom)) {
            maxBottomY = height - paddingBottom
        }

        for (i in 0 until spectrumCount) {
            val value = localData[i]
            val x = (paddingLeft + rect.width() * i / spectrumCount + itemMargin).toInt().toFloat()
            var upY =
                (centerY - lineHeight - spectrumRatio * value).toInt().toFloat()
            if (upY < maxUpY) {
                upY = maxUpY
            }
            var bottomY = (centerY + lineHeight + spectrumRatio * value).toInt().toFloat()
            if (bottomY > maxBottomY) {
                bottomY = maxBottomY.toFloat()
            }
            canvas.drawLine(x, centerY, x, upY, paint)
            canvas.drawLine(x, centerY, x, bottomY, paint)
        }
    }

    private fun releaseVisualizer() {
        visualizer?.let {
            it.enabled = false
            it.release()
        }
        visualizer = null
    }

    /** 渲染线程，控制帧率 */
    private inner class RenderThread(private val surfaceHolder: SurfaceHolder) : Thread() {
        private var lastFrameTime: Long = System.currentTimeMillis()

        override fun run() {
            while (isRunning) {
                val currentTime = System.currentTimeMillis()
                val elapsedTime = currentTime - lastFrameTime

                if (elapsedTime < TARGET_FRAME_TIME_MS) {
                    try {
                        val sleepTime = TARGET_FRAME_TIME_MS - elapsedTime
                        sleep(sleepTime)
                    } catch (_: InterruptedException) {
                        currentThread().interrupt()
                        break
                    }
                    continue
                }

                lastFrameTime = currentTime
                var canvas: Canvas? = null
                try {
                    canvas = surfaceHolder.lockCanvas()
                    if (canvas != null) {
                        drawView(canvas)
                    }
                } finally {
                    if (canvas != null) {
                        surfaceHolder.unlockCanvasAndPost(canvas)
                    }
                }
            }
        }
    }
}
