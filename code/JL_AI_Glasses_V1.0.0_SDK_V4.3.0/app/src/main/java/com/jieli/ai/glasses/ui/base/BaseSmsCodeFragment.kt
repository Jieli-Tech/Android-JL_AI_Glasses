package com.jieli.ai.glasses.ui.base

import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.annotation.RequiresApi
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.databinding.ViewInputSmsCodeBinding
import com.jieli.ai.glasses.ui.login.LoginViewModel
import com.jieli.ai.glasses.ui.widget.SendCodeViewHolder
import com.jieli.ai.glasses.ui.widget.dialog.CaptchaDialog
import com.jieli.bluetooth.constant.ErrorCode
import java.util.function.Consumer

/**
 *
 * @ClassName:      SmsCodeFragment
 * @Description:     java类作用描述
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/21 16:26
 */
open class BaseSmsCodeFragment : BaseFragment() {
    protected lateinit var viewModel: LoginViewModel

    /** 当前显示的图形验证码弹窗 */
    protected var captchaDialog: CaptchaDialog? = null
    protected lateinit var sendCodeViewHolder: SendCodeViewHolder
    protected var sendCodeCallback: Consumer<OpResult<Int>>? = null

    @RequiresApi(Build.VERSION_CODES.N)
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[LoginViewModel::class]
        addObserver()
    }

    fun initSmsCode(
        binding: ViewInputSmsCodeBinding,
        phoneNumber: String? = null,
        captchaKey: String? = null
    ) {
        sendCodeViewHolder = SendCodeViewHolder(
            requireContext(),
            binding,
            getString(R.string.input_sms_code),
            phoneNumber
        ) { phoneNumber, callback ->
            this.sendCodeCallback = callback
            viewModel.fetchImageCaptcha(phoneNumber)
        }
        viewModel.setCurrentPhoneNumber(phoneNumber)
        viewModel.setCachedCaptchaKey(captchaKey)
    }

    //发送图形验证码
    fun fetchImageCaptcha(phone: String) {
        viewModel.fetchImageCaptcha(phone)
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
                        this.sendCodeCallback?.accept(OpResult(0, ErrorCode.ERR_NONE, ""))
                    } else if (state.code == 100101) {
                        //验证码已发送，请稍后重试
                        val msg = state.message ?: getString(R.string.sms_code_error)
                        showTips(msg)
                    } else if (state.code == 100100) {
                        //已到上限
                        val msg = state.message ?: getString(R.string.sms_code_error)
                        showError(msg)
                        this.sendCodeCallback?.accept(OpResult(0, ErrorCode.ERR_UNKNOWN, ""))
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

    override fun onResume() {
        super.onResume()
        // App 退到后台期间进程可能被冻结导致倒计时不推进，回到前台时按当前时间校正一次
        // （sendCodeViewHolder 由子类懒调用 initSmsCode 创建，可能尚未初始化）
        if (::sendCodeViewHolder.isInitialized) {
            sendCodeViewHolder.refreshCountdown()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        dismissCaptchaDialog()
    }
}