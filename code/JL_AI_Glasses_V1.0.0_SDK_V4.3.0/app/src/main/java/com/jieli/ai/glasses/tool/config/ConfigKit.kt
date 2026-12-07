package com.jieli.ai.glasses.tool.config

import android.content.Context
import androidx.core.content.edit
import com.google.gson.GsonBuilder
import com.google.gson.JsonSyntaxException
import com.google.gson.Strictness
import com.jieli.ai.glasses.BuildConfig
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.data.model.device.DeviceSettings
import com.jieli.ai.glasses.data.model.translation.ai_auth.AIAuthMessage
import com.jieli.ai.glasses.data.model.user.UserInfo
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig
import com.jieli.ai.glasses.tool.http.UserConfigKit
import com.jieli.ai.glasses.util.DeviceUtil
import com.jieli.ai.glasses.util.StorageRootMode

/**
 * ConfigKit
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/6/25 11:35
 * note: 配置工具类
 */
class ConfigKit private constructor(context: Context) {

    companion object {

        private const val CONFIG_FILE_NAME = "ai_glasses_config.sp"

        // ---- 功能索引 ----

        private const val KEY_AGREE_USER_EXPERIENCE = "agree_user_experience"
        private const val KEY_AGREE_AI_PLAN = "agree_ai_plan"

        private const val KEY_AI_AUTH_MESSAGE = "ai_auth_message"

        /** AI 助手声音角色 (存储 VoiceGender.name) */
        private const val KEY_ASSISTANT_GENDER = "assistant_gender"

        private const val KEY_FUNCTION_GUIDE_PREFIX = "function_guide_"

        private const val KEY_FUNCTION_ENABLED_PREFIX = "function_enabled_"

        private const val KEY_DEVICE_SETTINGS_PREFIX = "device_settings_"


        // ---- 功能配置 ----

        private const val KEY_DEBUG_MODE = "debug_mode"

        private const val KEY_TEST_LOCAL_OTA = "test_local_ota"

        /**
         * 业务数据根目录的持久化决策（[StorageRootMode] 的 name）
         *
         * 必须存在 ConfigKit（设备级），不能放进会随退出登录清空的 UserConfigKit：
         * 换账号不应该改变数据落在哪个根上。
         */
        private const val KEY_STORAGE_ROOT_MODE = "storage_root_mode"

        // ---- 软件更新 ----

        /** App更新：最后弹窗的版本号 */
        private const val KEY_APP_UPDATE_LAST_VERSION = "app_update_last_version"

        /** App更新：最后弹窗的日期 (yyyyMMdd) */
        private const val KEY_APP_UPDATE_LAST_DISMISS_DATE = "app_update_last_dismiss_date"


        // ---- 常量定义 ----

        // 应用标识与蒲公英凭据由 local.properties 注入 (见 app/build.gradle.kts)，
        // 源码中不保留真实值，避免外发工程/产物泄露。未配置时对应功能会明确报错。


        // ---- 功能名称 ----

        const val FUNC_HISTORY_LIST = "history_list"

        const val FUNC_GALLERY_AUTO_SAVE = "gallery_auto_save"//相册自动保存

        const val FUNC_AI_RECORDING = "ai_recording"

        const val FUNC_IGNORING_BATTERY_OPTIMIZATIONS = "ignoring_battery_optimizations"

        @Volatile
        private var instance: ConfigKit? = null

        private val gson = GsonBuilder().setStrictness(Strictness.LENIENT).create()

        fun isInitialized(): Boolean {
            return instance != null
        }

        fun getInstance(): ConfigKit = instance ?: synchronized(ConfigKit::class.java) {
            instance ?: ConfigKit(GlassesApplication.application).also { instance = it }
        }
    }

    private val sp = context.getSharedPreferences(CONFIG_FILE_NAME, Context.MODE_PRIVATE)


    fun isAgreeUserExperience(): Boolean {
        return sp.getBoolean(KEY_AGREE_USER_EXPERIENCE, false)
    }

    fun setAgreeUserExperience(agree: Boolean) {
        sp.edit { putBoolean(KEY_AGREE_USER_EXPERIENCE, agree) }
    }

    fun isAgreeAIPlan(): Boolean {
        return sp.getBoolean(KEY_AGREE_AI_PLAN, false)
    }

    fun setAgreeAIPlan(agree: Boolean) {
        sp.edit { putBoolean(KEY_AGREE_AI_PLAN, agree) }
    }

    /**
     * 当前登录用户的 UID（空串 = 未登录）
     *
     * **UID 的唯一存储在 [UserConfigKit] 的 [UserInfo] 里**，这里只是给「按 uid 拼 key」的老调用点
     * （功能引导 / 功能开关 / 相册自动保存）留的入口。新代码直接用 `UserConfigKit.getUserInfo()`，
     * 那里能一并拿到 [UserInfo.isValid] 做判断。
     */
    fun getUserUUID(): String = UserConfigKit.getInstance().getUserInfo().uid

    fun getAppUuid(): String {
        return BuildConfig.APP_UUID
    }

    fun isNeedFunctionGuide(functionName: String): Boolean {
        return sp.getBoolean(KEY_FUNCTION_GUIDE_PREFIX + getUserUUID() + "_" + functionName, true)
    }

    fun setNeedFunctionGuide(functionName: String, need: Boolean) {
        val uid = getUserUUID()
        if (uid.isEmpty()) return
        sp.edit { putBoolean(KEY_FUNCTION_GUIDE_PREFIX + uid + "_" + functionName, need) }
    }


    fun isDebugMode(): Boolean {
        return sp.getBoolean(KEY_DEBUG_MODE, BuildConfig.DEBUG)
    }

    fun setDebugMode(debug: Boolean) {
        sp.edit { putBoolean(KEY_DEBUG_MODE, debug) }
    }

    fun isTestLocalOta(): Boolean {
        return sp.getBoolean(KEY_TEST_LOCAL_OTA, false)
    }

    fun setTestLocalOta(test: Boolean) {
        sp.edit { putBoolean(KEY_TEST_LOCAL_OTA, test) }
    }

    /**
     * 业务数据根目录的持久化决策
     *
     * 默认 [StorageRootMode.UNKNOWN]：还没成功落定过，下次按 [com.jieli.ai.glasses.util.StorageRootPolicy] 重新判定。
     */
    fun getStorageRootMode(): StorageRootMode {
        val name = sp.getString(KEY_STORAGE_ROOT_MODE, null) ?: return StorageRootMode.UNKNOWN
        return runCatching { StorageRootMode.valueOf(name) }.getOrDefault(StorageRootMode.UNKNOWN)
    }

    /**
     * 写入业务数据根目录决策
     *
     * **必须 commit**：这是终态决策（尤其 INTERNAL），进程在写入后立刻退出也不能丢，
     * 否则下次启动可能重新选外部，内部已写的数据会突然“看不见”。
     */
    fun setStorageRootMode(mode: StorageRootMode) {
        sp.edit(commit = true) { putString(KEY_STORAGE_ROOT_MODE, mode.name) }
    }

    /**
     * 获取 App 更新最后弹窗的版本号
     */
    fun getAppUpdateLastVersion(): String {
        return sp.getString(KEY_APP_UPDATE_LAST_VERSION, "") ?: ""
    }

    /**
     * 记录 App 更新弹窗的版本号和日期
     * @param version 当前弹窗的版本号
     */
    fun recordAppUpdateDismiss(version: String) {
        val today = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.getDefault())
            .format(java.util.Date())
        sp.edit {
            putString(KEY_APP_UPDATE_LAST_VERSION, version)
            putString(KEY_APP_UPDATE_LAST_DISMISS_DATE, today)
        }
    }

    /**
     * 判断当前版本今天是否应该弹窗
     * @param version 检测到的新版本号
     * @return true=应该弹窗, false=今天已弹过该版本
     */
    fun shouldShowAppUpdateDialog(version: String): Boolean {
        val lastVersion = sp.getString(KEY_APP_UPDATE_LAST_VERSION, "") ?: ""
        val lastDate = sp.getString(KEY_APP_UPDATE_LAST_DISMISS_DATE, "") ?: ""
        val today = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.getDefault())
            .format(java.util.Date())

        // 版本不同，始终弹窗
        if (version != lastVersion) return true
        // 同版本但日期不同（新的一天），允许弹窗
        if (today != lastDate) return true
        // 同版本且同一天，不再弹窗
        return false
    }

    fun isFunctionEnabled(functionName: String): Boolean {
        return sp.getBoolean(KEY_FUNCTION_ENABLED_PREFIX + getUserUUID() + "_" + functionName, true)
    }

    fun setFunctionEnabled(functionName: String, need: Boolean) {
        val uid = getUserUUID()
        if (uid.isEmpty()) return
        sp.edit {
            putBoolean(
                KEY_FUNCTION_ENABLED_PREFIX + uid + "_" + functionName, need
            )
        }
    }

    /**
     * 相册「自动保存到相册」开关
     *
     * **默认关**：设备文件默认只下载到 App 内部空间，要不要再往手机系统相册里放一份由用户显式打开。
     * 走专用方法而不是 [isFunctionEnabled] 的默认值——后者的默认是 true，是给其它功能用的，改它会
     * 连带影响历史记录、AI 录音那些开关。
     */
    fun isGalleryAutoSaveEnabled(): Boolean {
        return sp.getBoolean(
            KEY_FUNCTION_ENABLED_PREFIX + getUserUUID() + "_" + FUNC_GALLERY_AUTO_SAVE,
            false
        )
    }

    fun getPgyerAppKey(): String {
        return BuildConfig.PGYER_APP_KEY
    }

    fun getPgyerApiKey(): String {
        return BuildConfig.PGYER_API_KEY
    }

    fun getDeviceSettings(mac: String): DeviceSettings? {
        val json = sp.getString(getDeviceSettingsKey(mac), null) ?: return null
        return try {
            gson.fromJson(json, DeviceSettings::class.java)
        } catch (_: Exception) {
            null
        }
    }

    fun saveDeviceSettings(mac: String, settings: DeviceSettings) {
        sp.edit {
            putString(getDeviceSettingsKey(mac), gson.toJson(settings))
        }
    }

    fun removeDeviceSettings(mac: String) {
        sp.edit {
            remove(getDeviceSettingsKey(mac))
        }
    }

    fun getAIAuthMessage(): AIAuthMessage? {
        val json = sp.getString(KEY_AI_AUTH_MESSAGE, "")
        if (json.isNullOrEmpty()) return null
        try {
            return AIConfig.gson.fromJson(json, AIAuthMessage::class.java)
        } catch (_: JsonSyntaxException) {
        }
        return null
    }

    fun updateAIAuthMessage(aiAuthMessage: AIAuthMessage) {
        sp.edit {
            putString(KEY_AI_AUTH_MESSAGE, aiAuthMessage.toString())
        }
    }

    fun clearAIAuthMessage() {
        //同 UserConfigKit.clearUserInfo：退出登录后紧接着可能 exitProcess，异步落盘赶不上
        sp.edit(commit = true) {
            remove(KEY_AI_AUTH_MESSAGE)
        }
    }

    /**
     * AI 助手声音角色 (VoiceGender.name), 未设置返回空串
     */
    fun getAssistantVoiceGender(): String {
        return sp.getString(KEY_ASSISTANT_GENDER, "") ?: ""
    }

    /**
     * 保存 AI 助手声音角色 (VoiceGender.name)
     */
    fun setAssistantVoiceGender(gender: String) {
        sp.edit {
            putString(KEY_ASSISTANT_GENDER, gender)
        }
    }

    private fun getDeviceSettingsKey(mac: String): String {
        return KEY_DEVICE_SETTINGS_PREFIX + DeviceUtil.formatDeviceAddress(mac)
    }
}