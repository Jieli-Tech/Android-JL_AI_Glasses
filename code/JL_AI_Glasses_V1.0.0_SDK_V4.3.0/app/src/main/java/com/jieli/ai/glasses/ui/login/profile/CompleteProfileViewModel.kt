package com.jieli.ai.glasses.ui.login.profile

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.tool.http.HttpManager
import com.jieli.ai.glasses.tool.http.UserConfigKit
import com.jieli.ai.glasses.tool.http.interfaces.Callback
import com.jieli.ai.glasses.tool.http.model.UpdateUserInfoParam
import com.jieli.ai.glasses.tool.http.model.UserInfoResponse

/**
 * 完善资料页面 ViewModel
 *
 * @ClassName:      CompleteProfileViewModel
 * @Description:     处理完善资料的业务逻辑，提交用户名、性别到服务器，保存生日到本地
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/23
 */
class CompleteProfileViewModel : ViewModel() {

    companion object {
        /** 提交用户资料 */
        const val OP_SUBMIT_PROFILE = 1
    }

    private val _submitStateMLD = MutableLiveData<StateResult<Boolean>>()
    val submitStateMLD: LiveData<StateResult<Boolean>> = _submitStateMLD

    /**
     * 提交用户资料
     * @param username 用户名
     * @param gender 性别 (0=女, 1=男, -1=未选择)
     */
    fun submitProfile(username: String, gender: Int) {
        if (_submitStateMLD.value?.state == StateResult.STATE_WORKING) return
        _submitStateMLD.value = StateResult(OP_SUBMIT_PROFILE, StateResult.STATE_WORKING)

        // 构建请求参数（gender 为 -1 时传 0 作为默认值）
        val param = UpdateUserInfoParam(username, "", if (gender >= 0) gender else 0)
        HttpManager.getInstance().updateUserInfo(param, object : Callback<UserInfoResponse> {
            override fun onResult(result: UserInfoResponse) {
                // 保存到本地
                val userConfigKit = UserConfigKit.getInstance()
                userConfigKit.setUserName(username)
                userConfigKit.setGender(gender.toString())
//                userConfigKit.setBirthday(birthday)

                _submitStateMLD.postValue(
                    StateResult(OP_SUBMIT_PROFILE, StateResult.STATE_STOP, 0, data = true)
                )
            }

            override fun onError(error: com.jieli.ai.glasses.tool.http.model.Error) {
                _submitStateMLD.postValue(
                    StateResult(
                        OP_SUBMIT_PROFILE,
                        StateResult.STATE_STOP,
                        error.code,
                        error.message
                    )
                )
            }
        })
    }
}
