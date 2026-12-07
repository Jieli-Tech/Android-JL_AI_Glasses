package com.jieli.ai.glasses.ui.login

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.os.SystemClock
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.data.model.user.UserInfo
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.tool.http.HttpManager
import com.jieli.ai.glasses.tool.http.UserConfigKit
import com.jieli.ai.glasses.tool.http.interfaces.Callback
import com.jieli.ai.glasses.tool.http.model.AuthMobileParam
import com.jieli.ai.glasses.tool.http.model.BooleanResponse
import com.jieli.ai.glasses.tool.http.model.ChangeMobileParam
import com.jieli.ai.glasses.tool.http.model.CheckMobileRegisteredParam
import com.jieli.ai.glasses.tool.http.model.CheckMobileRegisteredResponse
import com.jieli.ai.glasses.tool.http.model.DestroyAccountParam
import com.jieli.ai.glasses.tool.http.model.Error
import com.jieli.ai.glasses.tool.http.model.ForgetPasswordParam
import com.jieli.ai.glasses.tool.http.model.ImageVerificationCodeResponse
import com.jieli.ai.glasses.tool.http.model.ImageVerificationInfo
import com.jieli.ai.glasses.tool.http.model.ImageVerificationInfoParam
import com.jieli.ai.glasses.tool.http.model.KeyResponse
import com.jieli.ai.glasses.tool.http.model.LoginByPhoneAndPasswordParam
import com.jieli.ai.glasses.tool.http.model.LoginByPhoneAndSMSParam
import com.jieli.ai.glasses.tool.http.model.LoginResponse
import com.jieli.ai.glasses.tool.http.model.RegisterPhoneParam
import com.jieli.ai.glasses.tool.http.model.SendSMSVerificationCodeParam
import com.jieli.ai.glasses.tool.http.model.UserInfoResponse
import com.jieli.ai.glasses.util.NetworkUtil
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch


/**
 * LoginViewModel
 * @author zqjasonZhong
 * @since 2026/6/1
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 登录相关业务逻辑
 */
class LoginViewModel : ViewModel() {

    companion object {
        /** 倒计时总秒数 */
        const val COUNTDOWN_SECONDS = 60

        /** 获取图形验证码 */
        const val OP_GET_CAPTCHA = 1

        /** 发送短信验证码 */
        const val OP_SEND_CODE = 2

        /** 验证短信验证码（登录） */
        const val OP_VERIFY_CODE_LOGIN = 3

        /** 验证短信验证码（注册） */

        const val OP_VERIFY_CODE_REGISTER = 4


        /** 重置密码 */
        const val OP_RESET_PASSWORD = 5

        /**
         * HTTP 层请求根本没走通时的错误码（DNS 解析失败、连接超时、断网等）
         *
         * 见 NetworkEBikeHttpManager 的 `onFailure`，那里统一 `new Error(-1, ...)`。
         */
        const val HTTP_ERROR_NO_NETWORK = -1
    }

    /**
     * 图形验证码状态
     */
    private val _captchaStateMLD = MutableLiveData<StateResult<ImageVerificationInfo>>()
    val captchaStateMLD: LiveData<StateResult<ImageVerificationInfo>> = _captchaStateMLD

    /**
     * 发送短信验证码状态
     */
    private val _sendCodeStateMLD = MutableLiveData<StateResult<Boolean>>()
    val sendCodeStateMLD: LiveData<StateResult<Boolean>> = _sendCodeStateMLD

    /**
     * 验证短信验证码/登录状态
     */
    private val _verifyCodeStateMLD = MutableLiveData<StateResult<LoginResponse>>()
    val verifyCodeStateMLD: LiveData<StateResult<LoginResponse>> = _verifyCodeStateMLD


    /**
     * 验证短信验证码/登录状态
     */
    private val _passwordLoginStateMLD = MutableLiveData<StateResult<LoginResponse>>()
    val passwordLoginStateMLD: LiveData<StateResult<LoginResponse>> = _passwordLoginStateMLD

    /**
     * 倒计时（秒）
     */
    private val _countdownMLD = MutableLiveData<Int>()
    val countdownMLD: LiveData<Int> = _countdownMLD

    /**
     * 重置密码状态
     */
    private val _resetPasswordStateMLD = MutableLiveData<StateResult<Boolean>>()
    val resetPasswordStateMLD: LiveData<StateResult<Boolean>> = _resetPasswordStateMLD

    /**
     * 缓存的图形验证码 key
     */
    private var cachedCaptchaKey: String? = null

    /**
     * 当前操作的手机号
     */
    private var currentPhoneNumber: String? = null

    /**
     * 倒计时协程 Job
     */
    private var countdownJob: Job? = null

    fun checkLoginState(): Boolean {
        return HttpManager.getInstance().isLoginSuccess
    }

    /**
     * 获取图形验证码
     * 发送短信验证码前，需要先获取图形验证码
     */
    fun fetchImageCaptcha(phoneNumber: String) {
        if (_captchaStateMLD.value?.state == StateResult.STATE_WORKING) {
            return
        }
        currentPhoneNumber = phoneNumber
        _captchaStateMLD.value = StateResult(OP_GET_CAPTCHA, StateResult.STATE_WORKING)

        val param = ImageVerificationInfoParam(phoneNumber)
        HttpManager.getInstance()
            .getImageVerificationCode(param, object : Callback<ImageVerificationCodeResponse> {
                override fun onResult(result: ImageVerificationCodeResponse) {
                    val captchaInfo = result.t
                    cachedCaptchaKey = captchaInfo?.key
                    _captchaStateMLD.postValue(
                        StateResult(OP_GET_CAPTCHA, StateResult.STATE_STOP, 0, data = captchaInfo)
                    )
                }

                override fun onError(error: Error) {
                    _captchaStateMLD.postValue(
                        StateResult(
                            OP_GET_CAPTCHA,
                            StateResult.STATE_STOP,
                            error.code,
                            error.message
                        )
                    )
                }
            })
    }

    /**
     * 用户输入图形验证码后，发送短信验证码
     */
    fun sendSmsCode(captchaInput: String) {
        val phoneNumber = currentPhoneNumber ?: run {
            _sendCodeStateMLD.value =
                StateResult(
                    OP_SEND_CODE,
                    StateResult.STATE_STOP,
                    -1,
                    GlassesApplication.application.getString(R.string.phone_number_empty)
                )
            return
        }
        val key = cachedCaptchaKey ?: run {
            _sendCodeStateMLD.value =
                StateResult(
                    OP_SEND_CODE,
                    StateResult.STATE_STOP,
                    -1,
                    GlassesApplication.application.getString(R.string.captcha_key_empty)
                )
            return
        }
        if (captchaInput.isEmpty()) {
            _sendCodeStateMLD.value =
                StateResult(
                    OP_SEND_CODE,
                    StateResult.STATE_STOP,
                    -1,
                    GlassesApplication.application.getString(R.string.input_image_captcha)
                )
            return
        }

        _sendCodeStateMLD.value = StateResult(OP_SEND_CODE, StateResult.STATE_WORKING)

        val param = SendSMSVerificationCodeParam(phoneNumber, key, captchaInput)
        HttpManager.getInstance()
            .sendSMSVerificationCode(param, object : Callback<BooleanResponse> {
                override fun onResult(result: BooleanResponse) {
                    _sendCodeStateMLD.postValue(
                        StateResult(OP_SEND_CODE, StateResult.STATE_STOP, 0, data = true)
                    )
                    startCountdown()
                }

                override fun onError(error: Error) {
                    if (error.code == 100101) {
                        startCountdown()
                    }
                    _sendCodeStateMLD.postValue(
                        StateResult(
                            OP_SEND_CODE,
                            StateResult.STATE_STOP,
                            error.code,
                            error.message
                        )
                    )
                }
            })
    }

    /**
     * 登录加注册，验证短信验证码
     */
    fun loginAndRegisterVerifySmsCode(phoneNumber: String, smsCode: String) {
        if (smsCode.length < 6) return
        if (_verifyCodeStateMLD.value?.state == StateResult.STATE_WORKING) return
        _verifyCodeStateMLD.value = StateResult(OP_VERIFY_CODE_LOGIN, StateResult.STATE_WORKING)

        val appUuid = ConfigKit.getInstance().getAppUuid()
        val checkMobileRegisteredParam = CheckMobileRegisteredParam(phoneNumber, appUuid)
        HttpManager.getInstance().checkMobileRegistered(
            checkMobileRegisteredParam,
            object : Callback<CheckMobileRegisteredResponse> {
                override fun onResult(result: CheckMobileRegisteredResponse) {
                    val isRegistered = result.getT().isRegistered()
                    val isBindAny = result.getT().isBindAny()
                    if (isRegistered) {//已注册
                        val param = LoginByPhoneAndSMSParam(smsCode, phoneNumber, appUuid)
                        HttpManager.getInstance()
                            .loginByPhoneAndSMS(param, object : Callback<LoginResponse> {
                                override fun onResult(result: LoginResponse) {
                                    result.t.accessToken
                                    _verifyCodeStateMLD.postValue(
                                        StateResult(
                                            OP_VERIFY_CODE_LOGIN,
                                            StateResult.STATE_STOP,
                                            0,
                                            data = result
                                        )
                                    )
                                }

                                override fun onError(error: Error) {
                                    //未注册-顺便帮用户注册
                                    _verifyCodeStateMLD.postValue(
                                        StateResult(
                                            OP_VERIFY_CODE_LOGIN,
                                            StateResult.STATE_STOP,
                                            error.code,
                                            buildLoginErrorMsg(error)
                                        )
                                    )
                                }
                            })
                    } else {//未注册
                        val param = RegisterPhoneParam(smsCode, phoneNumber, generateRegisterPassword(), appUuid)
                        HttpManager.getInstance()
                            .registerPhone(param, object : Callback<LoginResponse> {
                                override fun onResult(result: LoginResponse) {
                                    result.t.accessToken
                                    _verifyCodeStateMLD.postValue(
                                        StateResult(
                                            OP_VERIFY_CODE_REGISTER,
                                            StateResult.STATE_STOP,
                                            0,
                                            data = result
                                        )
                                    )
                                }

                                override fun onError(error: Error) {
                                    _verifyCodeStateMLD.postValue(
                                        StateResult(
                                            OP_VERIFY_CODE_REGISTER,
                                            StateResult.STATE_STOP,
                                            error.code,
                                            buildLoginErrorMsg(error)
                                        )
                                    )
                                }
                            })
                    }
                }

                override fun onError(error: Error) {
                    _verifyCodeStateMLD.postValue(
                        StateResult(
                            OP_VERIFY_CODE_LOGIN,
                            StateResult.STATE_STOP,
                            error.code,
                            buildLoginErrorMsg(error)
                        )
                    )
                }
            })
    }

    /**
     * 重新发送验证码（重新走图形验证码流程）
     */
    fun resendCode() {
        val phoneNumber = currentPhoneNumber ?: return
        fetchImageCaptcha(phoneNumber)
    }

    /**
     * 保存当前手机号（用于 SmsCodeFragment 传递）
     */
    fun getCurrentPhoneNumber(): String? = currentPhoneNumber

    /**
     * 设置当前手机号（用于 SmsCodeFragment 初始化时设置）
     */
    fun setCurrentPhoneNumber(phoneNumber: String? = null) {
        currentPhoneNumber = phoneNumber
    }

    /**
     * 设置captchaKey（用于 SmsCodeFragment 初始化时设置）
     */
    fun setCachedCaptchaKey(captchaKey: String? = null) {
        cachedCaptchaKey = captchaKey
    }

    /**
     * 忘记密码 - 重置密码
     */
    fun resetPassword(phoneNumber: String, smsCode: String, newPassword: String) {
        if (phoneNumber.isEmpty() || smsCode.isEmpty() || newPassword.isEmpty()) {
            _resetPasswordStateMLD.value =
                StateResult(
                    OP_RESET_PASSWORD,
                    StateResult.STATE_STOP,
                    -1,
                    GlassesApplication.application.getString(R.string.fill_complete_info)
                )
            return
        }
        if (_resetPasswordStateMLD.value?.state == StateResult.STATE_WORKING) return

        _resetPasswordStateMLD.value = StateResult(OP_RESET_PASSWORD, StateResult.STATE_WORKING)

        val appUuid = ConfigKit.getInstance().getAppUuid()
        val param = ForgetPasswordParam(phoneNumber, newPassword, smsCode, appUuid)
        HttpManager.getInstance().forgetPassword(param, object : Callback<BooleanResponse> {
            override fun onResult(result: BooleanResponse) {
                _resetPasswordStateMLD.postValue(
                    StateResult(OP_RESET_PASSWORD, StateResult.STATE_STOP, 0, data = true)
                )
            }

            override fun onError(error: Error) {
                _resetPasswordStateMLD.postValue(
                    StateResult(
                        OP_RESET_PASSWORD,
                        StateResult.STATE_STOP,
                        error.code,
                        error.message
                    )
                )
            }
        })
    }

    /**
     * 登录手机号密码
     */
    fun loginByPhoneAndPassword(phoneNumber: String, password: String) {
        if (phoneNumber.isEmpty() || password.isEmpty()) {
            _passwordLoginStateMLD.value =
                StateResult(
                    OP_VERIFY_CODE_LOGIN,
                    StateResult.STATE_STOP,
                    -1,
                    GlassesApplication.application.getString(R.string.fill_complete_info)
                )
            return
        }
        if (_passwordLoginStateMLD.value?.state == StateResult.STATE_WORKING) return

        _passwordLoginStateMLD.value = StateResult(OP_VERIFY_CODE_LOGIN, StateResult.STATE_WORKING)

        val appUuid = ConfigKit.getInstance().getAppUuid()
        val param = LoginByPhoneAndPasswordParam(phoneNumber, password, appUuid)
        HttpManager.getInstance().loginByPhoneAndPassword(param, object : Callback<LoginResponse> {
            override fun onResult(result: LoginResponse) {
                _passwordLoginStateMLD.postValue(
                    StateResult(OP_VERIFY_CODE_LOGIN, StateResult.STATE_STOP, 0, data = result)
                )
            }

            override fun onError(error: Error) {
                _passwordLoginStateMLD.postValue(
                    StateResult(
                        OP_VERIFY_CODE_LOGIN,
                        StateResult.STATE_STOP,
                        error.code,
                        buildLoginErrorMsg(error)
                    )
                )
            }
        })
    }


    /**
     * 认证手机号
     */
    fun authMobile(
        smsCode: String?,
        callback: Callback<String?>?
    ) {
        HttpManager.getInstance()
            .authMobile(AuthMobileParam(smsCode), object : Callback<KeyResponse> {
                override fun onResult(result: KeyResponse) {

                    if (callback != null) {
                        val key: String? = result.getT().getKey()
                        callback.onResult(key)
                    }
                }

                override fun onError(error: Error?) {
                    if (callback != null) {
                        callback.onError(error)
                    }
                }
            })
    }

    fun bindNewPhone(key: String, phone: String, smsCode: String, callback: Callback<Boolean>) {
        HttpManager.getInstance().changeMobile(
            ChangeMobileParam(key, phone, smsCode),
            object : Callback<BooleanResponse> {
                override fun onResult(result: BooleanResponse) {
                    if (callback != null) {
                        callback.onResult(result.getT())
                    }
                }

                override fun onError(error: Error?) {
                    if (callback != null) {
                        callback.onError(error)
                    }
                }
            })
    }

    fun deleteAccount(smsCode: String, callback: Callback<Boolean>) {
        HttpManager.getInstance()
            .destroyAccount(DestroyAccountParam(smsCode), object : Callback<BooleanResponse> {
                override fun onResult(result: BooleanResponse) {
                    logout(object : Callback<Boolean> {
                        override fun onResult(result: Boolean?) {
                            callback.onResult(result)
                        }

                        override fun onError(error: Error?) {
                            callback.onError(error)
                        }
                    })
                }

                override fun onError(error: Error?) {
                    if (callback != null) {
                        callback.onError(error)
                    }
                }
            })
    }


    fun logout(callback: Callback<Boolean>) {
        HttpManager.getInstance().exitLogin(
            object : Callback<Boolean?> {
                override fun onResult(result: Boolean?) {
                    callback.onResult(result)
                }

                override fun onError(error: Error?) {
                    callback.onError(error)
                }
            })
    }

    fun updateUserInfo(callback: Callback<Boolean>) {
        HttpManager.getInstance().getUserInfo(object : Callback<UserInfoResponse> {
            override fun onResult(result: UserInfoResponse) {
                UserConfigKit.getInstance().saveUserInfo(
                    UserInfo(
                        uid = result.t.id.toString(),
                        userName = result.t.username.orEmpty(),
                        avatar = result.t.avatar ?: "",
                        mobile = result.t.mobile.orEmpty(),
                        gender = result.t.gender.toString(),
                        birthday = "1970-01-01",
                    )
                )
                callback.onResult(true)
            }

            override fun onError(error: Error) {
                callback.onError(error)
            }
        })
    }
    // ==================== 倒计时 ====================

    /**
     * 倒计时结束时刻（{@link SystemClock#elapsedRealtime()}，单位毫秒）
     *
     * 以「结束时刻」而不是「剩余秒数计数器」来驱动倒计时：
     * App 退到后台时进程可能被系统冻结，[delay] 不会按时触发，
     * 计数器式倒计时会停在原地；基于结束时刻则能在回到前台后自动校正。
     */
    private var countdownEndTime = 0L

    /**
     * 公开的倒计时启动方法（用于 SmsCodeFragment 打开时自动开始倒计时）
     */
    fun startCountdownPublic() {
        startCountdown()
    }

    /**
     * 按当前时间立即校正一次倒计时。
     *
     * 进程在后台被冻结期间倒计时不会推进，而 LiveData 只会保留最后一个值，
     * 回到前台时先主动刷新一次，避免界面停留在冻结前的剩余秒数上。
     */
    fun refreshCountdown() {
        if (countdownJob?.isActive != true) return
        _countdownMLD.postValue(getCountdownRemainingSeconds())
    }

    /**
     * 生成注册时的初始密码
     *
     * 验证码登录遇到未注册手机号会自动注册，而注册接口要求带密码。以前写死固定弱口令，
     * 等于所有自动注册账号共用一个密码；改为每次随机生成，用户后续用验证码登录后
     * 可在「账号与安全」里重设密码。
     */
    private fun generateRegisterPassword(): String {
        return java.util.UUID.randomUUID().toString().replace("-", "").take(12)
    }

    /**
     * 登录失败的用户提示
     *
     * 网络层失败（HTTP onFailure，[HTTP_ERROR_NO_NETWORK]）不能把异常报文直接甩给用户——现场是
     * 「Request failed with code: java.net.UnknownHostException...」，用户只能理解为「坏了」。
     * 提示要回答「现在该怎么办」：没通路就去开网，有通路但请求没走通就是弱网、稍后重试。
     *
     * 分两层判：先由错误码确认是网络层失败，再用 [NetworkUtil] 分「没通路」与「弱网」。
     * **别只凭 NetworkUtil 判定**——断网时账号/验证码错误同样会报出来，那类要照常显示业务文案。
     * 口径与 AI 翻译（`TranslateViewModel.buildErrorTips`）一致；VALIDATED 只影响措辞，把
     * 「连着 WiFi 但出不去」也算成没有网络。
     */
    private fun buildLoginErrorMsg(error: Error): String? {
        if (error.code != HTTP_ERROR_NO_NETWORK) return error.message
        val context = GlassesApplication.application
        val hasNetwork = NetworkUtil.hasAvailableNetwork(context)
        val validated = hasNetwork && NetworkUtil.isNetworkValidated(context)
        return context.getString(
            if (!hasNetwork || !validated) R.string.login_no_network
            else R.string.login_network_error
        )
    }

    /**
     * 计算剩余倒计时秒数（向上取整，最小为 0）
     */
    private fun getCountdownRemainingSeconds(): Int {
        val remainMs = countdownEndTime - SystemClock.elapsedRealtime()
        return if (remainMs <= 0) 0 else ((remainMs + 999) / 1000).toInt()
    }

    private fun startCountdown() {
        countdownJob?.cancel()
        countdownEndTime = SystemClock.elapsedRealtime() + COUNTDOWN_SECONDS * 1000L
        countdownJob = viewModelScope.launch {
            while (true) {
                val remaining = getCountdownRemainingSeconds()
                _countdownMLD.postValue(remaining)
                if (remaining <= 0) break
                // 对齐到下一个整秒边界，避免误差累积
                val remainMs = countdownEndTime - SystemClock.elapsedRealtime()
                delay(if (remainMs % 1000L == 0L) 1000L else remainMs % 1000L)
            }
        }
    }

    private fun stopCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        countdownEndTime = 0L
    }

    override fun onCleared() {
        super.onCleared()
        stopCountdown()
    }
}
