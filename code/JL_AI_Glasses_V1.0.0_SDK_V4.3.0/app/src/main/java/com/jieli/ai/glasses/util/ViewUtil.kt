package com.jieli.ai.glasses.util

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.Window
import android.widget.CompoundButton
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.jieli.ai.glasses.databinding.ItemSettingSwitchBinding
import com.jieli.ai.glasses.databinding.ItemSettingTextBinding
import com.jieli.bluetooth.utils.CommonUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Arrays

/**
 * @author zqjasonZhong
 * @since 2024/1/18
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 控件拓展工具
 */

fun View.setViewVisibility(visibility: Int) {
    if (this.visibility != visibility) {
        this.visibility = visibility
    }
}

fun View.show() = setViewVisibility(View.VISIBLE)

fun View.hide() = setViewVisibility(View.INVISIBLE)

fun View.gone() = setViewVisibility(View.GONE)

fun View.isShow(): Boolean = isVisible

fun View.isHide(): Boolean = isInvisible

fun View.isGone(): Boolean = visibility == View.GONE

fun Context.getView(layoutId: Int): View = LayoutInflater.from(this).inflate(layoutId, null, false)

/**
 * 边到边 + 深色系统栏图标(浅色页面用)
 *
 * App 的界面是**纯浅色**的(主题父类 Theme.MaterialComponents.Light，各页背景都是白/浅灰)，
 * 而 enableEdgeToEdge() 默认按**系统深色模式**决定系统栏图标的明暗: 系统开着深色模式就下发白色
 * 图标，落在白色页面上等于隐身。所以这里固定成 SystemBarStyle.light，让图标颜色跟着 App 自己的
 * 浅色界面走，而不是跟着系统设置走。
 */
fun ComponentActivity.enableEdgeToEdgeLight() = enableEdgeToEdge(
    statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
    navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
)

/**
 * 边到边 + 浅色系统栏图标(深色页面用)
 *
 * 相机扫码、媒体预览这类黑底页，图标必须反过来固定成浅色: 否则在系统浅色模式下会下发黑色图标，
 * 黑底上一样看不见。
 */
fun ComponentActivity.enableEdgeToEdgeDark() = enableEdgeToEdge(
    statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
    navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
)

class ViewUtil {

    companion object {

        private var clickJob: Job? = null

        /**
         * 默认时间窗口
         */
        private const val DEFAULT_DURATION = 1000L

        /**
         * 命中时间戳
         */
        private var hitArray: LongArray? = null

        /**
         * 设置沉浸式状态栏
         *
         * @param window 窗口控件
         * @param isLight 是否高亮
         */
        fun setImmersiveStateBar(window: Window, isLight: Boolean = true) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.KITKAT) return
            var systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE

            if (isLight && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                systemUiVisibility = systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            }

            window.decorView.systemUiVisibility = systemUiVisibility

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                window.statusBarColor = Color.TRANSPARENT
            }
        }

        /**
         * DP转换PX
         *
         * @param context 上下文
         * @param dp 值
         */
        fun dp2px(context: Context, dp: Int): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            context.resources.displayMetrics
        ).toInt()

        /**
         * 获取APP版本号
         * @param context 上下文
         * @return Int 版本号
         */
        fun getAppVersion(context: Context): Int {
            val pm = context.packageManager
            return try {
                if (Build.VERSION.SDK_INT >= 28) {
                    pm.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
                } else {
                    pm.getPackageInfo(context.packageName, 0).versionCode
                }
            } catch (var3: PackageManager.NameNotFoundException) {
                var3.printStackTrace()
                0
            }
        }

        /**
         * 获取APP版本名
         * @param context 上下文
         * @return String 版本号
         */
        fun getAppVersionName(context: Context): String {
            val pm = context.packageManager
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(
                        context.packageName,
                        PackageManager.PackageInfoFlags.of(0)
                    ).versionName ?: "0.0.0"
                } else {
                    pm.getPackageInfo(context.packageName, 0).versionName ?: "0.0.0"
                }
            } catch (var3: PackageManager.NameNotFoundException) {
                var3.printStackTrace()
                "0.0.0"
            }
        }

        /**
         * 防止快速点击事件
         */
        fun banQuickClick(scope: CoroutineScope, time: Long = 300, handler: () -> Unit) {
            clickJob?.cancel()
            clickJob = scope.launch {
                delay(time)
                handler()
                clickJob = null
            }
        }

        /**
         * 打印Hex数值
         */
        fun printHexValue(value: Int, isLong: Boolean = false): String = if (isLong) {
            CommonUtil.formatString("0x%08X(%d)", value, value)
        } else {
            CommonUtil.formatString("0x%04X(%d)", value, value)
        }

        /**
         * 获取TextView的高度
         */
        fun getTextViewHeight(textView: TextView): Int {
            val layout = textView.layout ?: return 0
            val desired = layout.getLineTop(textView.lineCount)
            val padding = textView.compoundPaddingTop + textView.compoundPaddingBottom
            return desired + padding
        }

        /**
         * 判断 RecyclerView 中指定位置的 item 是否在屏幕可见区域内
         *
         * @param recyclerView      RecyclerView 实例
         * @param position          要检查的 item 在 adapter 中的位置
         * @param completelyVisible 是否要求完全可见 (true: 完全可见, false: 部分可见)
         * @return true 表示在可见区域内
         */
        fun isItemVisible(
            recyclerView: RecyclerView,
            position: Int,
            completelyVisible: Boolean
        ): Boolean {
            val viewHolder = recyclerView.findViewHolderForAdapterPosition(position) ?: return false
            val view = viewHolder.itemView
            val rect = Rect()
            // 获取 view 相对于 RecyclerView 的可见矩形
            val isVisible = recyclerView.getChildVisibleRect(view, rect, null)

            if (!isVisible) {
                // view 完全不可见
                return false
            }

            if (completelyVisible) {
                // 检查是否完全可见：rect 的大小应等于 view 的大小
                return rect.width() == view.getWidth() && rect.height() == view.getHeight()
            } else {
                // 部分可见即可
                return true
            }
        }

        /**
         * 更新设置文本布局
         *
         * @param binding 布局
         * @param title 标题
         * @param desc 描述
         * @param value 值
         * @param iconId 图标
         * @param isShowArrow 是否显示箭头
         * @param onClickListener 点击事件
         */
        fun updateSettingsText(
            binding: ItemSettingTextBinding,
            title: String? = null,
            desc: String? = null,
            value: String? = null,
            iconId: Int? = null,
            isShowArrow: Boolean? = null,
            onClickListener: View.OnClickListener? = null
        ) {

            binding.apply {
                title?.let {
                    tvTitle.text = it
                }
                desc?.let {
                    if (it.isEmpty()) {
                        tvDesc.gone()
                    } else {
                        tvDesc.show()
                        tvDesc.text = it
                    }
                }
                value?.let {
                    if (it.isEmpty()) {
                        tvValue.hide()
                    } else {
                        tvValue.show()
                        tvValue.text = it
                    }
                }
                iconId?.let {
                    if (it == 0) {
                        ivIcon.gone()
                    } else {
                        ivIcon.show()
                        ivIcon.setImageResource(it)
                    }
                }
                isShowArrow?.let {
                    if (it) {
                        ivArrow.show()
                    } else {
                        ivArrow.gone()
                    }
                }
                onClickListener?.let {
                    root.setOnClickListener(it)
                }
            }
        }


        /**
         * 更新设置开关布局
         *
         * @param binding 布局
         * @param title 标题
         * @param desc 描述
         * @param isChecked 开关状态
         * @param onCheckedChangeListener 开关点击事件
         */
        fun updateSettingSwitch(
            binding: ItemSettingSwitchBinding,
            title: String? = null,
            desc: String? = null,
            isChecked: Boolean? = null,
            onCheckedChangeListener: CompoundButton.OnCheckedChangeListener? = null
        ) {
            binding.apply {
                title?.let {
                    tvTitle.text = it
                }
                desc?.let {
                    if (it.isEmpty()) {
                        tvDesc.gone()
                    } else {
                        tvDesc.show()
                        tvDesc.text = it
                    }
                }
                isChecked?.let {
                    sBtnSwitch.isChecked = it
                }
                onCheckedChangeListener?.let {
                    sBtnSwitch.setOnCheckedChangeListener(it)
                }
            }
        }

        /**
         * 判断是否多次点击
         *
         * @param requiredClicks 需要点击次数
         * @param duration 间隔时间
         * @return 剩余点击次数
         */
        fun checkMultiClick(requiredClicks: Int = 2, duration: Long = DEFAULT_DURATION): Int {
            if (requiredClicks <= 0) return 0
            if (null == hitArray || hitArray?.size != requiredClicks) {
                hitArray = LongArray(requiredClicks)
            }
            hitArray?.let { array ->
                // 1. 将数组所有元素左移一位，丢弃最早的时间
                System.arraycopy(array, 1, array, 0, array.size - 1)
                // 2. 将当前点击时间存入数组最后一位
                val currentTime = System.currentTimeMillis()
                array[array.size - 1] = currentTime
                for ((i, time) in array.withIndex()) {
                    if (time >= (currentTime - duration)) {
                        if (i == 0) { //触发功能
                            Arrays.fill(array, 0L) //触发后重置
                        }
                        return i
                    }
                }
            }
            return requiredClicks - 1
        }

        /**
         * 格式化时长
         *
         * 补零成 mm:ss（超过 1 小时为 hh:mm:ss）—— 录音时长是"跳动的秒表"，位数不固定会让
         * 文字宽度每秒抖一下；`%2d` 是空格补位，还会出现 " 0: 0" 这种不像时间的写法。
         *
         * @param duration 时长
         * @return 格式化字符串
         */
        fun formatSecond(duration: Int): String {
            val hour = duration / 3600 % 24
            val min = duration / 60 % 60
            val sec = duration % 60
            if (hour > 0) {
                return CommonUtil.formatString("%02d:%02d:%02d", hour, min, sec)
            }
            return CommonUtil.formatString("%02d:%02d", min, sec)
        }
    }
}