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
import com.jieli.ai.glasses.databinding.DialogIdentityVerificationBinding
import com.jieli.ai.glasses.databinding.ViewInputSmsCodeBinding
import com.jieli.ai.glasses.util.PhoneNumberUtil.maskPhoneNumber

/**
 * 身份验证弹窗
 *
 * @ClassName:      IdentityVerificationDialog
 * @Description:    短信验证码身份验证，确认是本人操作
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/21
 */
class IdentityVerificationDialog : DialogFragment() {
    private lateinit var binding: DialogIdentityVerificationBinding
    private var phoneNumber: String = ""

    //    private var sendCode: ((String) -> Unit)? = null
    private var onInit: ((ViewInputSmsCodeBinding) -> Unit)? = null

    private var confirmCallback: ((String) -> Unit)? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        dialog?.requestWindowFeature(Window.FEATURE_NO_TITLE)
        binding = DialogIdentityVerificationBinding.inflate(inflater, container, false)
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
        //加密处理：13800138000 -> 138******00
        binding.tvMaskedPhone.text = maskPhoneNumber(phoneNumber)

        binding.tvCancel.setOnClickListener {
            dismissAllowingStateLoss()
        }

        binding.tvConfirm.setOnClickListener {
            val code = binding.viewInputSmsCode.etInputCode.text.toString()
            confirmCallback?.invoke(code)
            dismissAllowingStateLoss()
        }
        binding.viewInputSmsCode.vInputDivider.visibility = View.VISIBLE
        onInit?.invoke(binding.viewInputSmsCode)
    }

    companion object {
        private const val TAG = "IdentityVerificationDialog"

        fun show(
            fragmentManager: FragmentManager,
            phoneNumber: String = "",
//            sendCode: ((String) -> Unit),
            onInit: ((ViewInputSmsCodeBinding) -> Unit)? = null,
            confirmCallback: ((String) -> Unit)? = null
        ) {
            if (fragmentManager.findFragmentByTag(TAG) == null) {
                IdentityVerificationDialog().apply {
                    this.phoneNumber = phoneNumber
//                    this.sendCode = sendCode
                    this.onInit = onInit
                    this.confirmCallback = confirmCallback
                }.show(fragmentManager, TAG)
            }
        }


    }
}
