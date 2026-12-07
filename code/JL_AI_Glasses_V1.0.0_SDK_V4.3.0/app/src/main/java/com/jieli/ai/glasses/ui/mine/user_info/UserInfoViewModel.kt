package com.jieli.ai.glasses.ui.mine.user_info

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.data.model.user.UserInfo
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.tool.http.HttpManager
import com.jieli.ai.glasses.tool.http.UserConfigKit
import com.jieli.ai.glasses.tool.http.interfaces.Callback
import com.jieli.ai.glasses.tool.http.model.UpdateUserInfoParam
import com.jieli.ai.glasses.tool.http.model.UserInfoResponse

/**
 * @ClassName: UserInfoViewModel
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2026/7/23 10:32
 */
class UserInfoViewModel : ViewModel() {

    /**头像 -Base64*/
    private val _avatarMLD = MutableLiveData<String>()
    val avatarMLD: LiveData<String> = _avatarMLD

    /**用户名*/
    private val _usernameMLD = MutableLiveData<String>()
    val usernameMLD: LiveData<String> = _usernameMLD

    /**性别*/
    private val _genderMLD = MutableLiveData<Int>()
    val genderMLD: LiveData<Int> = _genderMLD

    /**用户资料状态*/
    private val _userInfoStateMLD = MutableLiveData<StateResult<Boolean>>()
    val userInfoStateMLD: LiveData<StateResult<Boolean>> = _userInfoStateMLD

    // ===== 新增：加载状态 =====
    private val _loadStateMLD = MutableLiveData<StateResult<Boolean>>()
    val loadStateMLD: LiveData<StateResult<Boolean>> = _loadStateMLD


    fun checkLoginState(): Boolean {
        return HttpManager.getInstance().isLoginSuccess
    }

    /**
     * 初始化时加载用户信息
     * 在 ViewModel 创建时调用
     */
    fun loadUserInfo() {
        _loadStateMLD.value = StateResult(
            OP_LOAD_USER_INFO,
            StateResult.STATE_WORKING
        )
        val userConfigKit = UserConfigKit.getInstance()
        _avatarMLD.value = userConfigKit.getAvatar()
        _usernameMLD.value = userConfigKit.getUserName()
        _genderMLD.value = userConfigKit.getGender().toIntOrNull() ?: 0
    }

    /**
     * 更新用户资料（头像、用户名、性别）
     */
    fun updateUserInfo(avatar: String, username: String, gender: Int) {
        // 参数校验
        if (username.isBlank()) {
            _userInfoStateMLD.value = StateResult(
                OP_UPDATE_USER_INFO,
                StateResult.STATE_STOP,
                -1,
                "用户名不能为空"
            )
            return
        }

        _userInfoStateMLD.value = StateResult(
            OP_UPDATE_USER_INFO,
            StateResult.STATE_WORKING
        )

        val param = UpdateUserInfoParam(username, avatar, gender)
        HttpManager.getInstance().updateUserInfo(param, object : Callback<UserInfoResponse> {
            override fun onResult(result: UserInfoResponse) {
                // 更新成功，同步更新本地 LiveData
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
                loadUserInfo()
                _userInfoStateMLD.postValue(
                    StateResult(
                        OP_UPDATE_USER_INFO,
                        StateResult.STATE_STOP,
                        0,
                        data = true
                    )
                )
            }

            override fun onError(error: com.jieli.ai.glasses.tool.http.model.Error) {
                _userInfoStateMLD.postValue(
                    StateResult(
                        OP_UPDATE_USER_INFO,
                        StateResult.STATE_STOP,
                        error.code,
                        error.message
                    )
                )
            }
        })
    }

    /**
     * 单独更新头像（裁剪完成后调用）
     */
    fun updateAvatar(avatarUrl: String) {
        // 如果需要立即同步到服务器
        updateUserInfo(avatarUrl, _usernameMLD.value ?: "", _genderMLD.value ?: 0)
    }

    /**
     * 单独更新用户名
     */
    fun updateUsername(username: String) {
        updateUserInfo(_avatarMLD.value ?: "", username, _genderMLD.value ?: 0)
    }

    /**
     * 单独更新性别
     */
    fun updateGender(gender: Int) {
        updateUserInfo(_avatarMLD.value ?: "", _usernameMLD.value ?: "", gender)
    }

    companion object {
        private const val OP_LOAD_USER_INFO = 1
        private const val OP_UPDATE_USER_INFO = 2
    }
}
