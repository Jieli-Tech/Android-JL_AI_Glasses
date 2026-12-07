package com.jieli.ai.glasses.ui.mine.debug

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.ui.base.BaseViewModel
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.utils.JL_Log
import java.io.File

/**
 * DebugSettingsViewModel
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/3
 * note: 调试配置逻辑实现
 */
class DebugSettingsViewModel : BaseViewModel() {

    private val configKit = ConfigKit.getInstance()

    private val _cfgChangeMLD = MutableLiveData<Boolean>()


    val cfgChangeMLD: LiveData<Boolean> = _cfgChangeMLD

    val piHomeSdkVersion = Constants.getLibVersionName()!!

    val piHomeSdkVersionCode = Constants.getLibVersionCode()

    val isSaveLogFile = JL_Log.isLog()

    /**
     * 日志存储位置
     *
     * 外部存储不可用时 SDK 已把目录兜底到内部 `files/logcat`（见 JL_Log.createFilePath），
     * 这里仍保留一次兜底，避免极端情况下 null 让调试页崩溃。
     */
    val logFilePath: String = JL_Log.getSaveLogPath(getContext())
        ?: File(getContext().filesDir, "logcat").absolutePath


    fun isDebugMode(): Boolean = configKit.isDebugMode()

    fun isTestLocalOta(): Boolean = configKit.isTestLocalOta()


    fun saveConfig(
        isDebugMode: Boolean,
        isTestLocalOta: Boolean
    ) {
        var isChange = false
        val cacheIsDebugMode = isDebugMode()
        val cacheIsTestLocalOta = isTestLocalOta()
        if (cacheIsDebugMode != isDebugMode) {
            configKit.setDebugMode(isDebugMode)
            if (getContext() is GlassesApplication) {
                (getContext() as GlassesApplication).enableLog(getContext(), isDebugMode)
            }
            isChange = true
        }
        if (cacheIsTestLocalOta != isTestLocalOta) {
            configKit.setTestLocalOta(isTestLocalOta)
            isChange = true
        }

        _cfgChangeMLD.postValue(isChange)
    }


}