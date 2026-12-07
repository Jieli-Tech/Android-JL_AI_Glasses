package com.jieli.ai.glasses.ui.mine.account_security

import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.addCallback
import androidx.annotation.RequiresApi
import androidx.core.os.bundleOf
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.GlassesApplication.Companion.application
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.databinding.FragmentAccountAndSecurityBinding
import com.jieli.ai.glasses.tool.http.UserConfigKit
import com.jieli.ai.glasses.tool.http.interfaces.Callback
import com.jieli.ai.glasses.tool.http.model.Error
import com.jieli.ai.glasses.ui.base.BaseSmsCodeFragment
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.login.LoginViewModel
import com.jieli.ai.glasses.ui.login.reset.ResetPasswordFragment

/**
 * 账号与安全页面
 *
 * @ClassName:      AccountAndSecurityFragment
 * @Description:     账号与安全相关操作：修改手机号、重置密码、注销账号、退出登录
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/20 17:38
 */
class AccountAndSecurityFragment : BaseSmsCodeFragment() {
    companion object {
        fun newInstance() = AccountAndSecurityFragment()
    }

    private lateinit var binding: FragmentAccountAndSecurityBinding
    private var phoneNumber: String? = null
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentAccountAndSecurityBinding.inflate(inflater, container, false)
        return binding.root
    }

    @RequiresApi(Build.VERSION_CODES.N)
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[LoginViewModel::class]
        initClick()
    }

    override fun onResume() {
        super.onResume()
        phoneNumber = UserConfigKit.getInstance().getMobile()
        initView()
    }

    private fun initView() {
        // 设置当前手机号
        binding.tvPhoneNumber.text = phoneNumber
    }

    private fun initClick() {
        binding.btnBack.setOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner) {
            requireActivity().finish()
        }

        // 修改手机号
        binding.clChangePhone.setOnClickListener {
            if (!viewModel.checkLoginState()) {
                showTips(getString(R.string.please_login))
                return@setOnClickListener
            }
            val userPhone = phoneNumber
            if (userPhone == null) return@setOnClickListener
            ChangePhoneDialog.show(childFragmentManager, userPhone) {
                //身份验证
                IdentityVerificationDialog.show(
                    childFragmentManager,
                    userPhone,
                    onInit = { binding ->
                        initSmsCode(binding, userPhone)
                    },
                ) { code ->
                    //验证身份
                    viewModel.authMobile(code, object : Callback<String?> {
                        override fun onResult(result: String?) {
                            //验证身份成功
                            if (result == null) {
                                showTips(getString(R.string.op_failed))
                                return
                            }
                            val key = result
                            //  跳转绑定新手机号界面
                            CommonActivity.startActivity(
                                requireContext(), BindNewPhoneFragment::class.java.canonicalName,
                                bundleOf(
                                    BindNewPhoneFragment.KEY_BIND_KEY to key
                                )
                            )
                        }

                        override fun onError(error: Error?) {
                            //验证身份失败
                            showTips(error?.message ?: getString(R.string.op_failed))
                        }
                    })
                }
            }
        }

        // 重置密码
        binding.clResetPassword.setOnClickListener {
            if (!viewModel.checkLoginState()) {
                showTips(getString(R.string.please_login))
                return@setOnClickListener
            }
            //  跳转重置密码页面
            val userPhone = phoneNumber
            if (userPhone == null) return@setOnClickListener
            CommonActivity.startActivity(
                requireContext(), ResetPasswordFragment::class.java.canonicalName,
                bundleOf(
                    Constants.KEY_PHONE_NUMBER to userPhone,
                    ResetPasswordFragment.KEY_NEED_LOGOUT to true
                )
            )
            // 重置成功后，需要退出登录
        }

        // 注销账号
        binding.clDeleteAccount.setOnClickListener {
            if (!viewModel.checkLoginState()) {
                showTips(getString(R.string.please_login))
                return@setOnClickListener
            }
            //注销帐号弹窗
            DeleteAccountDialog.show(childFragmentManager) {
                CommonActivity.startActivity(
                    requireContext(), DeleteAccountVerificationFragment::class.java.canonicalName,
                )
            }
        }

        // 退出登录
        binding.btnLogout.setOnClickListener { view ->
            if (!viewModel.checkLoginState()) {
                showTips(getString(R.string.please_login))
                return@setOnClickListener
            }
            //  处理退出登录逻辑
            view.isClickable = false
            viewModel.logout(object : Callback<Boolean> {
                override fun onResult(result: Boolean) {
                    // 清空当前全部的activity栈
                    //TODO 断开设备连接处理
                    view.isClickable = true
                    val application = application
                    if (application != null) {
                        application.exitLogin()
                    }
                }

                override fun onError(error: Error?) {
                    //退出登录失败
                    view.isClickable = true
                    showTips(error?.message ?: getString(R.string.op_failed))
                }
            })
        }
    }


}
