package com.jieli.ai.glasses.ui.login.reset

import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.RequiresApi
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.GlassesApplication.Companion.application
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.databinding.FragmentResetPasswordBinding
import com.jieli.ai.glasses.tool.http.interfaces.Callback
import com.jieli.ai.glasses.tool.http.model.Error
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.login.LoginViewModel
import com.jieli.ai.glasses.ui.widget.InputPwdViewHolder
import com.jieli.ai.glasses.ui.widget.SendCodeViewHolder
import com.jieli.ai.glasses.ui.widget.dialog.CaptchaDialog
import com.jieli.ai.glasses.util.PhoneNumberUtil
import com.jieli.bluetooth.constant.ErrorCode
import java.util.function.Consumer

/**
 * ResetPasswordFragment
 * @author zqjasonZhong
 * @since 2026/6/1
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 重置密码界面
 */
class ResetPasswordFragment : BaseFragment() {
    companion object {
        //是否需要退出登录
        const val KEY_NEED_LOGOUT = "key_need_logout"
    }

    private lateinit var binding: FragmentResetPasswordBinding
    private lateinit var viewModel: LoginViewModel

    private lateinit var sendCodeViewHolder: SendCodeViewHolder
    private lateinit var inputNewPwdHolder: InputPwdViewHolder
    private lateinit var inputNewPwdAgainHolder: InputPwdViewHolder
    private var needLogout: Boolean = false

    /** 当前显示的图形验证码弹窗 */
    private var captchaDialog: CaptchaDialog? = null

    private var sendCodeCallback: Consumer<OpResult<Int>>? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentResetPasswordBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    @RequiresApi(Build.VERSION_CODES.N)
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[LoginViewModel::class]
        initUI()
        addObserver()
    }

    override fun onResume() {
        super.onResume()
        // App 退到后台期间进程可能被冻结导致倒计时不推进，回到前台时按当前时间校正一次
        if (::sendCodeViewHolder.isInitialized) {
            sendCodeViewHolder.refreshCountdown()
        }
    }

    @RequiresApi(Build.VERSION_CODES.N)
    private fun initUI() {
        val phoneNumber = arguments?.getString(Constants.KEY_PHONE_NUMBER) ?: ""
        needLogout = arguments?.getBoolean(KEY_NEED_LOGOUT) ?: false

        sendCodeViewHolder = SendCodeViewHolder(
            requireContext(),
            binding.viewInputSmsCode,
            getString(R.string.input_sms_code),
            phoneNumber
        ) { phoneNumber, callback ->
            //FIXME: 测试用
            this.sendCodeCallback = callback
            viewModel.fetchImageCaptcha(phoneNumber)
        }

        inputNewPwdHolder = InputPwdViewHolder(
            binding.viewInputNewPwd,
            getString(R.string.hint_input_pwd_pwd)
        ) { _, _ ->
            checkInputValid()
        }
        inputNewPwdAgainHolder = InputPwdViewHolder(
            binding.viewInputNewPwdAgain,
            getString(R.string.hint_input_pwd_again)
        ) { _, _ ->
            checkInputValid()
        }

        binding.viewTopBar.tvTitle.text = getString(R.string.reset_password)
        binding.viewTopBar.btnLeft.setOnClickListener { _ ->
            finish()
        }

        binding.etPhoneNumber.addTextChangedListener { editable ->
            val phoneNumber = editable?.toString()?.trim() ?: ""
            sendCodeViewHolder.phoneNumber = phoneNumber
        }
        binding.btnReset.setOnClickListener { _ ->
            tryToResetPassword()
        }

        binding.viewInputSmsCode.etInputCode.addTextChangedListener {
            checkInputValid()
        }

        viewModel.setCurrentPhoneNumber(phoneNumber)
        binding.etPhoneNumber.setText(phoneNumber)
        checkInputValid()
    }

    @RequiresApi(Build.VERSION_CODES.N)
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
                        showTips(msg)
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
                        this.sendCodeCallback?.accept(OpResult(0, ErrorCode.ERR_NONE, ""))
                    } else if (state.code == 100101) {
                        //验证码已发送，请稍后重试
                        val msg = state.message ?: getString(R.string.sms_code_error)
                        showTips(msg)
                    } else if (state.code == 100100) {
                        //已到上限
                        val msg = state.message ?: getString(R.string.sms_code_error)
                        showTips(msg)
                        this.sendCodeCallback?.accept(OpResult(0, ErrorCode.ERR_UNKNOWN, ""))
                    } else {
                        // 发送失败（如验证码错误），提示并重新获取图形验证码
                        val msg = state.message ?: getString(R.string.sms_code_error)
                        showTips(msg)
                        val phone = viewModel.getCurrentPhoneNumber()
                        if (phone != null) {
                            viewModel.fetchImageCaptcha(phone)
                        }
                    }
                }
            }
        }

        viewModel.resetPasswordStateMLD.observe(viewLifecycleOwner) { state ->
            when (state?.state) {
                StateResult.STATE_WORKING -> {
                    showLoading()
                }

                StateResult.STATE_STOP -> {
                    dismissLoading()
                    if (state.code == 0) {
                        showTips(getString(R.string.reset_password_success))
                        if (needLogout) {
                            viewModel.logout(object : Callback<Boolean> {
                                override fun onResult(result: Boolean) {
                                    // 清空当前全部的activity栈
                                    val application = application
                                    if (application != null) {
                                        application.exitLogin()
                                    }
                                }

                                override fun onError(error: Error?) {
                                    //退出登录失败
                                    showTips(error?.message ?: getString(R.string.op_failed))
                                }
                            })
                        } else {
                            finish(300)
                        }
                    } else {
                        val msg = state.message ?: getString(R.string.reset_password_error)
                        showTips(msg)
                    }
                }
            }
        }
    }

    private fun checkInputValid() {
        val phoneNumber = binding.etPhoneNumber.text.toString().trim()
        val smsCode = binding.viewInputSmsCode.etInputCode.text.toString().trim()
        val isValid =
            PhoneNumberUtil.isValid(phoneNumber)
                    && PhoneNumberUtil.isValidSmsCode(smsCode)
                    && inputNewPwdHolder.isValidPassword()
                    && inputNewPwdAgainHolder.isValidPassword()
        binding.btnReset.isEnabled = isValid
        binding.btnReset.alpha = if (isValid) 1f else 0.5f
        binding.btnReset.isClickable = isValid
    }

    private fun tryToResetPassword() {
        val phoneNumber = binding.etPhoneNumber.text.toString().trim()
        val smsCode = binding.viewInputSmsCode.etInputCode.text.toString().trim()
        val newPwd = inputNewPwdHolder.getPassword()
        val newPwdAgain = inputNewPwdAgainHolder.getPassword()

        if (newPwd != newPwdAgain) {
            showTips(getString(R.string.password_not_match))
            return
        }

        viewModel.resetPassword(phoneNumber, smsCode, newPwd)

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
}