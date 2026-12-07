package com.jieli.ai.glasses.ui.mine.account_security

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.addCallback
import androidx.core.widget.addTextChangedListener
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.FragmentBindNewPhoneBinding
import com.jieli.ai.glasses.tool.http.interfaces.Callback
import com.jieli.ai.glasses.tool.http.model.Error
import com.jieli.ai.glasses.ui.base.BaseSmsCodeFragment
import com.jieli.ai.glasses.util.PhoneNumberUtil

/**
 * 绑定新手机号页面
 *
 * @ClassName:      BindNewPhoneFragment
 * @Description:     输入新手机号和短信验证码完成绑定
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/21 20:21
 */
class BindNewPhoneFragment : BaseSmsCodeFragment() {
    companion object {
        fun newInstance() = BindNewPhoneFragment()
        const val KEY_BIND_KEY = "key_bind_key"
    }

    private lateinit var binding: FragmentBindNewPhoneBinding
    private var key: String = ""
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentBindNewPhoneBinding.inflate(inflater, container, false)
        key = arguments?.getString(KEY_BIND_KEY) ?: ""
        if (key.isEmpty()) {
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
        initSmsCode(binding.viewInputSmsCode, null, null)
    }

    private fun initClick() {
        binding.btnBack.setOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner) {
            requireActivity().finish()
        }
        binding.etPhoneNumber.addTextChangedListener { editable ->
            val phoneNumber = editable?.toString()?.trim() ?: ""
            sendCodeViewHolder.phoneNumber = phoneNumber
            checkBindNewPhoneEnv()
        }
        binding.viewInputSmsCode.etInputCode.addTextChangedListener { editable ->
            checkBindNewPhoneEnv()
        }
        // 确定按钮
        binding.btnConfirm.setOnClickListener { view ->
            view.isClickable = false
            val phone = binding.etPhoneNumber.text.toString()
            val smsCode = binding.viewInputSmsCode.etInputCode.text.toString()
            //  调用绑定新手机号接口
            viewModel.bindNewPhone(key, phone, smsCode, object : Callback<Boolean> {
                override fun onResult(result: Boolean?) {
                    //  处理绑定结果
                    showTips(getString(R.string.bind_new_phone_success))
                    // 　　同步用户信息
                    viewModel.updateUserInfo(object : Callback<Boolean> {
                        override fun onResult(result: Boolean?) {
                            requireActivity().finish()
                        }

                        override fun onError(error: Error?) {
                            view.isClickable = true
                        }
                    })
                }

                override fun onError(error: Error?) {
                    showTips(error?.message ?: getString(R.string.op_failed))
                    view.isClickable = true
                }
            })
        }
    }

    private fun checkBindNewPhoneEnv() {
        val phone = binding.etPhoneNumber.text.toString()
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
