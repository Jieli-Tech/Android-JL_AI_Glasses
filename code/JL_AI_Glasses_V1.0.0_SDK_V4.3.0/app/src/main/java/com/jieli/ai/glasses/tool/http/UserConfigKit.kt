package com.jieli.ai.glasses.tool.http

import android.content.Context
import androidx.core.content.edit
import com.google.gson.JsonSyntaxException
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.data.model.user.UserInfo
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig
import com.jieli.bluetooth.utils.JL_Log

/**
 *
 * @ClassName:      UserConfigKit
 * @Description:     用户配置管理工具类，用于存储和获取用户信息
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/21 19:52
 */
class UserConfigKit private constructor(context: Context) {

    companion object {

        private const val TAG = "UserConfigKit"

        private const val CONFIG_FILE_NAME = "ai_glasses_user_config.sp"

        /**
         * 整个 [UserInfo] 以 JSON 存一个 key
         *
         * 不拆成散字段是为了让 [clearUserInfo] 一次 `remove` 就原子清干净——以前 UID 存在
         * ConfigKit、资料存在这里，退出登录两边只清一边就会出现「有 UID 没资料」这种半截状态。
         */
        private const val KEY_USER_INFO = "user_info"

        @Volatile
        private var instance: UserConfigKit? = null

        fun isInitialized(): Boolean {
            return instance != null
        }

        fun getInstance(): UserConfigKit {
            if (instance == null) {
                synchronized(UserConfigKit::class.java) {
                    if (instance == null) {
                        instance = UserConfigKit(GlassesApplication.application)
                    }
                }
            }
            return instance!!
        }
    }

    private val sharedPreferences =
        context.getSharedPreferences(CONFIG_FILE_NAME, Context.MODE_PRIVATE)

    /**
     * 内存缓存
     *
     * [getUserInfo] 会被收藏判定这类逐条目调用的路径用到，不能每次都解析一遍 JSON。
     * 本进程独占写入，所以写时更新缓存即可，不需要考虑多进程一致性。
     */
    @Volatile
    private var cachedUserInfo: UserInfo? = null

    private var _isUserInfoComplete: Boolean = true

    /**
     * 当前登录用户信息；未登录时 [UserInfo.uid] 为空串
     */
    fun getUserInfo(): UserInfo {
        cachedUserInfo?.let { return it }
        val info = readUserInfo()
        cachedUserInfo = info
        return info
    }

    /**
     * 整体保存用户信息（登录成功、拉取/编辑资料成功后调用）
     */
    fun saveUserInfo(userInfo: UserInfo) {
        cachedUserInfo = userInfo
        sharedPreferences.edit {
            putString(KEY_USER_INFO, userInfo.toString())
        }
    }

    /**
     * 清除所有用户信息（退出登录时调用）
     *
     * 用 commit 而不是 apply：退出登录紧接着就会销毁 Activity，MainActivity 销毁时可能直接
     * exitProcess，异步落盘赶不上。
     */
    fun clearUserInfo() {
        cachedUserInfo = null
        sharedPreferences.edit(commit = true) {
            remove(KEY_USER_INFO)
        }
    }

    /**
     * 清除所有配置（恢复出厂设置）
     */
    fun clearAll() {
        cachedUserInfo = null
        sharedPreferences.edit {
            clear()
        }
    }

    /**
     * 获取用户名
     */
    fun getUserName(): String = getUserInfo().userName

    /**
     * 设置用户名
     */
    fun setUserName(userName: String) {
        saveUserInfo(getUserInfo().copy(userName = userName))
    }

    /**
     * 获取用户头像URL
     */
    fun getAvatar(): String = getUserInfo().avatar

    /**
     * 设置用户头像URL
     */
    fun setAvatar(avatar: String) {
        saveUserInfo(getUserInfo().copy(avatar = avatar))
    }

    /**
     * 获取手机号
     */
    fun getMobile(): String = getUserInfo().mobile

    /**
     * 设置手机号
     */
    fun setMobile(mobile: String) {
        saveUserInfo(getUserInfo().copy(mobile = mobile))
    }

    /**
     * 获取性别
     */
    fun getGender(): String = getUserInfo().gender

    /**
     * 设置性别
     */
    fun setGender(gender: String) {
        saveUserInfo(getUserInfo().copy(gender = gender))
    }

    /**
     * 获取生日
     */
    fun getBirthday(): String = getUserInfo().birthday

    /**
     * 设置生日
     */
    fun setBirthday(birthday: String) {
        saveUserInfo(getUserInfo().copy(birthday = birthday))
    }

    /**
     * 检查用户信息是否完整
     */
    fun isUserInfoComplete(): Boolean {
        return _isUserInfoComplete
    }

    fun setIsUserInfoComplete(isComplete: Boolean) {
        _isUserInfoComplete = isComplete
    }

    private fun readUserInfo(): UserInfo {
        val json = sharedPreferences.getString(KEY_USER_INFO, null)
        if (json.isNullOrEmpty()) return UserInfo()
        return try {
            AIConfig.gson.fromJson(json, UserInfo::class.java) ?: UserInfo()
        } catch (_: JsonSyntaxException) {
            JL_Log.e(TAG, "readUserInfo", "parse user info failed, treat as not logged in.")
            UserInfo()
        }
    }

}
