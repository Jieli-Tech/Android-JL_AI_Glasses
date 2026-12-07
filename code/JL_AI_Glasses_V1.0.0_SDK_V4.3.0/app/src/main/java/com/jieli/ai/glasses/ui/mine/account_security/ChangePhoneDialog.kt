package com.jieli.ai.glasses.ui.mine.account_security

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.DialogChangePhoneBinding

/**
 * 更换绑定手机号确认弹窗
 *
 * @ClassName:      ChangePhoneDialog
 * @Description:    提示用户确认当前绑定手机号，点击"更换"进入修改流程
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/21
 */
class ChangePhoneDialog : DialogFragment() {
    private lateinit var binding: DialogChangePhoneBinding
    private var phoneNumber: String = ""
    private var changeCallback: (() -> Unit)? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        dialog?.requestWindowFeature(Window.FEATURE_NO_TITLE)
        binding = DialogChangePhoneBinding.inflate(inflater, container, false)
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

        binding.tvTitle.text = getString(R.string.change_phone_title)
        binding.tvPhoneInfo.text = getString(R.string.change_phone_tip, "+86 "+phoneNumber)

        binding.tvCancel.setOnClickListener {
            dismissAllowingStateLoss()
        }

        binding.tvConfirm.setOnClickListener {
            changeCallback?.invoke()
            dismissAllowingStateLoss()
        }
    }

    companion object {
        private const val TAG = "ChangePhoneDialog"

        fun show(
            fragmentManager: FragmentManager,
            phoneNumber: String,
            changeCallback: (() -> Unit)? = null
        ) {
            if (fragmentManager.findFragmentByTag(TAG) == null) {
                ChangePhoneDialog().apply {
                    this.phoneNumber = phoneNumber
                    this.changeCallback = changeCallback
                }.show(fragmentManager, TAG)
            }
        }
    }
}
