package com.jieli.ai.glasses.ui.mine.account_security

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.jieli.ai.glasses.databinding.DialogDeleteAccountBinding

/**
 * 注销帐号确认弹窗
 *
 * @ClassName:      DeleteAccountDialog
 * @Description:     确认注销帐号操作，提示注销后不可恢复
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/22 15:22
 */
class DeleteAccountDialog : DialogFragment() {
    private lateinit var binding: DialogDeleteAccountBinding
    private var confirmCallback: (() -> Unit)? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        dialog?.requestWindowFeature(Window.FEATURE_NO_TITLE)
        binding = DialogDeleteAccountBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        isCancelable = false

        dialog?.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            val params = attributes
            params.width = WindowManager.LayoutParams.MATCH_PARENT
            params.height = WindowManager.LayoutParams.MATCH_PARENT
            attributes = params
        }

        binding.tvCancel.setOnClickListener {
            dismissAllowingStateLoss()
        }

        binding.tvConfirm.setOnClickListener {
            confirmCallback?.invoke()
            dismissAllowingStateLoss()
        }
    }

    companion object {
        private const val TAG = "DeleteAccountDialog"

        fun show(
            fragmentManager: FragmentManager,
            confirmCallback: (() -> Unit)? = null
        ) {
            if (fragmentManager.findFragmentByTag(TAG) == null) {
                DeleteAccountDialog().apply {
                    this.confirmCallback = confirmCallback
                }.show(fragmentManager, TAG)
            }
        }
    }
}
