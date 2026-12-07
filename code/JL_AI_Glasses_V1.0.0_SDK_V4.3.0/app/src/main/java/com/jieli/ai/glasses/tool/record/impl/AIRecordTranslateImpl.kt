package com.jieli.ai.glasses.tool.record.impl

import com.jieli.ai.glasses.data.model.translation.RoleInfo
import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.ai.glasses.tool.ai.doubao.translate.MachineTranslation
import com.jieli.ai.glasses.tool.ai.doubao.translate.OnTranslateResultCallback
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.TranslateTextParam
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.bean.translation.TranslationResult
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.JL_Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * AI录音机器翻译
 *
 * 统一管理多种AI录音翻译方式（当前仅豆包机器翻译）。结构对齐 [AIRecordRecognitionImpl]：
 * 1. 翻译方式枚举（[TranslateMode]）
 * 2. 任务管理（taskId + 活跃任务表）
 * 3. 回调桥接（[OnTranslateResultCallback] → [AIRecordTranslateCallBack]）
 *
 * @author zhanghuanming
 * @create 2026/8/17 16:56
 */
class AIRecordTranslateImpl : IAIRecordTranslateApi {

    companion object {

        private const val TAG = "AIRecordTranslateImpl"

        /** 兜底设备地址：调用方没设 mac 时用 */
        private const val DEFAULT_MAC = "11:22:33:44:55:66"
    }

    /** 当前使用的翻译方式 */
    private var currentMode = TranslateMode.DOUBAO_MACHINE_TRANSLATION

    /** 设备地址 */
    private var mac = ""

    /** 角色信息 */
    private var roleInfo: RoleInfo? = null

    /** 会议记录ID */
    private var sessionId = 0

    /** 是否A2DP播报 */
    private var isUseA2DP = false

    private val taskIdGenerator = AtomicInteger(1)
    private val tasks = ConcurrentHashMap<Int, ActiveTask>()

    override val isWorking: Boolean
        get() = tasks.isNotEmpty()

    fun setMac(mac: String) {
        this.mac = mac
    }

    fun setRoleInfo(roleInfo: RoleInfo?) {
        this.roleInfo = roleInfo
    }

    fun setSessionId(sessionId: Int) {
        this.sessionId = sessionId
    }

    fun setUseA2DP(useA2DP: Boolean) {
        this.isUseA2DP = useA2DP
    }

    fun setTranslateMode(mode: TranslateMode) {
        this.currentMode = mode
    }

    fun getLanguageCode(regionCode: String?): String {
        if (regionCode.isNullOrEmpty()) {
            return ""
        }
        // 区域代码形如 zh-CN / zh_CN，取语言部分
        if (regionCode.contains("-")) {
            return regionCode.split("-")[0]
        }
        if (regionCode.contains("_")) {
            return regionCode.split("_")[0]
        }
        // 已经是语言代码，直接返回
        return regionCode
    }

    override fun startTranslate(
        texts: List<String>,
        sourceLanguage: String?,
        destLanguage: String,
        callback: AIRecordTranslateCallBack
    ) {
        if (texts.isEmpty()) {
            callback.onTranslateError(-1, ErrorCode.SUB_ERR_PARAMETER, "Text list is empty.")
            return
        }
        if (destLanguage.isEmpty()) {
            callback.onTranslateError(
                -1, ErrorCode.SUB_ERR_PARAMETER, "Source or dest language is empty."
            )
            return
        }

        val taskId = taskIdGenerator.getAndIncrement()
        JL_Log.d(
            TAG, "startTranslate", "taskId=$taskId mode=$currentMode"
                    + " textCount=${texts.size} src=$sourceLanguage dest=$destLanguage"
        )

        when (currentMode) {
            TranslateMode.DOUBAO_MACHINE_TRANSLATION ->
                startMachineTranslation(taskId, texts, sourceLanguage, destLanguage, callback)
        }
    }

    override fun cancelTranslate(taskId: Int) {
        JL_Log.d(TAG, "cancelTranslate", "taskId=$taskId")
        tasks.remove(taskId)?.cancel()
    }

    /* ---------------------------------------- *
     * 豆包机器翻译
     * ---------------------------------------- */

    private fun startMachineTranslation(
        taskId: Int,
        texts: List<String>,
        sourceLanguage: String?,
        destLanguage: String,
        callback: AIRecordTranslateCallBack
    ) {
        val translation = MachineTranslation()
        translation.sessionId = sessionId
        translation.isUseA2DP = isUseA2DP

        // 区域代码转语言代码
        val sourceLang = getLanguageCode(sourceLanguage)
        val destLang = getLanguageCode(destLanguage)

        // 设备地址 / 角色信息兜底
        val deviceMac = if (mac.isEmpty()) DEFAULT_MAC else mac
        val info = roleInfo
            ?: RoleInfo(TranslationMode.MODE_RECORDING_TRANSLATION, RoleInfo.ROLE_PHONE)

        val param = TranslateTextParam(deviceMac, info, taskId, sourceLang, destLang, texts, true)

        tasks[taskId] = ActiveTask(taskId, translation, callback)

        // 译文按原文顺序收集，预填充空串避免越界
        val translationTexts = MutableList(texts.size) { "" }
        var index = 0
        // 桥接回调：OnTranslateResultCallback → AIRecordTranslateCallBack
        translation.start(param, object : OnTranslateResultCallback {

            override fun onTranslateRecord(record: TranslationRecord) {
                // 翻译记录（保存历史用），上层暂不处理
                JL_Log.d(TAG, "onTranslateRecord", "record=$record")
            }

            override fun onStart() {
                callback.onStart(taskId)
            }

            override fun onTranslateResult(result: TranslationResult) {
                if (index < translationTexts.size) {
                    translationTexts[index] = result.translationText
                }
                index++
            }

            override fun onTranslateError(id: Long, code: Int, message: String?) {
                callback.onTranslateError(taskId, code, message)
                tasks.remove(taskId)
            }

            override fun onStop(reason: Int, message: String?) {
                tasks.remove(taskId)
                callback.onTranslateResult(taskId, translationTexts)
                callback.onTranslateCompleted(taskId, reason, message)
            }
        })
    }

    /* ---------------------------------------- *
     * 内部类
     * ---------------------------------------- */

    /**
     * 翻译方式
     */
    enum class TranslateMode {
        /**
         * 豆包机器翻译
         */
        DOUBAO_MACHINE_TRANSLATION,
    }

    /**
     * 活跃任务（用于取消）
     */
    private class ActiveTask(
        val taskId: Int,
        val translation: MachineTranslation,
        val callback: AIRecordTranslateCallBack?
    ) {

        fun cancel() {
            translation.stop()
        }
    }
}
