package com.jieli.ai.glasses.tool.record.impl

import com.jieli.ai.glasses.tool.ai.doubao.recognition.AudioFileRecognition
import com.jieli.ai.glasses.tool.ai.doubao.recognition.AudioStreamRecognition
import com.jieli.ai.glasses.tool.ai.doubao.recognition.OnStreamRecognitionResultCallback
import com.jieli.ai.glasses.tool.ai.doubao.recognition.model.request.StreamRecognitionParam
import com.jieli.ai.glasses.tool.record.uitl.SubtitleUtil
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.JL_Log
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * AI录音识别
 *
 * 统一管理多种AI录音识别方式：
 * 1. 豆包录音文件识别（[AudioFileRecognition]）
 * 2. 豆包流式语音识别（[AudioStreamRecognition]）
 * 3. 科大讯飞录音文件识别（待实现）
 *
 * @author zhanghuanming
 * @create 2026/8/12 15:11
 */
class AIRecordRecognitionImpl : IAIRecordRecognitionApi {

    companion object {

        private const val TAG = "AIRecordImpl"

        /** 流式发送每帧大小（字节），200ms @ 16k 16bit mono = 6400 */
        private const val STREAM_CHUNK_SIZE = 6400

        /** 分片间隔：模拟实时流，别把整段音频一口气灌给云端 */
        private const val STREAM_CHUNK_INTERVAL_MS = 180L
    }

    /** 当前使用的识别方式 */
    private var currentMode = RecognitionMode.DOUBAO_STREAM_RECOGNITION

    /** 语音识别 API Key */
    private var apiKey: String? = null

    /** 资源ID */
    private var resourceId: String? = null

    private val taskIdGenerator = AtomicInteger(1)
    private val tasks = ConcurrentHashMap<Int, ActiveTask>()
    private val workPool: ExecutorService = Executors.newCachedThreadPool()

    override val isWorking: Boolean
        get() = tasks.isNotEmpty()

    fun setApiKey(apiKey: String?) {
        this.apiKey = apiKey
    }

    fun setResourceId(resourceId: String?) {
        this.resourceId = resourceId
    }

    fun setRecognitionMode(mode: RecognitionMode) {
        this.currentMode = mode
    }

    override fun startRecognition(
        filePath: String,
        sourceLanguage: String?,
        callback: AIRecordRecognitionCallBack
    ) {
        if (apiKey.isNullOrEmpty()) {
            callback.onRecognitionError(-1, ErrorCode.SUB_ERR_PARAMETER, "API Key is empty.")
            return
        }
        if (filePath.isEmpty()) {
            callback.onRecognitionError(-1, ErrorCode.SUB_ERR_PARAMETER, "File path is empty.")
            return
        }

        val taskId = taskIdGenerator.getAndIncrement()
        JL_Log.d(TAG, "startRecognition", "taskId=$taskId mode=$currentMode file=$filePath")

        when (currentMode) {
            RecognitionMode.DOUBAO_STREAM_RECOGNITION ->
                startStreamRecognition(taskId, filePath, sourceLanguage, callback)

            RecognitionMode.DOUBAO_FILE_RECOGNITION ->
                startFileRecognition(taskId, filePath, sourceLanguage, callback)

            RecognitionMode.IFLYTEK_FILE_RECOGNITION ->
                callback.onRecognitionError(
                    taskId, ErrorCode.SUB_ERR_UNSUPPORTED_FUNCTION,
                    "Recognition mode not supported: $currentMode"
                )
        }
    }

    override fun cancelRecognition(taskId: Int) {
        JL_Log.d(TAG, "cancelRecognition", "taskId=$taskId")
        tasks.remove(taskId)?.cancel()
    }

    /* ---------------------------------------- *
     * 豆包流式语音识别
     * ---------------------------------------- */

    private fun startStreamRecognition(
        taskId: Int,
        filePath: String,
        sourceLanguage: String?,
        callback: AIRecordRecognitionCallBack
    ) {
        val streamRecognition = AudioStreamRecognition()
        streamRecognition.setApiKey(apiKey)
        resourceId?.takeIf { it.isNotEmpty() }?.let { streamRecognition.setResourceId(it) }
        val audioInfo = StreamRecognitionParam.AudioInfo.wav16000()
        audioInfo.setLanguage(sourceLanguage)
        val param = StreamRecognitionParam(
            StreamRecognitionParam.UserInfo("uid_$taskId"),
            audioInfo,
            StreamRecognitionParam.RequestConfig.defaultStream()
        )

        val task = ActiveTask(taskId, streamRecognition, callback)
        tasks[taskId] = task

        // 桥接回调
        streamRecognition.start(param, object : OnStreamRecognitionResultCallback {

            override fun onConnected() {
                // 连接建立后才开始读文件并流式发送
                workPool.submit { streamAudioFile(taskId, filePath, streamRecognition, callback) }
            }

            override fun onRecognitionResult(
                text: String?,
                isFinal: Boolean,
                sequence: Int,
                rawJson: String?
            ) {
                // 透传原始 JSON
                if (!rawJson.isNullOrEmpty()) {
                    callback.onRawResult(taskId, rawJson, isFinal)
                }
                if (!isFinal) return
                // 最终文本
                if (!text.isNullOrEmpty()) {
                    callback.onRecognitionResult(taskId, text)
                }
                // 流式识别：在识别层把原始 JSON 解析成统一的字幕列表，
                // 上层无需关心豆包流式数据的具体格式
                if (!rawJson.isNullOrEmpty()) {
                    callback.onRecognitionSubtitleList(
                        taskId,
                        SubtitleUtil.parseDouBaoStreamRawJsonToSubtitleList(rawJson)
                    )
                }
            }

            override fun onError(code: Int, message: String?) {
                callback.onRecognitionError(taskId, code, message)
                tasks.remove(taskId)
            }

            override fun onStop(code: Int, message: String?) {
                tasks.remove(taskId)
                callback.onRecognitionCompleted(taskId, code, message)
            }
        })

        callback.onStart(taskId)
    }

    /**
     * 读取音频文件并通过 WebSocket 流式发送
     *
     * 边读边发：录音文件可达几百 MB（4 小时上限下 WAV 就有 460MB），整段读进 byte[] 会 OOM。
     * 文件长度已知，「是不是最后一块」按偏移直接算，不需要预读。
     *
     * 发的是完整 WAV（含 44 字节头）—— 与 [StreamRecognitionParam.AudioInfo.wav16000] 声明的
     * format 一致，别按 PCM 去剥头。
     */
    private fun streamAudioFile(
        taskId: Int,
        filePath: String,
        recognition: AudioStreamRecognition,
        callback: AIRecordRecognitionCallBack
    ) {
        val file = File(filePath)
        if (!file.isFile) {
            JL_Log.w(TAG, "streamAudioFile", "File not found: $filePath")
            callback.onRecognitionError(
                taskId, ErrorCode.SUB_ERR_PARAMETER, "File not found: $filePath"
            )
            tasks.remove(taskId)
            return
        }

        val totalSize = file.length()
        try {
            FileInputStream(file).use { input ->
                var offset = 0L
                var chunkIndex = 0
                while (offset < totalSize) {
                    if (!tasks.containsKey(taskId)) {
                        JL_Log.d(TAG, "streamAudioFile", "task $taskId cancelled.")
                        return
                    }
                    val want = minOf(STREAM_CHUNK_SIZE.toLong(), totalSize - offset).toInt()
                    val buffer = ByteArray(want)
                    val read = readFully(input, buffer)
                    if (read <= 0) break
                    offset += read
                    // 读不满说明文件被截断了，这一块就是最后一块
                    val isLast = offset >= totalSize || read < want
                    recognition.sendAudio(
                        if (read == want) buffer else buffer.copyOf(read), isLast
                    )
                    chunkIndex++
                    if (!isLast) {
                        try {
                            Thread.sleep(STREAM_CHUNK_INTERVAL_MS)
                        } catch (e: InterruptedException) {
                            Thread.currentThread().interrupt()
                            break
                        }
                    }
                }
                JL_Log.d(TAG, "streamAudioFile", "Sent $chunkIndex chunks, taskId=$taskId")
            }
        } catch (e: IOException) {
            JL_Log.w(TAG, "streamAudioFile", "IO error: $e")
            callback.onRecognitionError(
                taskId, ErrorCode.SUB_ERR_IO_EXCEPTION, "Read file failed: ${e.message}"
            )
            tasks.remove(taskId)
        }
    }

    /**
     * 尽量填满 buffer，返回实际读到的字节数；已到文件尾返回 0
     */
    private fun readFully(input: FileInputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val read = input.read(buffer, total, buffer.size - total)
            if (read < 0) break
            total += read
        }
        return total
    }

    /* ---------------------------------------- *
     * 豆包录音文件识别（暂占位，需先上传文件获取URL）
     * ---------------------------------------- */

    private fun startFileRecognition(
        taskId: Int,
        filePath: String,
        sourceLanguage: String?,
        callback: AIRecordRecognitionCallBack
    ) {
        // TODO: 需要先上传音频文件到服务器获取 URL，再提交给豆包
        JL_Log.w(TAG, "startFileRecognition", "Not yet implemented. Need file upload service.")
        callback.onRecognitionError(
            taskId, ErrorCode.SUB_ERR_UNSUPPORTED_FUNCTION,
            "File recognition not yet implemented. Please upload file to server first."
        )
    }

    /* ---------------------------------------- *
     * 内部类
     * ---------------------------------------- */

    /**
     * 识别方式
     */
    enum class RecognitionMode {
        /**
         * 豆包录音文件识别
         */
        DOUBAO_FILE_RECOGNITION,

        /**
         * 豆包流式语音识别
         */
        DOUBAO_STREAM_RECOGNITION,

        /**
         * 科大讯飞录音文件识别
         */
        IFLYTEK_FILE_RECOGNITION
    }

    /**
     * 活跃任务（用于取消）
     */
    private class ActiveTask(
        val taskId: Int,
        val streamRecognition: AudioStreamRecognition?,
        val fileRecognition: AudioFileRecognition?,
        val callback: AIRecordRecognitionCallBack?
    ) {

        constructor(
            taskId: Int,
            recognition: AudioStreamRecognition,
            callback: AIRecordRecognitionCallBack?
        ) : this(taskId, recognition, null, callback)

        constructor(
            taskId: Int,
            recognition: AudioFileRecognition,
            callback: AIRecordRecognitionCallBack?
        ) : this(taskId, null, recognition, callback)

        fun cancel() {
            streamRecognition?.stop()
            fileRecognition?.stop()
        }
    }
}
