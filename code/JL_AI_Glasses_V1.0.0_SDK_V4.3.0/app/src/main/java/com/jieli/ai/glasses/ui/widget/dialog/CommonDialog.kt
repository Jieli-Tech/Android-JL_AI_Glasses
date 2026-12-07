package com.jieli.ai.glasses.ui.widget.dialog

import android.annotation.SuppressLint
import android.content.ComponentCallbacks
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.annotation.FloatRange
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.jieli.ai.glasses.ui.base.BaseDialogFragment
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.show
import com.jieli.bluetooth.utils.JL_Log
import kotlin.math.roundToInt

/**
 * @author zqjasonZhong
 * @since 2023/5/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 通用对话框
 */
abstract class CommonDialog(val builder: Builder) : BaseDialogFragment() {

    /**
     * 对话框窗口的 RootView
     *
     * 用于配置回调之外再挂一层布局期自检：快速来回旋转时，系统偶尔不会把这次配置变化
     * 派发给对话框（实测日志里会缺一次 applyWindowSize），窗口就会停在旧方向的像素宽度上。
     */
    private var dialogDecorView: View? = null

    companion object {
        /**
         * 更新文本样式
         *
         * @param textView 文本控件
         * @param style 样式
         * @param dialog 对话框
         */
        fun updateTextStyle(textView: TextView, style: TextStyle?, dialog: CommonDialog) {
            textView.apply {
                if (style == null) gone() else show()
                style?.let {
                    text = it.text
                    if (it.color != 0) {
                        setTextColor(ContextCompat.getColor(context, it.color))
                    }
                    if (it.size > 0) {
                        textSize = it.size.toFloat()
                    }
                    typeface =
                        if (it.isBold) Typeface.DEFAULT_BOLD else Typeface.defaultFromStyle(Typeface.NORMAL)
                    gravity = it.gravity
                    it.margins?.let { array ->
                        if (array.size == 4) {
                            val lp = layoutParams as ConstraintLayout.LayoutParams
                            lp.setMargins(array[0], array[1], array[2], array[3])
                            layoutParams = lp
                        }
                    }
                    it.onClick?.let { listener ->
                        setOnClickListener { view ->
                            listener.onClick(dialog, view)
                        }
                    }
                    setCompoundDrawablesRelativeWithIntrinsicBounds(0, it.topDrawableRes, 0, 0)
                }
            }
        }

        /**
         * 更新按钮样式
         * @param button 按钮控件
         * @param style 样式
         * @param dialog 对话框
         * @param defaultText 默认文本
         */
        fun updateButtonStyle(
            button: Button, style: ButtonStyle?, dialog: CommonDialog,
            defaultText: String
        ) {
            button.apply {
                if (style == null) gone() else show()
                style?.let {
                    text = it.text.ifEmpty { defaultText }
                    if (it.color != 0) {
                        setTextColor(ContextCompat.getColor(context, it.color))
                    }
                    if (it.size > 0) {
                        textSize = it.size.toFloat()
                    }
                    typeface =
                        if (it.isBold) Typeface.DEFAULT_BOLD else Typeface.defaultFromStyle(Typeface.NORMAL)
                    gravity = it.gravity
                    setOnClickListener { view ->
                        it.onClick?.onClick(dialog, view)
                        dialog.dismiss()
                    }
                }
            }
        }
    }

    open class TextStyle(
        var text: String,
        var color: Int = 0,
        var size: Int = 0,
        var isBold: Boolean = false,
        var gravity: Int = Gravity.CENTER,
        var topDrawableRes: Int = 0,
        var margins: Array<Int>? = null,
        var onClick: OnViewClick? = null
    ) {
        override fun toString(): String {
            return "${javaClass.simpleName}(text='$text', color=$color, size=$size, isBold=$isBold, " +
                    "gravity=$gravity, onClick=$onClick, topDrawableRes=$topDrawableRes)"
        }
    }

    fun interface OnViewClick {

        fun onClick(dialog: CommonDialog, view: View)
    }

    class ButtonStyle(
        text: String,
        color: Int = 0,
        size: Int = 0,
        isBold: Boolean = false,
        gravity: Int = Gravity.CENTER,
        topDrawableRes: Int = 0,
        margins: Array<Int>? = null,
        onClick: OnViewClick? = null
    ) : TextStyle(text, color, size, isBold, gravity, topDrawableRes, margins, onClick)

    @SuppressLint("ResourceAsColor")
    override fun onStart() {
        super.onStart()
        val window = requireDialog().window
        window?.apply {
            val mLayoutParams = attributes

            if (builder.isImmersive) {
                mLayoutParams.flags =
                    mLayoutParams.flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    mLayoutParams.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }

            mLayoutParams.dimAmount = builder.dimAmount
            mLayoutParams.gravity = builder.gravity
            mLayoutParams.flags = mLayoutParams.flags or WindowManager.LayoutParams.FLAG_DIM_BEHIND

            if (builder.x != 0) mLayoutParams.x = builder.x
            if (builder.y != 0) mLayoutParams.y = builder.y

            attributes = mLayoutParams
            applyWindowSize()
            //窗口重新布局时按当前屏幕尺寸自检一次，兜住「配置变化回调漏发」的情况
            dialogDecorView = decorView
            decorView.viewTreeObserver.removeOnGlobalLayoutListener(globalLayoutListener)
            decorView.viewTreeObserver.addOnGlobalLayoutListener(globalLayoutListener)
            val color =
                if (builder.backgroundColor == 0) Color.TRANSPARENT else ContextCompat.getColor(
                    requireContext(),
                    builder.backgroundColor
                )
            setBackgroundDrawable(color.toDrawable())
            decorView.rootView?.setBackgroundColor(color)

            if (builder.isImmersive) {
                setupImmersiveMode()
            }
        }
    }

    //会导致部分手机显示黑色背景
    /*override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_TITLE, android.R.style.Theme_Light_NoTitleBar)
    }*/

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        requireDialog().requestWindowFeature(Window.FEATURE_NO_TITLE)
        return createView(inflater, container, savedInstanceState)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireDialog().setCanceledOnTouchOutside(builder.cancelable)
        isCancelable = builder.cancelable
        //Activity 声明了 configChanges，旋转不会重建对话框，只能自己监听配置变化重算窗口尺寸
        requireContext().applicationContext.registerComponentCallbacks(configurationCallbacks)
    }

    override fun onResume() {
        super.onResume()
        //锁屏/后台期间旋转后恢复时，onStart 可能先于配置更新执行，这里再兜底重算一次
        applyWindowSize()
        //解锁瞬间窗口已可见但资源配置可能还没切换完，下一帧按最终尺寸再校正一次
        dialog?.window?.decorView?.post { applyWindowSize() }
    }

    override fun onDestroyView() {
        dialogDecorView?.viewTreeObserver?.removeOnGlobalLayoutListener(globalLayoutListener)
        dialogDecorView = null
        context?.applicationContext?.unregisterComponentCallbacks(configurationCallbacks)
        super.onDestroyView()
    }

    abstract fun createView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View

    private fun setupImmersiveMode() {
        val window = requireDialog().window ?: return
        val decorView = window.decorView

        window.statusBarColor = Color.TRANSPARENT
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)

        WindowCompat.setDecorFitsSystemWindows(window, false)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            var systemUiVisibility = decorView.systemUiVisibility
            systemUiVisibility =
                systemUiVisibility or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE

            if (builder.isLightStatusBar) {
                systemUiVisibility = systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            } else {
                systemUiVisibility =
                    systemUiVisibility and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            }

            decorView.systemUiVisibility = systemUiVisibility
        } else {
            val controller = WindowInsetsControllerCompat(window, decorView)
            controller.isAppearanceLightStatusBars = builder.isLightStatusBar
        }
    }

    /**
     * 按当前屏幕尺寸重新计算窗口宽高
     *
     * 窗口宽高是按屏宽/屏高比例算出的**绝对像素**。Activity 声明了 orientation|screenSize 的
     * configChanges，横竖屏切换既不重建 Activity 也不重建对话框，onStart 又只在「首次显示」
     * 和「重新可见」时执行，因此旧方向的像素值会一直留着：
     * 竖屏(1080px)转横屏(2340px)后对话框只剩不到一半宽，再转回竖屏又会超出屏宽被裁剪。
     * 所以除 onStart 外，配置变化与 onResume 时都要重算一次。
     */
    private fun applyWindowSize() {
        val window = dialog?.window ?: return
        val expectedWidth =
            if (builder.widthRate == 0f) WindowManager.LayoutParams.WRAP_CONTENT
            else dialogWidth(builder.widthRate)
        val expectedHeight =
            if (builder.heightRate == 0f) WindowManager.LayoutParams.WRAP_CONTENT
            else (builder.heightRate * screenHeight).roundToInt()
        val layoutParams = window.attributes
        //尺寸没变就别再 setAttributes：GlobalLayout 回调里重设会再触发一次布局，来回死循环
        if (layoutParams.width == expectedWidth && layoutParams.height == expectedHeight) return
        layoutParams.width = expectedWidth
        layoutParams.height = expectedHeight
        window.attributes = layoutParams
        JL_Log.d(
            TAG, "applyWindowSize",
            "screen : ${screenWidth}x${screenHeight}, window : ${layoutParams.width}x${layoutParams.height}"
        )
    }

    /**
     * 布局期尺寸自检
     *
     * 快速来回旋转时配置变化回调可能漏发（实测日志里缺过一次，窗口停在横屏宽度 1680
     * 而屏幕已是竖屏 1176），只靠回调无法自愈。窗口每次重新布局时比对一次期望宽度，
     * 不一致就重算。
     */
    private val globalLayoutListener = ViewTreeObserver.OnGlobalLayoutListener {
        applyWindowSize()
    }

    /**
     * 屏幕配置变化监听
     *
     * 锁屏期间旋转手机、解锁后回到 App 时，配置变化的派发可能晚于 onStart，
     * 只靠生命周期回调会按旧方向的 displayMetrics 算宽度。注册到 applicationContext
     * 可以保证配置一更新就重算，不受 Activity 是否重建影响。
     */
    private val configurationCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            applyWindowSize()
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun onLowMemory() = Unit
    }

    abstract class Builder {
        var gravity: Int = Gravity.CENTER

        @FloatRange(from = 0.0, to = 1.0)
        var widthRate: Float = 0.9f

        @FloatRange(from = 0.0, to = 1.0)
        var heightRate: Float = 0f
        var cancelable: Boolean = true
        var x: Int = 0
        var y: Int = 0
        var backgroundColor: Int = 0

        @FloatRange(from = 0.0, to = 1.0)
        var dimAmount: Float = 0.5f

        var isImmersive: Boolean = false

        var isLightStatusBar: Boolean = true

        abstract fun build(): CommonDialog

        override fun toString(): String {
            return "Builder(gravity=$gravity, widthRate=$widthRate, heightRate=$heightRate, cancelable=$cancelable, x=$x, y=$y, " +
                    "dimAmount=$dimAmount, isImmersive=$isImmersive)"
        }
    }
}