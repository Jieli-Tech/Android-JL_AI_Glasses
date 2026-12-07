package com.jieli.ai.glasses.ui.login

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.Spannable
import android.text.SpannableString
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Config
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.databinding.FragmentLoginBinding
import com.jieli.ai.glasses.tool.http.HttpManager
import com.jieli.ai.glasses.tool.http.UserConfigKit
import com.jieli.ai.glasses.tool.http.interfaces.Callback
import com.jieli.ai.glasses.tool.http.model.Error
import com.jieli.ai.glasses.ui.MainActivity
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.base.WebFragment
import com.jieli.ai.glasses.ui.login.LoginViewModel.Companion.OP_VERIFY_CODE_LOGIN
import com.jieli.ai.glasses.ui.login.LoginViewModel.Companion.OP_VERIFY_CODE_REGISTER
import com.jieli.ai.glasses.ui.login.code.SmsCodeFragment
import com.jieli.ai.glasses.ui.login.profile.CompleteProfileFragment
import com.jieli.ai.glasses.ui.login.reset.ResetPasswordFragment
import com.jieli.ai.glasses.ui.widget.InputPwdViewHolder
import com.jieli.ai.glasses.ui.widget.dialog.CaptchaDialog
import com.jieli.ai.glasses.util.PhoneNumberUtil
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.show


/**
 * LoginFragment
 * @author zqjasonZhong
 * @since 2026/5/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 登录界面
 */
@Suppress("DEPRECATED_IDENTITY_EQUALS")
class LoginFragment : BaseFragment() {

    companion object {

        enum class LoginWay {
            /**
             * 短信验证码登录方式
             */
            SMS_CODE,

            /**
             * 密码登录方式
             */
            PASSWORD
        }

        fun newInstance() = LoginFragment()

        /**
         * 「密码超出长度上限」提示的最小间隔
         */
        private const val OVER_LENGTH_TIP_INTERVAL_MS = 1500L
    }

    private lateinit var binding: FragmentLoginBinding

    private lateinit var viewModel: LoginViewModel

    private lateinit var inputPwdViewHolder: InputPwdViewHolder

    /** 当前显示的图形验证码弹窗 */
    private var captchaDialog: CaptchaDialog? = null
    private var loginWay = LoginWay.SMS_CODE
    private var isAgreeProtocol = false

    /** 上次提示「密码超出长度上限」的时间，用于节流 */
    private var lastOverLengthTipTime = 0L

    private val smsCodeLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == Activity.RESULT_OK) {
                val isLoginSuccess = HttpManager.getInstance().isLoginSuccess
                if (isLoginSuccess) {
                    showSuccess(getString(R.string.login_success))
                    if (UserConfigKit.isInitialized() && UserConfigKit.getInstance()
                            .isUserInfoComplete()
                    ) {
                        // 老用户，资料完整，直接进入主页
                        finish(200) {
                            startActivity(Intent(requireContext(), MainActivity::class.java))
                        }
                    } else {
                        // 新注册用户，跳转到完善资料页面
                        finish(200) {
                            CommonActivity.startActivity(
                                requireContext(),
                                CompleteProfileFragment::class.java.canonicalName
                            )
                        }
                    }

                }
            }
        }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentLoginBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[LoginViewModel::class]
        initUI()
        addObserver()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun initUI() {
        binding.viewInputPassword.root.setBackgroundResource(R.drawable.bg_c10_gray_shape)
        inputPwdViewHolder = InputPwdViewHolder(
            binding.viewInputPassword,
            getString(R.string.hint_input_password)
        ) { _, _ ->
            checkLoginButtonUI()
        }
        // 密码超出长度上限时提示用户（布局的 maxLength 会静默截断，无任何反馈）
        inputPwdViewHolder.setOnOverLengthListener {
            showOverLengthTip()
        }

        binding.etInputPhoneNumber.addTextChangedListener {
            checkLoginButtonUI()
        }
        binding.btnAgreeProtocol.setOnClickListener {
            isAgreeProtocol = !isAgreeProtocol
            updateAgreeProtocolUI(isAgreeProtocol)
            checkLoginButtonUI()
        }
        binding.btnLogin.setOnClickListener {
            if (!binding.btnLogin.isEnabled) return@setOnClickListener
            // 未勾选协议时按钮仍可点击，此处拦截并引导用户勾选
            if (!isAgreeProtocol) {
                showTips(getString(R.string.tips_agree_protocol_first))
                return@setOnClickListener
            }
            val phoneNumber = binding.etInputPhoneNumber.text.toString().trim()
            when (loginWay) {
                LoginWay.SMS_CODE -> {
                    viewModel.setCurrentPhoneNumber(phoneNumber)
                    viewModel.fetchImageCaptcha(phoneNumber)
                }

                LoginWay.PASSWORD -> {
                    val password = inputPwdViewHolder.getPassword()
                    if (password.isEmpty()) {
                        return@setOnClickListener
                    }
                    viewModel.loginByPhoneAndPassword(phoneNumber, password)
                }
            }
        }


        binding.btnLoginByPwd.setOnClickListener {
            loginWay = LoginWay.PASSWORD
            updateLoginWayUI(loginWay)
        }
        binding.btnLoginByCode.setOnClickListener {
            loginWay = LoginWay.SMS_CODE
            updateLoginWayUI(loginWay)
        }
        binding.btnForgetPwd.setOnClickListener {
            val phoneNumber = binding.etInputPhoneNumber.text.toString().trim()
            goToRestPasswordFragment(phoneNumber)
        }

        initAgreeProtocolUI()

        updateLoginWayUI(loginWay)
        updateAgreeProtocolUI(isAgreeProtocol)
    }

    private fun addObserver() {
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

        viewModel.passwordLoginStateMLD.observe(viewLifecycleOwner) { state ->
            when (state?.state) {
                StateResult.STATE_WORKING -> {
                    showLoading()
                }

                StateResult.STATE_STOP -> {
                    dismissLoading()
                    if (state.code == 0 && state.data != null) {
                        getUserInfo()
                    } else {
                        showError(state.message ?: getString(R.string.login_fail))
                    }
                }
            }
        }
    }


    private fun getUserInfo() {
        val isLoginSuccess = HttpManager.getInstance().isLoginSuccess
        if (isLoginSuccess) {
            viewModel.updateUserInfo(object : Callback<Boolean> {
                override fun onResult(result: Boolean) {
                    showSuccess(getString(R.string.login_success))
                    if (UserConfigKit.isInitialized() && UserConfigKit.getInstance()
                            .isUserInfoComplete()
                    ) {
                        // 老用户，资料完整，直接进入主页
                        finish(200) {
                            startActivity(Intent(requireContext(), MainActivity::class.java))
                        }
                    } else {
                        // 新注册用户，跳转到完善资料页面
                        finish(200) {
                            CommonActivity.startActivity(
                                requireContext(),
                                CompleteProfileFragment::class.java.canonicalName
                            )
                        }
                    }
                }

                override fun onError(error: Error) {
                    showError(getString(R.string.login_fail))
                }
            })
        }
    }

    private fun initAgreeProtocolUI() {
        var text = getString(R.string.tips_agree_protocols)
        val userService = getString(R.string.user_service_agreement)
        val privacy = getString(R.string.privacy_policy)
        val startPos1 = text.indexOf("####")
        if (startPos1 == -1) return
        text = text.replace("####", userService)
        val endPos1 = startPos1 + userService.length
        val startPos2 = text.indexOf("****")
        if (startPos2 == -1) return
        text = text.replace("****", privacy)
        val endPos2 = startPos2 + privacy.length
        val span = SpannableString(text)
        span.setSpan(object : ClickableSpan() {
            override fun onClick(widget: View) {
                goToUserServiceFragment()
            }
        }, startPos1, endPos1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        span.setSpan(
            ForegroundColorSpan(ContextCompat.getColor(requireContext(), R.color.blue_3D9AFF)),
            startPos1, endPos1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )

        span.setSpan(object : ClickableSpan() {
            override fun onClick(widget: View) {
                goToPrivacyFragment()
            }

        }, startPos2, endPos2, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        span.setSpan(
            ForegroundColorSpan(ContextCompat.getColor(requireContext(), R.color.blue_3D9AFF)),
            startPos2, endPos2, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )

        binding.tvAgreeProtocol.text = span
        binding.tvAgreeProtocol.movementMethod = LinkMovementMethod.getInstance()
        binding.tvAgreeProtocol.isLongClickable = false
    }

    private fun updateAgreeProtocolUI(isAgree: Boolean) {
        binding.btnAgreeProtocol.setImageResource(if (isAgree) R.drawable.ic_choose_sel else R.drawable.ic_choose_nor)
    }

    private fun updateLoginWayUI(way: LoginWay) {
        when (way) {
            LoginWay.SMS_CODE -> {
                binding.viewInputPassword.root.gone()
                binding.btnLoginByCode.gone()
                binding.btnForgetPwd.gone()
                binding.tvTips.show()
                binding.btnLoginByPwd.show()
                binding.tvTips.show()
                binding.btnLogin.text = getString(R.string.get_sms_code)
            }

            LoginWay.PASSWORD -> {
                binding.btnLoginByPwd.gone()
                binding.tvTips.gone()
                binding.viewInputPassword.root.show()
                binding.btnLoginByCode.show()
                binding.btnForgetPwd.show()
                binding.tvTips.gone()
                binding.btnLogin.text = getString(R.string.login)
                inputPwdViewHolder.showPassword(false)
            }
        }
        checkLoginButtonUI()
    }

    /**
     * 密码超出长度上限的提示（带节流）。
     *
     * 按住按键连续输入时过滤器会被高频回调，不做节流会刷屏。
     */
    private fun showOverLengthTip() {
        val now = System.currentTimeMillis()
        if (now - lastOverLengthTipTime < OVER_LENGTH_TIP_INTERVAL_MS) return
        lastOverLengthTipTime = now
        showTips(
            getString(
                R.string.tips_password_max_length,
                InputPwdViewHolder.MAX_PASSWORD_LENGTH
            )
        )
    }

    private fun checkLoginMsg(): Int {
        val phoneNumber = binding.etInputPhoneNumber.text.toString().trim()
        when (loginWay) {
            LoginWay.SMS_CODE -> {
                if (!PhoneNumberUtil.isValid(phoneNumber)) {
                    return 1
                }
            }

            LoginWay.PASSWORD -> {
                if (!Config.REUSE_SMS_CODE) {
                    if (!PhoneNumberUtil.isValid(phoneNumber)) {
                        return 1
                    }
                    if (!inputPwdViewHolder.isValidPassword()) {
                        return 2
                    }
                } else {
                    if (!PhoneNumberUtil.isValid(phoneNumber)) {
                        return 1
                    }
                }
            }

            else -> return 4
        }
        if (!isAgreeProtocol) {
            return 3
        }
        return 0
    }

    private fun checkLoginButtonUI() {
        val phoneNumber = binding.etInputPhoneNumber.text.toString().trim()
        // 表单是否填写完整：只校验手机号与密码，不含协议勾选。
        // 协议勾选不参与可用性判断，否则 isEnabled=false 会让点击事件无法派发，
        // 用户点按钮时得不到任何反馈；改为点击后拦截提示（见 btnLogin 的点击处理）。
        val isFormValid = when (loginWay) {
            LoginWay.SMS_CODE -> {
                PhoneNumberUtil.isValid(phoneNumber)
            }

            LoginWay.PASSWORD -> {
                if (!Config.REUSE_SMS_CODE) {
                    PhoneNumberUtil.isValid(phoneNumber) && inputPwdViewHolder.isValidPassword()
                } else {
                    PhoneNumberUtil.isValid(phoneNumber)
                }
            }
        }
        binding.btnLogin.isEnabled = isFormValid
        // 外观仍与「可提交」保持一致：未勾选协议时保持置灰
        binding.btnLogin.alpha = if (isFormValid && isAgreeProtocol) 1f else 0.5f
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
                    // 跳转验证码输入页面
                    goToSmsCodeFragment(
                        viewModel.getCurrentPhoneNumber() ?: "",
                        captchaInfo.key,
                        captchaInput,
                        false
                    )
                }
                .onRefresh {
                    val phone = viewModel.getCurrentPhoneNumber()
                    if (phone != null) {
                        viewModel.fetchImageCaptcha(phone)
                    }
                }
                .onCancel {
                    dismissCaptchaDialog()
                    if (Config.REUSE_SMS_CODE) {//测试功能-复用验证码
                        goToSmsCodeFragment(
                            viewModel.getCurrentPhoneNumber() ?: "",
                            captchaInfo.key,
                            "TEST12",
                            true
                        )
                    }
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

    private fun goToUserServiceFragment() {
        WebFragment.start(
            requireContext(), getString(R.string.user_service_agreement),
            getString(R.string.user_agreement_url)
        )
    }

    private fun goToPrivacyFragment() {
        WebFragment.start(
            requireContext(), getString(R.string.privacy_policy),
            getString(R.string.app_privacy_policy_url)
        )
    }

    private fun goToRestPasswordFragment(phoneNumber: String) {
        CommonActivity.startActivity(
            requireContext(), ResetPasswordFragment::class.java.canonicalName,
            bundleOf(Constants.KEY_PHONE_NUMBER to phoneNumber)
        )
    }

    private fun goToSmsCodeFragment(
        phoneNumber: String,
        captchaKey: String,
        captchaValue: String,
        reuse: Boolean
    ) {
        CommonActivity.startActivity(
            requireContext(), SmsCodeFragment::class.java.canonicalName,
            bundleOf(
                Constants.KEY_PHONE_NUMBER to phoneNumber,
                Constants.KEY_CAPTCHA_KEY to captchaKey,
                Constants.KEY_CAPTCHA_VALUE to captchaValue,
                Constants.KEY_REUSE to reuse
            ), smsCodeLauncher
        )
    }

}