package com.jieli.ai.glasses.ui.base

import android.content.DialogInterface
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.util.ToastUtil
import com.jieli.bluetooth.utils.JL_Log
import kotlin.math.roundToInt

/**
 * @author zqjasonZhong
 * @since 2023/3/9
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 基类DialogFragment
 */
abstract class BaseDialogFragment : DialogFragment() {
    protected var TAG = javaClass.simpleName

    var isShow = false
        private set

    override fun show(manager: FragmentManager, tag: String?) {
//        super.show(manager, tag);
        isShow = true
        val ft = manager.beginTransaction()
        ft.add(this, tag)
        ft.commitAllowingStateLoss()
    }

    override fun onResume() {
        isShow = true
        super.onResume()
    }

    override fun dismiss() {
        isShow = false
        super.dismissAllowingStateLoss()
    }

    override fun onDismiss(dialog: DialogInterface) {
        isShow = false
        super.onDismiss(dialog)
    }

    override fun onDestroyView() {
        isShow = false
        super.onDestroyView()
    }

    val screenWidth: Int
        get() {
            val displayMetrics = displayMetrics
            return displayMetrics?.widthPixels ?: 0
        }

    val screenHeight: Int
        get() {
            val displayMetrics = displayMetrics
            return displayMetrics?.heightPixels ?: 0
        }

    /**
     * 对话框最大宽度(单位:像素)
     *
     * 宽屏设备(平板、折叠屏展开)上按屏宽比例算出的宽度会被拉伸，用此值限制上限；为 0 表示不限制。
     */
    protected val dialogMaxWidth: Int
        get() = resources.getDimensionPixelSize(R.dimen.dialog_max_width)

    /**
     * 把已算好的对话框宽度限制在最大宽度以内
     *
     * @param width 期望宽度(像素)
     * @return 限制后的宽度(像素)
     */
    protected fun clampDialogWidth(width: Int): Int {
        val maxWidth = dialogMaxWidth
        return if (maxWidth > 0) minOf(width, maxWidth) else width
    }

    /**
     * 按屏宽比例计算对话框宽度，并在宽屏设备上限制最大值，避免对话框被拉伸
     *
     * @param rate 屏宽比例，通常为 0.0~1.0
     * @return 对话框宽度(像素)
     */
    protected fun dialogWidth(rate: Float): Int {
        val width = screenWidth
        if (width <= 0) return WindowManager.LayoutParams.WRAP_CONTENT
        return clampDialogWidth((rate * width).roundToInt())
    }

    protected fun showTips(tips: String) {
        if (tips.isEmpty()) return
        ToastUtil.showTips(requireContext(), tips)
        JL_Log.i(TAG, tips)
    }

    private val displayMetrics: DisplayMetrics?
        get() {
            if (context == null) return null
            return if (requireContext().resources == null) null else requireContext().resources.displayMetrics
        }
}