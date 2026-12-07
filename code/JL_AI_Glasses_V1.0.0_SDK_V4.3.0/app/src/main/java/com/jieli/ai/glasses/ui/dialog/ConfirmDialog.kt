package com.jieli.ai.glasses.ui.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.jieli.ai.glasses.databinding.DialogConfirmBinding

/**
 * 确认弹窗：底部弹出，半透明灰色背景，两个按钮（确定 + 取消）
 *
 * @ClassName:      ConfirmDialog
 * @Description:    确认弹窗
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/17 14:26
 */
class ConfirmDialog : DialogFragment() {
    private lateinit var binding: DialogConfirmBinding
    private var callback: ((Boolean) -> Unit)? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        dialog?.requestWindowFeature(Window.FEATURE_NO_TITLE)
        binding = DialogConfirmBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        isCancelable = false
        dialog?.window?.apply {
            // 设置窗口背景颜色为透明（去除系统默认的白/灰色背景）
            setBackgroundDrawableResource(android.R.color.transparent)

            // 将背景遮罩（阴影）透明度设置为 0
            setDimAmount(0f)
            val params = attributes
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_DIM_BEHIND
            params.width = WindowManager.LayoutParams.MATCH_PARENT
            params.height = WindowManager.LayoutParams.MATCH_PARENT
            attributes = params
        }

        binding.llConfirm.setOnClickListener {
            callback?.invoke(true)
            dismissAllowingStateLoss()
        }

        binding.llCancel.setOnClickListener {
            callback?.invoke(false)
            dismissAllowingStateLoss()
        }
    }

    companion object {
        private const val TAG = "ConfirmDialog"
        fun show(fragmentManager: FragmentManager, callback: ((Boolean) -> Unit)? = null) {
            // 防止重复添加
            if (fragmentManager.findFragmentByTag(TAG) == null) {
                ConfirmDialog().apply {
                    this.callback = callback
                }.show(fragmentManager, TAG)
            }
        }

        fun dismiss(fragmentManager: FragmentManager) {
            val dialog = fragmentManager.findFragmentByTag(TAG) as? DialogFragment
            dialog?.dismissAllowingStateLoss()
        }
    }
}
