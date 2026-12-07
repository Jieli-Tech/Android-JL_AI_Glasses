package com.jieli.ai.glasses.ui.login.code

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.RequiresApi
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.databinding.FragmentSmsCodeBinding
import com.jieli.ai.glasses.tool.http.HttpManager
import com.jieli.ai.glasses.tool.http.UserConfigKit
import com.jieli.ai.glasses.tool.http.interfaces.Callback
import com.jieli.ai.glasses.tool.http.model.Error
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.login.LoginViewModel
import com.jieli.ai.glasses.ui.login.LoginViewModel.Companion.OP_VERIFY_CODE_LOGIN
import com.jieli.ai.glasses.ui.login.LoginViewModel.Companion.OP_VERIFY_CODE_REGISTER
import com.jieli.ai.glasses.ui.widget.dialog.CaptchaDialog

/**
 * SmsCodeFragment
 * @author zqjasonZhong
 * @since 2026/6/1
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 短信验证码界面，进入后先弹出图形验证码弹窗
 */
class SmsCodeFragment : BaseFragment() {

    private lateinit var binding: FragmentSmsCodeBinding
    private lateinit var viewModel: LoginViewModel

    /** 当前显示的图形验证码弹窗 */
    private var captchaDialog: CaptchaDialog? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentSmsCodeBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    @RequiresApi(Build.VERSION_CODES.M)
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val phoneNumber = arguments?.getString(Constants.KEY_PHONE_NUMBER) ?: run {
            finish()
            return
        }
        val captchaKey = arguments?.getString(Constants.KEY_CAPTCHA_KEY) ?: run {
            finish()
            return
        }
        val captchaValue = arguments?.getString(Constants.KEY_CAPTCHA_VALUE) ?: run {
            finish()
            return
        }
        val reuse = arguments?.getBoolean(Constants.KEY_REUSE) ?: run {
            finish()
            return
        }
        viewModel = ViewModelProvider(this)[LoginViewModel::class]
        viewModel.setCurrentPhoneNumber(phoneNumber)
        viewModel.setCachedCaptchaKey(captchaKey)
        initUI(phoneNumber)
        addObserver()

        // 进入页面后立即获取图形验证码
        if (!reuse) {
            viewModel.sendSmsCode(captchaValue)
        }
    }

    override fun onResume() {
        super.onResume()
        // App 退到后台期间进程可能被冻结导致倒计时不推进，回到前台时按当前时间校正一次
        viewModel.refreshCountdown()
    }

    private fun initUI(phoneNumber: String) {
        binding.viewTopBar.btnLeft.setOnClickListener { _ ->
            finish(300) {
                requireActivity().setResult(Activity.RESULT_CANCELED)
            }
        }
        binding.tvDesc.text = getString(
            R.string.tips_send_sms_code,
            phoneNumber.substring(phoneNumber.length - 4, phoneNumber.length)
        )
        binding.viewSmsCode.setOnCodeInputListener { isFull, code ->
            if (!isFull) return@setOnCodeInputListener
            val phoneNumber = arguments?.getString(Constants.KEY_PHONE_NUMBER)
            // 验证码输入完毕，验证证码
            viewModel.loginAndRegisterVerifySmsCode(phoneNumber!!, code)
        }

        // 重新发送 → 重新获取图形验证码
        binding.tvReSend.setOnClickListener {
            val phone = viewModel.getCurrentPhoneNumber() ?: return@setOnClickListener
            viewModel.fetchImageCaptcha(phone)
        }
    }

    @RequiresApi(Build.VERSION_CODES.M)
    private fun addObserver() {
        // 观察图形验证码获取状态
        viewModel.captchaStateMLD.observe(viewLifecycleOwner) { state ->
            when (state?.state) {
                StateResult.STATE_WORKING -> {
                    showLoading()
                }

                StateResult.STATE_STOP -> {
                    dismissLoading()
                    if (state.code == 0 && state.data != null) {
                        // 成功获取，显示或更新图形验证码弹窗
                        showOrUpdateCaptchaDialog(state.data!!)
                    } else {
                        // 获取失败，显示提示
                        val msg = state.message ?: getString(R.string.sms_code_error)
                        showError(msg)
                    }
                }
            }
        }

        // 观察短信验证码发送状态
        viewModel.sendCodeStateMLD.observe(viewLifecycleOwner) { state ->
            when (state?.state) {
                StateResult.STATE_WORKING -> {
                    showLoading()
                }

                StateResult.STATE_STOP -> {
                    dismissLoading()
                    if (state.code == 0) {
                        // 发送成功，关闭图形验证码弹窗
                        dismissCaptchaDialog()
                    } else if (state.code == 100101) {
                        //验证码已发送，请稍后重试
                        val msg = state.message ?: getString(R.string.sms_code_error)
                        showTips(msg)
                    } else if (state.code == 100100) {
                        val msg = state.message ?: getString(R.string.sms_code_error)
                        showError(msg)
                        binding.tvReSend.text = getString(R.string.resend_sms_code)
                        binding.tvReSend.setTextColor(
                            resources.getColor(R.color.blue_3D9AFF, null)
                        )
                        binding.tvReSend.isClickable = true
                    } else {
                        // 发送失败（如验证码错误），提示并重新获取图形验证码
                        val msg = state.message ?: getString(R.string.sms_code_error)
                        showError(msg)
                        val phone = viewModel.getCurrentPhoneNumber()
                        if (phone != null) {
                            viewModel.fetchImageCaptcha(phone)
                        }
                    }
                }
            }
        }

        // 观察倒计时
        viewModel.countdownMLD.observe(viewLifecycleOwner) { seconds ->
            if (seconds == null) return@observe
            if (seconds > 0) {
                binding.tvReSend.text = getString(
                    R.string.countdown_seconds,
                    seconds
                )
                binding.tvReSend.isClickable = false
            } else {
                binding.tvReSend.text = getString(R.string.resend_sms_code)
                binding.tvReSend.isClickable = true
            }
        }

        viewModel.verifyCodeStateMLD.observe(viewLifecycleOwner) { state ->
            when (state?.state) {
                StateResult.STATE_WORKING -> {
                    showLoading()
                }

                StateResult.STATE_STOP -> {
                    dismissLoading()
                    if (state.code == 0) {
                        // 登录注册成功
                        getUserInfo { success, error ->
                            if (success) {
                                // 处理成功
                                if (state.op == OP_VERIFY_CODE_LOGIN) {// 登录
                                    UserConfigKit.getInstance().setIsUserInfoComplete(true)
                                } else if (state.op == OP_VERIFY_CODE_REGISTER) {//注册
                                    UserConfigKit.getInstance().setIsUserInfoComplete(false)
                                }
                                finish(300) {
                                    val intent = Intent()
                                    requireActivity().setResult(Activity.RESULT_OK, intent)
                                }
                            } else {
                                // 处理失败（提示只在这里弹一次；error 为空＝接口返回失败，没有具体报文）
                                showError(error?.message ?: getString(R.string.login_fail))
                            }
                        }

                    } else {
                        //登录注册失败
                        val msg = state.message ?: getString(R.string.sms_code_error)
                        showError(msg)
                        binding.viewSmsCode.clear()
                    }
                }
            }
        }
    }

    /**
     * 显示或更新图形验证码弹窗。
     * 如果弹窗已存在则仅更新图片，否则新建弹窗。
     */
    private fun showOrUpdateCaptchaDialog(captchaInfo: com.jieli.ai.glasses.tool.http.model.ImageVerificationInfo) {
        if (captchaDialog?.isShow == true) {
            // 弹窗已显示，仅更新图片（刷新场景）
            captchaDialog?.updateCaptchaImage(captchaInfo.image)
        } else {
            // 新建弹窗
            captchaDialog = CaptchaDialog.Builder()
                .captchaInfo(captchaInfo)
                .onConfirm { captchaInput ->
                    dismissCaptchaDialog()
                    viewModel.sendSmsCode(captchaInput)
                }
                .onRefresh {
                    val phone = viewModel.getCurrentPhoneNumber()
                    if (phone != null) {
                        viewModel.fetchImageCaptcha(phone)
                    }
                }
                .onCancel {
                    dismissCaptchaDialog()
                }
                .build()
            captchaDialog?.show(childFragmentManager, CaptchaDialog::class.java.simpleName)
        }
    }

    /**
     * 关闭图形验证码弹窗
     */
    private fun dismissCaptchaDialog() {
        captchaDialog?.let {
            if (it.isShow) {
                it.dismiss()
            }
        }
        captchaDialog = null
    }

    override fun onDestroyView() {
        super.onDestroyView()
        dismissCaptchaDialog()
    }

    /**
     * 登录成功后拉一次用户资料，结果交给调用方处理
     *
     * **这里不弹提示**：成功/失败都要由调用方继续编排（成功才有后续跳转），提示也只该弹一次；
     * 之前这里和调用方各弹一次，同一次失败会闪两个 toast。
     */
    private fun getUserInfo(callback: (Boolean, Error?) -> Unit) {
        val isLoginSuccess = HttpManager.getInstance().isLoginSuccess
        if (isLoginSuccess) {
            viewModel.updateUserInfo(object : Callback<Boolean> {
                override fun onResult(result: Boolean) {
                    callback(result, null)
                }

                override fun onError(error: Error) {
                    callback(false, error)
                }
            })
        } else {
            callback(false, null)
        }
    }

}
