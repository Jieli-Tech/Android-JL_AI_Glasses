package com.jieli.ai.glasses.ui.launcher

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.data.model.user.UserInfo
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.tool.http.HttpManager
import com.jieli.ai.glasses.tool.http.UserConfigKit
import com.jieli.ai.glasses.tool.http.interfaces.Callback
import com.jieli.ai.glasses.tool.http.model.Error
import com.jieli.ai.glasses.tool.http.model.UserInfoResponse
import com.jieli.ai.glasses.ui.base.BaseViewModel
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.JL_Log
import kotlinx.coroutines.launch

/**
 * LauncherViewModel
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/6/1 16:18
 * note: 启动页逻辑实现
 */
class LauncherViewModel : BaseViewModel() {

    companion object {

        const val OP_LOGIN = 1
    }

    private val configKit = ConfigKit.getInstance()

    /**
     * 登录状态回调
     */
    private val _loginStateMLD = MutableLiveData<StateResult<String>>()

    val loginStateMLD: LiveData<StateResult<String>> = _loginStateMLD

    /**
     * 是否同意用户体验
     */
    fun isAgreeUserExperience(): Boolean = configKit.isAgreeUserExperience()

    /**
     * 是否同意AI计划
     */
    fun isAgreeAIPlan(): Boolean = configKit.isAgreeAIPlan()

    fun setAgreeUserExperience(agree: Boolean) {
        configKit.setAgreeUserExperience(agree)
    }

    fun setAgreeAIPlan(agree: Boolean) {
        configKit.setAgreeAIPlan(agree)
    }

    /**
     * 尝试通过缓存信息登录
     *
     * **放行的判据是「本地有没有 UID」，不是「本地有没有 token」**：`isLoginSuccess` 只是 HTTP 层
     * 存在 SP 里的一个标记，既不校验 token 有效性、也不保证 UID 拿到过。没有 UID 就没有用户目录
     * （相册 / 录音 / 收藏全按 UID 分段），进了主界面也是个空壳，而且会把错的目录路径缓存下来，
     * 只有重启进程才能恢复。
     *
     * 拉用户信息失败时退回本地缓存：断网但本地有有效 UserInfo 仍然放行，否则用户会被丢到登录页，
     * 而没网时也登不进去，等于死路。
     *
     * **判据顺序刻意是「先看 UID、再看 HTTP 标记」**：标记只是决定要不要去服务端刷一遍资料，
     * 不能当门槛。反过来写（先看标记）的话，标记一旦被 token 失效清成 false，本地就算还有有效
     * UserInfo 也直接判失败——而那条路径同时会清掉 UserInfo，用户就再也回不来了。
     */
    fun tryToLogin() {
        if (_loginStateMLD.value?.state == StateResult.STATE_WORKING) {
            return
        }
        _loginStateMLD.value = StateResult(OP_LOGIN, StateResult.STATE_WORKING, 0)
        viewModelScope.launch {
            val cached = UserConfigKit.getInstance().getUserInfo()
            if (!cached.isValid) {
                JL_Log.i(tag, "tryToLogin", "no cached uid, go to login.")
                _loginStateMLD.postValue(
                    StateResult(OP_LOGIN, StateResult.STATE_STOP, ErrorCode.SUB_ERR_OP_FAILED)
                )
                return@launch
            }
            if (!HttpManager.getInstance().isLoginSuccess) {
                //有 UID 但 HTTP 标记已失效（token 被清）：本地资料仍然完整，直接放行
                JL_Log.w(
                    tag, "tryToLogin",
                    "http login flag is false, fallback to cached user info, uid=${cached.uid}"
                )
                _loginStateMLD.postValue(
                    StateResult(OP_LOGIN, StateResult.STATE_STOP, ErrorCode.ERR_NONE)
                )
                return@launch
            }
            HttpManager.getInstance().getUserInfo(object : Callback<UserInfoResponse> {
                override fun onResult(result: UserInfoResponse) {
                    result.t?.let { info ->
                        UserConfigKit.getInstance().saveUserInfo(
                            UserInfo(
                                uid = info.id.toString(),
                                userName = info.username.orEmpty(),
                                avatar = info.avatar ?: "",
                                mobile = info.mobile.orEmpty(),
                                gender = info.gender.toString(),
                                birthday = "1970-01-01",
                            )
                        )
                        _loginStateMLD.postValue(
                            StateResult(OP_LOGIN, StateResult.STATE_STOP, ErrorCode.ERR_NONE)
                        )
                    } ?: run {
                        onError(
                            Error(
                                ErrorCode.SUB_ERR_NOT_FOUND_DATA,
                                ErrorCode.code2Msg(ErrorCode.SUB_ERR_NOT_FOUND_DATA)
                            )
                        )
                    }
                }

                override fun onError(error: Error) {
                    //拉不到就退回本地缓存：断网时本地有有效 UserInfo 仍然放行。
                    //不放行的话用户会被丢到登录页——而没网时也登不进去，等于死路。
                    //(result.t 为空也是走这里，同样按「拉不到」处理)
                    JL_Log.w(
                        tag, "tryToLogin",
                        "get user info failed: $error, fallback to cached user info, uid=${cached.uid}"
                    )
                    _loginStateMLD.postValue(
                        StateResult(OP_LOGIN, StateResult.STATE_STOP, ErrorCode.ERR_NONE)
                    )
                }
            })
        }
    }
}