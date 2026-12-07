package com.jieli.ai.glasses.tool.ai.doubao.tts

import android.os.Handler
import android.os.Looper
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.data.constant.Constants as GlassesConstants
import com.jieli.ai.glasses.data.local.repository.TranslationRepository
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.ai.glasses.tool.ai.doubao.tts.model.RequestParams
import com.jieli.ai.glasses.tool.ai.doubao.tts.model.TtsRequest
import com.jieli.ai.glasses.tool.ai.doubao.tts.model.User
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.ai.glasses.util.TranslateUtil
import com.jieli.ai.glasses.util.WavUtil
import com.jieli.bluetooth.utils.JL_Log
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * LazySourceTtsSynthesizer - 原文 TTS 懒合成
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/11/6
 * note: 翻译过程中不再为每条记录额外合成原文音频, 只在打开翻译记录/播放原文时
 *       才按记录懒合成原文 WAV。原文合成原本只是存档、不参与播报, 却和译文共用
 *       [TtsManager] 的串行队列, 会把下一句的合成与播报整段推后 —— 同声传译的延迟
 *       正是被这一步逐句累加的。
 */
class LazySourceTtsSynthesizer private constructor() {

    companion object {
        private const val TAG = "LazySourceTtsSynthesizer"

        /** 单条原文 TTS 合成超时(ms), 超时按失败处理, 避免记录页/播放一直等待 */
        private const val TIMEOUT_MS = 10000L

        @Volatile
        private var instance: LazySourceTtsSynthesizer? = null

        fun getInstance(): LazySourceTtsSynthesizer {
            return instance ?: synchronized(this) {
                instance ?: LazySourceTtsSynthesizer().also { instance = it }
            }
        }
    }

    private val ttsGenerator = TtsGenerator()

    /** 单线程串行合成: 与记录页的展示顺序一致, 也避免并发触发服务端会话上限 */
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()

    private val uiHandler = Handler(Looper.getMainLooper())

    /** 正在合成的记录 (key 见 [getRecordKey]) */
    private val pendingRecords = ConcurrentHashMap.newKeySet<Int>()

    /** 同一记录等待结果的回调 (打开记录页 + 点击播放可能同时注册) */
    private val pendingCallbacks =
        ConcurrentHashMap<Int, MutableList<OnSynthesizeCallback>>()

    /** 合成失败的记录, 避免界面刷新时反复重试 */
    private val failedRecords = ConcurrentHashMap.newKeySet<Int>()

    /**
     * 清空失败记录, 重新打开记录页时允许重试
     */
    fun resetFailedRecords() {
        failedRecords.clear()
    }

    /**
     * 懒合成原文 WAV; 已有文件、正在合成或已失败时直接回调结果
     *
     * @param record 翻译记录
     * @param callback 结果回调 (主线程)
     */
    fun synthesize(record: TranslationRecord, callback: OnSynthesizeCallback?) {
        val cachedPath = record.srcFilePath
        if (cachedPath.isNotEmpty() && File(cachedPath).exists()) {
            postResult(callback, true, cachedPath)
            return
        }
        if (record.srcText.isEmpty()) {
            postResult(callback, false, null)
            return
        }
        val key = getRecordKey(record)
        if (failedRecords.contains(key)) {
            postResult(callback, false, null)
            return
        }
        val callbacks = pendingCallbacks.computeIfAbsent(key) {
            Collections.synchronizedList(mutableListOf())
        }
        if (callback != null) callbacks.add(callback)
        if (!pendingRecords.add(key)) {
            return // 已在合成队列中, 回调会在完成后统一分发
        }
        executor.execute { doSynthesize(record, key) }
    }

    /**
     * 执行一次合成 (工作线程): 收全 PCM → 存 WAV → 更新记录 → 分发结果
     *
     * 无论哪一步失败都必须走到 [finish]: 否则这条记录会一直占用 [pendingRecords],
     * 之后所有 synthesize 都会被当成「正在合成」而不回调, 记录页会一直转圈/播不出来。
     */
    private fun doSynthesize(record: TranslationRecord, key: Int) {
        var success = false
        var resultPath: String? = null
        // 超时后本次合成已被放弃: 迟到的结果不能再落盘, 否则会留下没人引用的孤儿 WAV。
        // 写盘与「放弃 + 清理」用同一把锁, 避免竞态下漏删。
        val lock = Any()
        var abandoned = false
        var savedPath: String? = null
        fun abandon() {
            // 放弃本次合成: 已经写出来的 WAV 删掉, 并置位让迟到的回调不再落盘
            synchronized(lock) {
                abandoned = true
                savedPath?.let {
                    File(it).delete()
                    savedPath = null
                }
            }
        }
        try {
            val request = buildRequest(record)
            if (request != null) {
                val latch = CountDownLatch(1)
                ttsGenerator.start(request) { stateResult ->
                    // 流式分片不是终态, 不能放行等待
                    if (stateResult.state != StateResult.STATE_STOP) return@start
                    // 这里跑在 TTS 连接线程上: 抛出去会打死进程, 同时必须保证放行等待
                    try {
                        val data = if (stateResult.isSuccess()) stateResult.data else null
                        if (data != null) {
                            synchronized(lock) {
                                if (!abandoned) savedPath = saveWav(record, data)
                            }
                        }
                    } catch (e: Exception) {
                        JL_Log.w(TAG, "doSynthesize", "save wav exception: ${e.message}")
                    } finally {
                        latch.countDown()
                    }
                }
                if (!latch.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                    JL_Log.w(TAG, "doSynthesize", "timeout. recordId: $key")
                    abandon()
                    ttsGenerator.forceStop()
                }
                val filePath = savedPath
                if (!filePath.isNullOrEmpty()) {
                    record.srcFilePath = filePath
                    record.srcFileDuration = WavUtil.getWavDuration(filePath)
                    TranslationRepository.getInstance().updateTranslationRecord(record) { result ->
                        JL_Log.d(TAG, "doSynthesize", "update record. id: $key, result: $result")
                    }
                    resultPath = filePath
                    success = true
                }
            }
        } catch (_: InterruptedException) {
            abandon()
            ttsGenerator.forceStop()
        } catch (e: Exception) {
            JL_Log.w(TAG, "doSynthesize", "Exception: ${e.message}")
            abandon()
        } finally {
            finish(key, success, resultPath)
        }
    }

    /**
     * 结束一次合成并通知该记录的所有等待回调
     */
    private fun finish(key: Int, success: Boolean, filePath: String?) {
        pendingRecords.remove(key)
        if (!success) {
            failedRecords.add(key)
        }
        val callbacks = pendingCallbacks.remove(key) ?: return
        val snapshot: List<OnSynthesizeCallback>
        synchronized(callbacks) {
            snapshot = ArrayList(callbacks)
        }
        for (callback in snapshot) {
            postResult(callback, success, filePath)
        }
    }

    /**
     * 记录键: 已入库的用主键, 未入库的退化为对象身份
     *
     * 用主键而不是对象本身, 是为了让「打开记录页遍历」与「点击播放」拿到的
     * 两个记录实例 (Room 每次查询都会新建) 命中同一次合成。
     */
    private fun getRecordKey(record: TranslationRecord): Int {
        return if (record.id > 0) record.id else System.identityHashCode(record)
    }

    private fun buildRequest(record: TranslationRecord): TtsRequest? {
        if (record.srcText.isEmpty()) return null
        return TtsRequest(
            User(record.mac),
            RequestParams(text = record.srcText, speaker = AssistantVoice.voiceFor(record.srcLanguage))
        )
    }

    /**
     * 保存 PCM 为 WAV; 记录目录不可用时返回 null (拼空目录会落到业务根下)
     */
    private fun saveWav(record: TranslationRecord, data: ByteArray?): String? {
        if (data == null || data.isEmpty()) return null
        val dirPath = FileUtil.createFunctionFolder(
            GlassesApplication.application, record.mac, GlassesConstants.DIR_TRANSLATION
        )
        if (dirPath.isEmpty()) {
            JL_Log.w(TAG, "saveWav", "translation dir is unavailable, skip saving src wav.")
            return null
        }
        val filename = "tts_src_${record.id}_${TranslateUtil.dateString}"
        val wavFilePath = "$dirPath${File.separator}$filename.wav"
        return if (WavUtil.pcmToWav(data, wavFilePath)) wavFilePath else null
    }

    private fun postResult(callback: OnSynthesizeCallback?, success: Boolean, filePath: String?) {
        if (callback == null) return
        uiHandler.post { callback.onResult(success, filePath) }
    }

    /**
     * 原文合成结果回调 (主线程)
     */
    fun interface OnSynthesizeCallback {
        fun onResult(success: Boolean, filePath: String?)
    }
}
