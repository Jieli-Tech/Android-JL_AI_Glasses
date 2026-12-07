package com.jieli.ai.glasses.ui.mine.account_security

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.addCallback
import androidx.core.widget.addTextChangedListener
import com.jieli.ai.glasses.GlassesApplication.Companion.application
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.FragmentDeleteAccountVerificationBinding
import com.jieli.ai.glasses.tool.http.UserConfigKit
import com.jieli.ai.glasses.tool.http.interfaces.Callback
import com.jieli.ai.glasses.tool.http.model.Error
import com.jieli.ai.glasses.ui.base.BaseSmsCodeFragment
import com.jieli.ai.glasses.util.PhoneNumberUtil

/**
 *
 * @ClassName:      DeleteAccountVerificationFragment
 * @Description:     注销账号-验证码验证
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/22 15:40
 */
class DeleteAccountVerificationFragment : BaseSmsCodeFragment() {
    companion object {
        fun newInstance() = DeleteAccountVerificationFragment()
    }

    private lateinit var binding: FragmentDeleteAccountVerificationBinding
    private lateinit var phoneNumber: String
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentDeleteAccountVerificationBinding.inflate(inflater, container, false)
        phoneNumber = UserConfigKit.getInstance().getMobile()
        if (phoneNumber.isEmpty()) {
            requireActivity().finish()
        }
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initView()
        initClick()
    }

    private fun initView() {
        binding.tvPhoneNumber.text =
            "${PhoneNumberUtil.getCountryCode()} ${PhoneNumberUtil.maskPhoneNumber(phoneNumber)}"
        initSmsCode(binding.viewInputSmsCode, phoneNumber, null)
    }

    private fun initClick() {
        binding.btnBack.setOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner) {
            requireActivity().finish()
        }
        binding.viewInputSmsCode.etInputCode.addTextChangedListener { editable ->
            checkBindNewPhoneEnv()
        }
        // 确定按钮
        binding.btnConfirm.setOnClickListener { view ->
            view.isClickable = false
            val smsCode = binding.viewInputSmsCode.etInputCode.text.toString()
            //  调用绑定新手机号接口
            viewModel.deleteAccount(smsCode, object : Callback<Boolean> {
                override fun onResult(result: Boolean?) {
                    //  处理绑定结果
                    showTips(getString(R.string.delete_account_success))
                    // 　　同步用户信息
                    view.isClickable = true
                    val application = application
                    if (application != null) {
                        application.exitLogin()
                    }
                }

                override fun onError(error: Error?) {
                    view.isClickable = true
                    showTips(error?.message ?: getString(R.string.op_failed))
                }
            })
        }
    }

    private fun checkBindNewPhoneEnv() {
        val phone = phoneNumber
        val smsCode = binding.viewInputSmsCode.etInputCode.text.toString()
        //检查手机号格式
        //检查smscode格式
        if (PhoneNumberUtil.isValid(phone)
            && PhoneNumberUtil.isValidSmsCode(smsCode)
        ) {
            binding.btnConfirm.isEnabled = true
            binding.btnConfirm.alpha = 1f
        } else {
            binding.btnConfirm.isEnabled = false
            binding.btnConfirm.alpha = 0.5f
        }
    }


}