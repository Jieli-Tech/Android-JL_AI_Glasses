package com.jieli.ai.glasses.tool.ai.doubao.chat.fc

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.data.model.schedule.ScheduleInfo
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig
import com.jieli.ai.glasses.tool.ai.doubao.basic.AiKeys
import com.jieli.ai.glasses.tool.ai.doubao.chat.ChatPrompts
import com.jieli.ai.glasses.tool.ai.doubao.chat.ChatToolHandler
import com.jieli.ai.glasses.tool.ai.doubao.chat.ChatToolResult
import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.schedule.ScheduleTimeParser
import com.jieli.ai.glasses.tool.ai.doubao.chat.image.ImageUnderstanding
import com.jieli.ai.glasses.tool.ai.doubao.chat.image.OnImageUnderstandingCallback
import com.jieli.ai.glasses.tool.ai.doubao.chat.image.model.request.ImageInput
import com.jieli.ai.glasses.tool.ai.doubao.chat.image.model.request.ImageUnderstandingParam
import com.jieli.ai.glasses.tool.ai.doubao.chat.model.request.ThinkingConfig
import com.jieli.ai.glasses.tool.ai.doubao.chat.image.model.response.ImageUnderstandingResult
import com.jieli.ai.glasses.tool.ai.doubao.chat.search.WebSearch
import com.jieli.ai.glasses.tool.schedule.ScheduleManager
import com.jieli.ai.glasses.tool.schedule.ScheduleManagerFactory
import com.jieli.ai.glasses.tool.schedule.ScheduleOpResult
import com.jieli.ai.glasses.tool.schedule.ScheduleRepeat
import com.jieli.ai.glasses.util.PermissionUtil
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.command.av.AudioVideoCtrlCmd
import com.jieli.bluetooth.bean.device.voice.VolumeInfo
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.impl.rcsp.av.AudioVideoCtrlImpl
import com.jieli.bluetooth.interfaces.rcsp.av.OnRecordingStateCallback
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import java.util.Calendar
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * DefaultToolHandler - 默认工具执行分发骨架
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 与 [DefaultTools] 对应, 按 name 分发到各工具处理;
 *       设备控制类命令默认 isFinal=true 直接播报确认语 (省一轮 LLM);
 *       如需让 LLM 润色回复, 改为 isFinal=false 并返回 JSON 结果;
 *       失败统一用 ChatToolResult.failure(...) 返回 —— 失败话术同样**直接播报**(isFinal=true),
 *       所以它的 message 必须是能念出来的口语短句, 而不是内部错误描述
 *
 * 线程: [execute] 由 ChatLlm 的工作线程同步调用 (ChatClient 的 FC 阶段, 期间不允许打断),
 *       所以工具内部可以阻塞等待设备/云端 —— 但**必须**自带超时上限, 见 [PHOTO_CAPTURE_TIMEOUT_MS]。
 *       SDK 的轮次看门狗是在「用户说完话」时上弦的, 工具阻塞也在这段窗口里: 语音轮默认 30s,
 *       拍照识图这类慢路径由桥接实现 (AIChatManager) 在开始等图前动态放宽到 60s。
 *
 * 命令走向: 录像/音量下发给设备 (SDK 的实现类), 播放控制走**手机侧媒体键**(眼镜只是 A2DP sink,
 *       音乐在手机上放); 工具只做参数解析与话术。
 *       拿不到的信息(设备图片、设备会话号)由注入的 [ChatToolBridge] 提供。
 * 提示词: 取自 [ChatPrompts] —— 识图用视觉专用的系统提示词([ChatPrompts.VISION_SYSTEM_PROMPT]),
 *       缺省提问与图片理解轮共用一句([ChatPrompts.IMAGE_PROMPT]); 控制标签的约定三条链路同源。
 */
class DefaultToolHandler(
    private val device: BluetoothDevice,
    private val toolBridge: ChatToolBridge? = null
) : ChatToolHandler {

    companion object {
        private const val TAG = "DefaultToolHandler"

        /**
         * 拍照等待上限 (毫秒): 设备拍照 + 图片资源回传(蓝牙传文件) 的合计时间
         *
         * 图片是蓝牙传过来的, 大图传几十秒都有可能, 所以放得比语音轮宽得多。与之配套的是
         * [com.jieli.ai.glasses.tool.chat.AIChatManager.captureImage] 在下发拍照命令前把 SDK 的轮次
         * 看门狗动态放宽到 60s（[com.jieli.ai.glasses.tool.chat.AIChatManager.IMAGE_PATH_STALL_TIMEOUT_MS]）
         * —— 否则 SDK 仍按语音轮的 30s 计时, 会在图片还没传完时就把整轮掐掉。
         */
        private const val PHOTO_CAPTURE_TIMEOUT_MS = 40_000L

        /**
         * 联网搜索等待上限 (毫秒)
         *
         * 搜索本身是「再调一次大模型」, 见 [AIConfig.ARK_SEARCH_MODEL] 的耗时说明: 默认用的 mini
         * 约 8s, 留到 20s 已很宽松; 换更慢的搜索模型时这个值与 [SEARCH_TURN_TIMEOUT_MS] 要一起放大。
         */
        private const val SEARCH_TIMEOUT_MS = 20_000L

        /**
         * 联网搜索轮次的看门狗预算 (毫秒) —— 经桥接交给 SDK/设备
         *
         * 语音轮默认 30s: 搜索最长 20s, 再加上之前的 ASR/LLM 与之后的总结轮, 会顶到 30s 上,
         * 所以搜索前先把本轮预算放宽。
         */
        private const val SEARCH_TURN_TIMEOUT_MS = 40_000

        /**
         * 识图等待上限 (毫秒): 方舟多模态理解的响应时间
         *
         * 识图在图片到手之后进行, 此时 SDK 看门狗刚被重新上弦(图片路径预算 60s), 余量充足。
         */
        private const val IMAGE_UNDERSTAND_TIMEOUT_MS = 15_000L

        /**
         * 设备命令等待上限 (毫秒) —— 音量/播放/停止录像这类单条命令的回执
         *
         * 命令回执(0x2C/0x30)正常在几百毫秒内回来, 5s 已是宽松上限; 超时按失败处理, 直接播报失败话术。
         */
        private const val DEVICE_CMD_TIMEOUT_MS = 5_000L

        /**
         * 开始录像等待上限 (毫秒)
         *
         * 不能只看命令回执: [AudioVideoCtrlImpl.startRecodingVideo] 的 ACK 只代表命令送达, 「真的在录」
         * 要等设备回报录制状态(SDK 收到状态才回调 onStart)。SDK 自身在 ACK 后挂了 10s 超时
         * ([AudioVideoCtrlImpl.RECORDING_TIMEOUT]): 设备没回报就按启动失败收尾, 这里留出比它更长的余量,
         * 让 SDK 的超时先给出具体原因。
         */
        private const val RECORD_START_TIMEOUT_MS = 12_000L

        /**
         * 音量调整的默认幅度 (百分比): 模型没给 step 时用
         */
        private const val DEFAULT_VOLUME_STEP = 10

        /**
         * 设备未上报最大音量时的兜底档位 (与常见设备的音量档位上限一致)
         */
        private const val DEFAULT_MAX_VOLUME = 100

        /**
         * 音视频命令会话号的兜底取值范围 (与 SDK `AIChatImpl.takePhoto` 的随机兜底一致)
         */
        private const val AV_SESSION_ID_BOUND = 256

        /**
         * 播放控制的执行通道 (记入落库结果的 channel 字段, 便于复盘这轮走的哪条路)
         */
        private const val CHANNEL_PHONE_MEDIA = "phone_media"
        private const val CHANNEL_DEVICE_ID3 = "device_id3"

        /**
         * 派发媒体键后确认「按键生效了」的轮询参数
         *
         * 媒体键是 fire-and-forget, 派发成功≠生效(见 [awaitPlaybackEffect])。轮询要短: 它挡在 FC
         * 阶段里, 而这段窗口已经被 [DEVICE_CMD_TIMEOUT_MS] 一类的工具预算和 SDK 轮次看门狗共享。
         *
         * 窗口从 2×300ms 放宽到 3×500ms: 实测 2026-09-24 播放器恢复 A2DP 用了 600ms 以上,
         * 原窗口把"其实放起来了"误判成"没生效"(详见 [awaitPlaybackEffect])。
         */
        private const val PLAYBACK_CONFIRM_RETRY = 3
        private const val PLAYBACK_CONFIRM_INTERVAL_MS = 500L

        /**
         * 删除日程的**时间窗**半径 (毫秒)
         *
         * 用户说「取消明天8点的提醒」时, 模型这次给的时间与上次建日程时给的可能差几分钟(同一句话
         * 两次换算不一致, 或用户两次说法不同: 「8点」/「8点左右」)。窗口窄了会**漏删** —— 用户以为
         * 删了、提醒照响, 这是最糟的失败; 宽了会误删别的日程。±30 分钟是「同一次提醒」的合理邻域。
         */
        private const val DELETE_WINDOW_BEFORE_MS = 30 * 60 * 1000L
        private const val DELETE_WINDOW_AFTER_MS = 30 * 60 * 1000L

        /**
         * 用户只给了内容没给时间时的兜底搜索窗 (毫秒, 向后 90 天)
         *
         * 「把开会的提醒删了」是极常见的说法 —— 这时没有时间窗, 只能靠内容在未来 90 天里找。
         * **不往前找**: 已经响过的提醒留着不影响用户, 把窗口放进过去只会增加误删。
         */
        private const val DELETE_NO_TIME_WINDOW_MS = 90L * 24 * 60 * 60 * 1000

        /**
         * 模型只给了日期没给钟点时的默认钟点 (时)
         *
         * 「提醒我明天去医院」→ 模型可能只回 "2026-09-16"。设成 9 点而不是直接失败: 用户要的是
         * 「明天有人提醒我」, 不设反而更差。兜底的关键是**成功话术里必须把时间念出来** ——
         * 用户听到「明天上午9点提醒你去医院」能当场纠正。
         */
        private const val DEFAULT_SCHEDULE_HOUR = 9

        /**
         * 日程工具失败时落库的错误码
         */
        private const val ERROR_SCHEDULE_FAILED = "schedule_failed"

    }

    override fun execute(name: String, arguments: String): ChatToolResult {
        return when (name) {
            DefaultTools.NAME_TAKE_PHOTO -> handleTakePhoto(arguments)
            DefaultTools.NAME_WEB_SEARCH -> handleWebSearch(arguments)
            DefaultTools.NAME_START_RECORDING -> handleStartRecording()
            DefaultTools.NAME_STOP_RECORDING -> handleStopRecording()
            DefaultTools.NAME_START_AUDIO_RECORD -> handleStartAudioRecord()
            DefaultTools.NAME_ADJUST_VOLUME -> handleAdjustVolume(arguments)
            DefaultTools.NAME_CONTROL_PLAYBACK -> handleControlPlayback(arguments)
            DefaultTools.NAME_ADD_SCHEDULE -> handleAddSchedule(arguments)
            DefaultTools.NAME_DELETE_SCHEDULE -> handleDeleteSchedule(arguments)
            else -> ChatToolResult("{\"error\":\"unsupported tool: $name\"}")
        }
    }

    /* ---------------------------------------- *
     * 拍照识图
     * ---------------------------------------- */

    private fun handleTakePhoto(arguments: String): ChatToolResult {
        val args = parseArguments(arguments)
        val question = stringOrNull(args, "question")?.takeIf { it.isNotBlank() }
            ?: ChatPrompts.IMAGE_PROMPT
        val bridge = toolBridge
        if (bridge == null) {
            JL_Log.w(TAG, "handleTakePhoto", "no ChatToolBridge, give up.")
            return ChatToolResult.failure("photo_failed", "现在还不能拍照")
        }
        // 阻塞等图: 设备拍照 → 0x2C 上报图片资源 → SDK 读图 → 会话层把图交接回这里
        val captureAt = System.currentTimeMillis()
        val image = bridge.captureImage(PHOTO_CAPTURE_TIMEOUT_MS)
        if (image == null) {
            JL_Log.w(
                TAG, "handleTakePhoto",
                "capture failed in ${System.currentTimeMillis() - captureAt}ms."
            )
            return ChatToolResult.failure("photo_failed", "拍照失败了，没能拍到画面")
        }
        val understandAt = System.currentTimeMillis()
        val answer = understandImage(image, question)
        // 图片路径无论识图成败都要带上: 记录列表按它展示这张照片, 删会话/删记录也按它删文件 ——
        // 识图失败时若不带, 文件就成了没人引用的孤儿(只能等下次清理)
        if (answer.isNullOrBlank()) {
            JL_Log.w(TAG, "handleTakePhoto", "understand failed. path=${image.filePath}")
            return ChatToolResult.failure(
                "photo_failed", "这张图我没能认出来",
                buildImageFcResult(image.filePath, "", success = false)
            )
        }
        JL_Log.i(
            TAG, "handleTakePhoto",
            "done. capture=${understandAt - captureAt}ms, understand=${System.currentTimeMillis() - understandAt}ms, " +
                    "answerLen=${answer.length}, path=${image.filePath}"
        )
        // 识图答案即最终回答: 不再回填 LLM 润色, 省一轮往返(答案里已带 <KEEP>/<END> 标签)
        return ChatToolResult.successFinal(
            answer,
            fcResult = buildImageFcResult(image.filePath, answer, success = true)
        )
    }

    /* ---------------------------------------- *
     * 联网搜索
     * ---------------------------------------- */

    /**
     * 联网搜索（方舟联网内容插件）—— 天气、新闻等模型训练数据里没有的实时信息
     *
     * 模型自己是查不了实时信息的, 这条工具就是它唯一的出口; 搜索结果**回填给模型**再让它总结成
     * 口语短句（`success(...)` 即 isFinal=false）—— 搜索返回的是一整段文字, 直接播报又长又不像话。
     *
     * 耗时与看门狗: 搜索要再跑一次大模型（[AIConfig.ARK_SEARCH_MODEL]），秒级到十几秒。阻塞发生在
     * FC 阶段, 而这一轮的 SDK 看门狗是按语音轮的 30s 计时的 —— 所以动手前先经桥接把本轮预算放宽到
     * [SEARCH_TURN_TIMEOUT_MS], 否则会在搜索返回前被掐掉整轮。
     *
     * 未开通「联网内容插件」时方舟会直接报错, 这里按失败返回（如实播报"没能查到"），不会崩。
     */
    private fun handleWebSearch(arguments: String): ChatToolResult {
        val query = stringOrNull(parseArguments(arguments), "query")?.takeIf { it.isNotBlank() }
        if (query == null) {
            JL_Log.w(TAG, "handleWebSearch", "empty query.")
            return ChatToolResult.failure("search_failed", "没听清要查什么")
        }
        toolBridge?.extendTurnTimeout(SEARCH_TURN_TIMEOUT_MS)
        val startedAt = System.currentTimeMillis()
        val answer = WebSearch().search(query, SEARCH_TIMEOUT_MS)
        if (answer.isNullOrBlank()) {
            JL_Log.w(
                TAG, "handleWebSearch",
                "no answer. query=$query, cost=${System.currentTimeMillis() - startedAt}ms"
            )
            return ChatToolResult.failure("search_failed", "没能查到实时信息")
        }
        // 回填给模型总结(不直接播报): 顺带把耗时与原文长度记进落库结果, 便于复盘搜索这条链路的成本
        return ChatToolResult.success(
            buildResultData(
                "query" to query,
                "cost" to (System.currentTimeMillis() - startedAt).toInt(),
                "result" to answer
            )
        )
    }

    /* ---------------------------------------- *
     * 录像控制
     * ---------------------------------------- */

    private fun handleStartRecording(): ChatToolResult {
        val avCtrl = obtainAudioVideoCtrl()
            ?: return ChatToolResult.failure("record_failed", "设备还没连接")
        if (!avCtrl.isSupportRecordingVideo) {
            JL_Log.w(TAG, "handleStartRecording", "device does not support video recording.")
            return ChatToolResult.failure("record_failed", "这个设备不支持录像")
        }
        if (avCtrl.isVideoRecording) {
            // 已经在录: 幂等地按成功回, 不重复下发(再发会被 SDK 判「操作进行中」)
            JL_Log.i(TAG, "handleStartRecording", "already recording.")
            return ChatToolResult.successFinal(
                "已经在录像了",
                buildResultData("action" to "start_recording", "skipped" to "already_recording")
            )
        }
        val sessionID = currentAvSessionID()
        val startAt = System.currentTimeMillis()
        JL_Log.i(TAG, "handleStartRecording", "start video recording. sessionID=$sessionID")
        // 等设备回报「真的在录」: 命令 ACK 只代表送达, 由 SDK 的录制状态回调给结论
        val latch = CountDownLatch(1)
        var started = false
        var error: String? = null
        try {
            avCtrl.startRecodingVideo(sessionID, null, object : OnRecordingStateCallback {
                override fun onStart(op: Int, sessionID: Int, deviceNumber: Int?) {
                    started = true
                    latch.countDown()
                }

                override fun onProgress(op: Int, sessionID: Int, duration: Int) {
                    // 录像过程中的周期上报, 与本次「是否开始成功」无关
                }

                override fun onPause(op: Int, sessionID: Int, duration: Int) {
                }

                override fun onStop(op: Int, sessionID: Int, reason: Int) {
                    // 还没起来就停了(超时/设备异常): 按失败收尾
                    error = "stopped before start. reason=$reason"
                    latch.countDown()
                }

                override fun onError(op: Int, sessionID: Int, code: Int, message: String?) {
                    error = "code=${CommonUtil.formatInt(code)}, $message"
                    latch.countDown()
                }
            })
        } catch (t: Throwable) {
            JL_Log.w(TAG, "handleStartRecording", "startRecodingVideo throw. $t")
            return ChatToolResult.failure("record_failed", "没能开始录像")
        }
        var finished = false
        try {
            finished = latch.await(RECORD_START_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            // 会话拆除(ChatLlm.release → shutdownNow)会打断工具线程: 直接放弃本轮
            Thread.currentThread().interrupt()
        }
        if (!started) {
            JL_Log.w(
                TAG, "handleStartRecording",
                "not started. finished=$finished, error=$error, cost=${System.currentTimeMillis() - startAt}ms"
            )
            return ChatToolResult.failure("record_failed", "没能开始录像")
        }
        JL_Log.i(
            TAG, "handleStartRecording",
            "recording. cost=${System.currentTimeMillis() - startAt}ms"
        )
        return ChatToolResult.successFinal(
            "已开始录像",
            buildResultData("action" to "start_recording", "sessionID" to sessionID)
        )
    }

    private fun handleStopRecording(): ChatToolResult {
        val avCtrl = obtainAudioVideoCtrl()
            ?: return ChatToolResult.failure("record_failed", "设备还没连接")
        if (!avCtrl.isSupportRecordingVideo) {
            JL_Log.w(TAG, "handleStopRecording", "device does not support video recording.")
            return ChatToolResult.failure("record_failed", "这个设备不支持录像")
        }
        if (!avCtrl.isVideoRecording) {
            // 没在录: 幂等地当成功 —— 失败话术是直接播报的, 别让用户听到一句莫名其妙的失败提示
            JL_Log.i(TAG, "handleStopRecording", "not recording, ignore.")
            return ChatToolResult.successFinal(
                "当前没有在录像",
                buildResultData("action" to "stop_recording", "skipped" to "not_recording")
            )
        }
        // 会话号优先用 SDK 缓存的当前录制会话(可能是设备按键发起的), 拿不到再用当前 AI 会话号
        val sessionID = avCtrl.recordingState?.sessionID ?: currentAvSessionID()
        JL_Log.i(TAG, "handleStopRecording", "stop video recording. sessionID=$sessionID")
        val code = runDeviceCommand("stopRecordingVideo") { callback ->
            avCtrl.stopRecordingVideo(sessionID, AudioVideoCtrlCmd.REASON_STOP, callback)
        }
        if (code != ErrorCode.ERR_NONE) {
            return ChatToolResult.failure("record_failed", "没能停止录像")
        }
        return ChatToolResult.successFinal(
            "已停止录像",
            buildResultData("action" to "stop_recording", "sessionID" to sessionID)
        )
    }

    /* ---------------------------------------- *
     * 录音控制
     * ---------------------------------------- */

    /**
     * 开始录音（设备侧的录音文件功能）
     *
     * 与 [handleStartRecording] 的录像路径同构：命令 ACK 只代表送达，「真的在录」由设备的状态回调给结论，
     * 所以同样阻塞等 [OnRecordingStateCallback.onStart]。但两者是**设备侧两套独立能力**
     * （录像看 `VideoFunction`，录音看 `AudioFunction` 的录音文件位），能力位各判各的。
     *
     * 只做「开始」，没有配对的停止工具（见 [DefaultTools] 里那条工具的说明）。
     */
    private fun handleStartAudioRecord(): ChatToolResult {
        val avCtrl = obtainAudioVideoCtrl()
            ?: return ChatToolResult.failure("record_failed", "设备还没连接")
        if (!avCtrl.isSupportRecordingAudio) {
            JL_Log.w(TAG, "handleStartAudioRecord", "device does not support audio recording.")
            return ChatToolResult.failure("record_failed", "这个设备不支持录音")
        }
        if (avCtrl.isAudioRecording) {
            // 已经在录: 幂等地按成功回, 不重复下发(再发会被 SDK 判「操作进行中」)
            JL_Log.i(TAG, "handleStartAudioRecord", "already recording.")
            return ChatToolResult.successFinal(
                "已经在录音了",
                buildResultData("action" to "start_audio_record", "skipped" to "already_recording")
            )
        }
        val sessionID = currentAvSessionID()
        val startAt = System.currentTimeMillis()
        JL_Log.i(TAG, "handleStartAudioRecord", "start audio recording. sessionID=$sessionID")
        // 等设备回报「真的在录」: 命令 ACK 只代表送达, 由 SDK 的录制状态回调给结论
        val latch = CountDownLatch(1)
        var started = false
        var error: String? = null
        try {
            avCtrl.startRecordingAudio(sessionID, null, object : OnRecordingStateCallback {
                override fun onStart(op: Int, sessionID: Int, deviceNumber: Int?) {
                    started = true
                    latch.countDown()
                }

                override fun onProgress(op: Int, sessionID: Int, duration: Int) {
                    // 录音过程中的周期上报, 与本次「是否开始成功」无关
                }

                override fun onPause(op: Int, sessionID: Int, duration: Int) {
                }

                override fun onStop(op: Int, sessionID: Int, reason: Int) {
                    // 还没起来就停了(超时/设备异常): 按失败收尾
                    error = "stopped before start. reason=$reason"
                    latch.countDown()
                }

                override fun onError(op: Int, sessionID: Int, code: Int, message: String?) {
                    error = "code=${CommonUtil.formatInt(code)}, $message"
                    latch.countDown()
                }
            })
        } catch (t: Throwable) {
            JL_Log.w(TAG, "handleStartAudioRecord", "startRecordingAudio throw. $t")
            return ChatToolResult.failure("record_failed", "没能开始录音")
        }
        var finished = false
        try {
            finished = latch.await(RECORD_START_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            // 会话拆除(ChatLlm.release → shutdownNow)会打断工具线程: 直接放弃本轮
            Thread.currentThread().interrupt()
        }
        if (!started) {
            JL_Log.w(
                TAG, "handleStartAudioRecord",
                "not started. finished=$finished, error=$error, cost=${System.currentTimeMillis() - startAt}ms"
            )
            return ChatToolResult.failure("record_failed", "没能开始录音")
        }
        JL_Log.i(
            TAG, "handleStartAudioRecord",
            "recording. cost=${System.currentTimeMillis() - startAt}ms"
        )
        return ChatToolResult.successFinal(
            "已开始录音",
            buildResultData("action" to "start_audio_record", "sessionID" to sessionID)
        )
    }

    /* ---------------------------------------- *
     * 音量控制
     * ---------------------------------------- */

    private fun handleAdjustVolume(arguments: String): ChatToolResult {
        val args = parseArguments(arguments)
        val direction = stringOrNull(args, "direction")
        val increase = when (direction) {
            "increase" -> true
            "decrease" -> false
            else -> {
                JL_Log.w(TAG, "handleAdjustVolume", "invalid direction : $direction")
                return ChatToolResult.failure("volume_failed", "是要调大还是调小音量呢？")
            }
        }
        val step = (intOrNull(args, "step") ?: DEFAULT_VOLUME_STEP).coerceIn(1, 100)
        val controller = obtainController()
            ?: return ChatToolResult.failure("volume_failed", "设备还没连接")
        val deviceInfo = controller.getDeviceInfo(device)
        if (deviceInfo == null) {
            JL_Log.w(TAG, "handleAdjustVolume", "no device info.")
            return ChatToolResult.failure("volume_failed", "暂时读不到设备音量")
        }
        val maxVolume = deviceInfo.maxVol.takeIf { it > 0 } ?: DEFAULT_MAX_VOLUME
        // step 是百分比, 换算成音量档位: 至少 1 档, 否则设备档位多时「大声一点」会没有效果
        val delta = (maxVolume * step / 100).coerceAtLeast(1)
        // 多场景音量设备(音乐/通话分开): 只调媒体音量, 不动通话音量
        val multiVolume = controller.isSupportMultiVolume(device)
        val volumeInfo = deviceInfo.systemInfo?.volumeInfo
        val current = if (multiVolume) volumeInfo?.mediaVolume ?: deviceInfo.volume else deviceInfo.volume
        val target = (current + if (increase) delta else -delta).coerceIn(0, maxVolume)
        if (target == current) {
            return ChatToolResult.successFinal(
                if (increase) "音量已经是最大了" else "音量已经是最小了",
                buildResultData(
                    "action" to "adjust_volume", "direction" to if (increase) "increase" else "decrease",
                    "volume" to current, "maxVolume" to maxVolume, "skipped" to "limit_reached"
                )
            )
        }
        // 多场景音量设备只改媒体音量那一档: 其余字段(系统/通话音量)原样带回, 不能整体覆盖
        val code = if (multiVolume) {
            if (volumeInfo == null) {
                JL_Log.w(TAG, "handleAdjustVolume", "no multi volume info.")
                ErrorCode.SUB_ERR_NOT_FOUND_DATA
            } else {
                val targetInfo = VolumeInfo(
                    maxVolume, volumeInfo.volume, volumeInfo.isSupportVolumeSync,
                    true, target, volumeInfo.callVolume
                )
                runDeviceCommand("adjustMultiVolume") { callback ->
                    controller.adjustMultiVolume(device, targetInfo, callback)
                }
            }
        } else {
            runDeviceCommand("adjustVolume") { callback ->
                controller.adjustVolume(device, target, callback)
            }
        }
        if (code != ErrorCode.ERR_NONE) {
            val message = if (code == ErrorCode.SUB_ERR_OPERATION_TIMEOUT) {
                "设备没有响应"
            } else {
                "音量没能调整成功"
            }
            return ChatToolResult.failure("volume_failed", message)
        }
        JL_Log.i(
            TAG, "handleAdjustVolume",
            "volume adjusted. $current -> $target, max=$maxVolume, multi=$multiVolume"
        )
        return ChatToolResult.successFinal(
            if (increase) "音量已调大" else "音量已调小",
            buildResultData(
                "action" to "adjust_volume", "direction" to if (increase) "increase" else "decrease",
                "from" to current, "to" to target, "maxVolume" to maxVolume
            )
        )
    }

    /* ---------------------------------------- *
     * 播放控制
     * ---------------------------------------- */

    /**
     * 播放控制：**手机侧媒体键为主，设备侧 ID3 命令兜底**
     *
     * - 设备**已连接 A2DP + HFP**：说明手机的音乐正通过眼镜在放（眼镜就是用户面前的音箱），播放/暂停/
     *   切歌应该作用在**手机的播放器**上 —— 派发一次媒体键，等价于用户按了一下耳机上的按键；
     *   这条路不依赖设备侧的工作模式，随时可用。
     *   ⚠️ 但**不能用「播放/暂停切换」键**：工具契约里 `action` 是绝对的（`play`=播放/继续、
     *   `pause`=暂停），拿相对键去执行绝对动作，必须读准当前播放状态才能得到正确结果，而这条链路上
     *   读不准 —— 设备开麦会挂起 A2DP，`AudioManager.isMusicActive()` 随之失真。实测故障
     *   (2026-09-16)：设备开麦后音乐已被暂停，用户说「暂停播放」→ 切换键反而把音乐放了起来。
     *   用各自独立的 `KEYCODE_MEDIA_PLAY` / `KEYCODE_MEDIA_PAUSE` 后，状态彻底不参与决策。
     *   ⚠️ 媒体键是 **fire-and-forget**：派发成功只说明"按键丢出去了"，不说明有人接。手机上没有
     *   播放器可续播时按键会被静默丢弃，而派发本身不抛异常。但**没接住这件事探不出来** ——
     *   [awaitPlaybackEffect] 的读数只能正向用（变成期望值=生效），"没变"可能是播放器恢复 A2DP
     *   慢（实测 2026-09-24：600ms 窗口误判，音乐其实放起来了）。所以**派发成功即按成功回报**，
     *   确认结果只用来决定要不要补一次设备侧命令。
     * - **设备侧 ID3 命令**（`iD3Music*`）作兜底，三种情形会走它：
     *   ① 眼镜没在放本机音频（A2DP/HFP 没齐）—— 这时它就是主通道；
     *   ② 手机侧媒体键**压根没派发成功**（没 AudioManager / 抛异常）—— 这是真失败；
     *   ③ 手机侧媒体键派发出去了但**没确认到**（`phoneKeyUnconfirmed`）—— 只是存疑，不是失败。
     *   ②③ 里设备侧要是也失败，**只有 ② 会把结论改成失败**；③ 保持手机侧的成功口径，因为按键
     *   已经发出去了，没确认到并不能证伪它（2026-09-24 就是拿它误报成"没找到播放器"的）。
     *   它要过 SDK 的 `checkBluetoothInvalidEnvironment`（要求 `getWorkMode()` 是「蓝牙模式」），
     *   不满足会被判 `SUB_ERR_MODE_NOT_MATCH`；本机实测这台眼镜直接回 `Unsupported Feature`
     *   （`SUB_ERR_UNSUPPORTED_FUNCTION`）—— 所以回退基本是白试一趟，原因码记进日志。
     *   另注：设备侧只有 `iD3MusicPlayOrPause`（**切换**语义），`play`/`pause` 都映射到它，
     *   拿不准当前状态时它的结果可能相反 —— 这是回退通道的固有局限。
     *
     * 实际生效的通道记进落库结果（`fcResult.data.channel`），是否发生过回退记在 `fcResult.data.fallback`，
     * 复盘时能看出这一轮走的是哪条路、有没有回退。
     */
    private fun handleControlPlayback(arguments: String): ChatToolResult {
        val args = parseArguments(arguments)
        val action = stringOrNull(args, "action")
        // play/pause 用**各自的绝对键**, 不能用「播放/暂停切换」键:
        // 工具契约里 action 是绝对的(见 DefaultTools 的 schema: play=播放/继续, pause=暂停),
        // 而切换键是相对的 —— 拿它执行绝对动作时必须先知道当前状态才能得到正确结果。
        // 实测故障(2026-09-16): 设备开麦时音乐已被暂停, 用户说「暂停播放」→ 切换键反而把音乐放了起来。
        // 换成绝对键后状态彻底不参与决策, 那条路上读不准的状态也就不影响结果了。
        val keyCode = when (action) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> {
                JL_Log.w(TAG, "handleControlPlayback", "invalid action : $action")
                return ChatToolResult.failure("playback_failed", "是要播放、暂停，还是切歌呢？")
            }
        }
        var channel: String
        var code: Int
        var musicActive = false
        // 失败话术: 同一通道下的不同失败原因要分开说, 别一律"播放控制没能执行"(见各自的赋值处)
        var failMessage = "播放控制没能执行"
        // 手机侧媒体键**没派发成功**(没 AudioManager / 抛异常) —— 这才敢判定失败
        var phoneKeyFailed = false
        // 手机侧媒体键**派发出去了但没确认到** —— **不是失败**: 实测 2026-09-24 音乐确实放起来了,
        // 只是 `isMusicActive()` 在确认窗口内没跟上(设备刚收麦, A2DP 恢复要时间)。它只用来决定
        // "要不要再捅一下设备", 不改回报口径 —— 见 [awaitPlaybackEffect] 的说明。
        var phoneKeyUnconfirmed = false
        if (isDeviceAudioConnected()) {
            channel = CHANNEL_PHONE_MEDIA
            // 派发前先记一次, 但**不用它决定要不要派发**: 设备开麦把 A2DP 挂起时这一位会失真
            // (播放器逻辑上还在放, 但音乐流已不活跃), 拿它判「已经是暂停了」会漏掉真正该发的暂停。
            // 它只在派发**之后**当确认用的基线 —— 见 [awaitPlaybackEffect] 的说明。
            val wasActive = isMusicActive()
            musicActive = wasActive
            if (dispatchMediaKey(action, keyCode)) {
                // 只有 play/pause 有可判定的期望终态: 本来没音乐时 play 应让它变 true, 本来在放时
                // pause 应让它变 false。next/previous 切歌前后都可能维持原状态, 无从判定, 不确认。
                val expectActive = when (action) {
                    "play" -> true
                    "pause" -> false
                    else -> null
                }
                if (expectActive != null && (if (expectActive) !wasActive else wasActive)) {
                    phoneKeyUnconfirmed = !awaitPlaybackEffect(expectActive)
                }
                code = ErrorCode.ERR_NONE
            } else {
                phoneKeyFailed = true
                code = ErrorCode.SUB_ERR_OP_FAILED
            }
        } else {
            channel = CHANNEL_DEVICE_ID3
            code = controlPlaybackByDevice(action)
        }
        // 手机侧没派发成功 / 派发出去没确认到 → 让设备侧也发一次命令(见 KDoc 的说明)
        if (phoneKeyFailed || phoneKeyUnconfirmed) {
            JL_Log.w(
                TAG, "handleControlPlayback",
                "phone media key ${if (phoneKeyFailed) "failed" else "unconfirmed"}. " +
                        "fallback to device. action=$action"
            )
            channel = CHANNEL_DEVICE_ID3
            code = controlPlaybackByDevice(action)
            // 设备侧失败**不覆盖**手机侧的结果: 按键已经发出去了, 没确认到并不能证伪它
            // (实测 2026-09-24 就是这么误报的 —— 音乐放起来了却播"没找到播放器")。
            // 设备侧失败的原因照旧记进日志, 只是不改口径。
            if (phoneKeyUnconfirmed && code != ErrorCode.ERR_NONE) {
                JL_Log.w(
                    TAG, "handleControlPlayback",
                    "device fallback failed(${CommonUtil.formatInt(code)}), keep phone result."
                )
                channel = CHANNEL_PHONE_MEDIA
                code = ErrorCode.ERR_NONE
            }
        }
        if (code != ErrorCode.ERR_NONE) {
            if (code == ErrorCode.SUB_ERR_MODE_NOT_MATCH) {
                failMessage = "现在不是蓝牙音乐模式，我没法控制播放"
            }
            JL_Log.w(
                TAG, "handleControlPlayback",
                "failed. channel=$channel, code=${CommonUtil.formatInt(code)}, message=$failMessage"
            )
            return ChatToolResult.failure("playback_failed", failMessage)
        }
        val text = when (action) {
            "play" -> "已开始播放"
            "pause" -> "已暂停播放"
            "next" -> "已切到下一首"
            else -> "已切回上一首"
        }
        return ChatToolResult.successFinal(
            text,
            buildResultData(
                "action" to action,
                "channel" to channel,
                "musicActive" to musicActive,
                // 有没有走过设备侧兜底、以及手机侧按键是否只是"没确认到"(见各自的说明)
                "fallback" to (phoneKeyFailed || phoneKeyUnconfirmed),
                "phoneKeyFailed" to phoneKeyFailed,
                "phoneKeyUnconfirmed" to phoneKeyUnconfirmed
            )
        )
    }

    /**
     * 设备是否正通过本机播放音频（A2DP 与 HFP 都已连上）
     *
     * 两者都连上才走手机侧媒体键：设备是用户的蓝牙音频出口时，媒体键才等于「按耳机上的播放键」。
     */
    private fun isDeviceAudioConnected(): Boolean {
        val operation = obtainController()?.btOperation ?: return false
        val a2dp = operation.isConnectedByA2dp(device)
        val hfp = operation.isConnectedByHfp(device)
        val connected = a2dp == BluetoothProfile.STATE_CONNECTED && hfp == BluetoothProfile.STATE_CONNECTED
        JL_Log.d(
            TAG, "isDeviceAudioConnected",
            "a2dp=${CommonUtil.formatInt(a2dp)}, hfp=${CommonUtil.formatInt(hfp)}, connected=$connected"
        )
        return connected
    }

    /**
     * 手机当前是否有音乐在放（媒体流活跃）
     *
     * **不参与「要不要派发」的决策** —— 设备开麦把 A2DP 挂起时这一位会失真, 拿它判「已经是暂停了」
     * 会漏掉真正该发的暂停。它只做两件事: 记进落库结果供复盘; 以及当 [awaitPlaybackEffect] 的
     * 确认基线(只认「派发前 false → 派发后 true」这个正向变化, 见那里的说明)。
     */
    private fun isMusicActive(): Boolean {
        return try {
            val audioManager = GlassesApplication.application
                .getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audioManager?.isMusicActive() ?: false
        } catch (t: Throwable) {
            JL_Log.w(TAG, "isMusicActive", "failed. $t")
            false
        }
    }

    /**
     * 向系统派发一次媒体键（按下 + 抬起），作用在手机当前播放的音乐上
     *
     * 用 AudioManager 而不是自建 MediaSession: 本端只是「替用户按了一下耳机上的播放键」，
     * 不接管播放状态、也不需要知道手机上在放什么。
     *
     * 键值必须是**绝对键**（`MEDIA_PLAY` / `MEDIA_PAUSE`），不能用切换键 —— 原因见
     * [handleControlPlayback] 开头的说明。
     */
    private fun dispatchMediaKey(action: String?, keyCode: Int): Boolean {
        return try {
            val audioManager = GlassesApplication.application
                .getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (audioManager == null) {
                JL_Log.w(TAG, "dispatchMediaKey", "no AudioManager, give up.")
                return false
            }
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            JL_Log.i(TAG, "dispatchMediaKey", "dispatched. action=$action, keyCode=$keyCode")
            true
        } catch (t: Throwable) {
            JL_Log.w(TAG, "dispatchMediaKey", "dispatch failed. action=$action, $t")
            false
        }
    }

    /**
     * 派发媒体键后短轮询确认「这个按键生效了」
     *
     * `AudioManager.dispatchMediaKeyEvent` 是 **fire-and-forget** —— 系统只把按键投给当前
     * media button session, 手机上没有任何播放器处于「已暂停、可续播」状态时(没开过音乐 App /
     * 播放器进程已被杀 / 没有 active MediaSession), 这个按键**没有接收者、会被静默丢弃**, 而
     * dispatchMediaKeyEvent 照样不抛异常。
     *
     * **这个读数只能正向用**: 变成期望值 = 证明生效; 没变成期望值**不能证明没生效** ——
     * 实测 2026-09-24: 音乐确实放起来了, 只是播放器恢复 A2DP 用掉了 600ms 以上, 窗口内
     * `isMusicActive()` 还没跟上。所以调用方**只拿它决定"要不要再捅一下设备"**,
     * 绝不拿它给用户报失败(见 [handleControlPlayback] 的 `phoneKeyUnconfirmed`)。
     *
     * **调用方只在「派发前的读数足以支撑判断」时才调它**(见 [handleControlPlayback] 的 `canConfirm`
     * 门禁): 读不准的方向不下结论, 免得白白触发一次设备侧回退 —— 设备侧只有「切换」语义的
     * `iD3MusicPlayOrPause`, 状态猜反了会把正在放的音乐按停。
     *
     * @param expectActive 期望派发后的音乐活跃状态: `play` 期望 true, `pause` 期望 false
     * @return true 表示读数已经变成期望值
     */
    private fun awaitPlaybackEffect(expectActive: Boolean): Boolean {
        repeat(PLAYBACK_CONFIRM_RETRY) {
            if (isMusicActive() == expectActive) return true
            try {
                Thread.sleep(PLAYBACK_CONFIRM_INTERVAL_MS)
            } catch (e: InterruptedException) {
                //工具在 ChatLlm 工作线程上同步执行, 被中断(会话收尾)就到此为止, 不再补一次判定
                Thread.currentThread().interrupt()
                JL_Log.w(TAG, "awaitPlaybackEffect", "interrupted, give up confirming.")
                return false
            }
        }
        return isMusicActive() == expectActive
    }

    /**
     * 设备侧 ID3 播放控制（兜底通道，见 [handleControlPlayback]）
     *
     * @return 结果码, [ErrorCode.ERR_NONE] 表示成功
     */
    private fun controlPlaybackByDevice(action: String?): Int {
        val controller = obtainController() ?: return ErrorCode.SUB_ERR_REMOTE_DEVICE_DISCONNECT
        return when (action) {
            "play", "pause" -> runDeviceCommand("iD3MusicPlayOrPause") { callback ->
                controller.iD3MusicPlayOrPause(device, callback)
            }

            "next" -> runDeviceCommand("iD3MusicPlayNext") { callback ->
                controller.iD3MusicPlayNext(device, callback)
            }

            "previous" -> runDeviceCommand("iD3MusicPlayPrev") { callback ->
                controller.iD3MusicPlayPrev(device, callback)
            }

            else -> ErrorCode.SUB_ERR_PARAMETER
        }
    }

    /* ---------------------------------------- *
     * 日程提醒 (存取走 ScheduleManager, 当前实现是手机系统日历 —— 失败话术也是照手机侧写的)
     * ---------------------------------------- */

    /**
     * 新增日程提醒
     *
     * 时间的主路径是**模型给的绝对时间**(见 [DefaultTools] 里 add_schedule.time 的描述), 这里再用
     * [ScheduleTimeParser] 兜一层自然语言 —— 实测模型偶尔仍会回「明天早上8点」。
     *
     * **只检查权限、不申请**: 本方法跑在 AI 会话线程, 用户戴眼镜说话时手机可能整个在后台, 后台拉起
     * 系统权限弹窗会被系统直接拦掉; 申请入口在 GlassesFragment(前台时预先要)。
     */
    private fun handleAddSchedule(arguments: String): ChatToolResult {
        val args = parseArguments(arguments)
        val event = stringOrNull(args, "event")?.trim().orEmpty()
        val timeText = stringOrNull(args, "time")?.trim().orEmpty()
        var repeat = normalizeRepeat(stringOrNull(args, "repeat"))
        // 失败也把**模型给的原始参数**落库: 播报给用户的只有一句「没听清是什么时候」, 没有原文就
        // 分不清该改 schema、改解析器还是该改话术 —— 复盘全靠它
        fun failed(message: String, vararg extra: Pair<String, Any?>): ChatToolResult =
            ChatToolResult.failure(
                ERROR_SCHEDULE_FAILED,
                message,
                buildScheduleFcResult(
                    false, DefaultTools.NAME_ADD_SCHEDULE,
                    listOf("event" to event, "timeText" to timeText, "repeat" to repeat) + extra
                )
            )
        if (event.isEmpty()) {
            // 「什么」会被 ChatClient 的追问关键词兜底命中 → 重开麦等用户补充, 不必重新唤醒
            return failed("没听清要提醒你什么")
        }
        val context = obtainAppContext() ?: return failed("手机日历现在用不了")
        if (!PermissionUtil.hasCalendarPermission(context)) {
            JL_Log.w(TAG, "handleAddSchedule", "calendar permission not granted, ask for it.")
            // 报信给 App 侧去申请(见 ChatToolBridge.notifyCalendarPermissionNeeded): 本方法跑在
            // 会话线程、手机还可能整个在后台, 弹窗只能由有前台界面的那一侧拉。这里**不等授权**,
            // 直接回话术 —— 用户授没授权是秒级也可能永远不来的事
            toolBridge?.notifyCalendarPermissionNeeded()
            return failed("还没给我日历权限，在手机上给我开一下就能用了")
        }
        val now = System.currentTimeMillis()
        val parsed = ScheduleTimeParser.parse(timeText, now)
        if (parsed == null) {
            JL_Log.w(TAG, "handleAddSchedule", "cannot parse time : $timeText")
            return failed("没听清是什么时候")
        }
        // 模型没给 repeat 时, 用文本里看出来的重复意图兜底(「每天8点」这种说法常被模型漏掉)
        if (repeat == DefaultTools.REPEAT_NONE && parsed.repeatHint != null) {
            repeat = parsed.repeatHint
        }
        // 重复日程**允许起点在过去**: 下午说「每天8点」时今天8点已过, 但 RRULE 会自然推出未来的
        // 实例、提醒照常响 —— 这时报「时间已经过去了」反而把用户的正常需求挡掉了
        if (repeat == DefaultTools.REPEAT_NONE && parsed.timeMillis <= now) {
            JL_Log.w(TAG, "handleAddSchedule", "time is in the past : $timeText")
            return failed("这个时间已经过去了")
        }
        // 只给了日期没给钟点 → 按默认钟点补, 见 [DEFAULT_SCHEDULE_HOUR]
        val startMillis = if (parsed.hasTimeOfDay) {
            parsed.timeMillis
        } else {
            withHour(parsed.timeMillis, DEFAULT_SCHEDULE_HOUR)
        }
        // 走到实现那一层的只有日程本身: 序号由实现分配, 类型当前只有一种, 写进去的一定是开启的
        // (见 ScheduleManager.addSchedule)
        val schedule = ScheduleInfo(
            id = ScheduleManager.NO_ID,
            type = ScheduleManager.TYPE_NORMAL,
            name = event,
            dateTime = startMillis,
            repeat = toRepeatValue(repeat),
            isEnable = true
        )
        val startedAt = System.currentTimeMillis()
        return when (val result = ScheduleManagerFactory.create().addSchedule(schedule)) {
            is ScheduleOpResult.Added -> {
                val spoken = ScheduleTimeParser.toSpoken(startMillis, true, repeat)
                JL_Log.i(
                    TAG, "handleAddSchedule",
                    "done in ${System.currentTimeMillis() - startedAt}ms. id=${result.id}, " +
                            "store=${result.store}, " +
                            "start=${ScheduleTimeParser.format(startMillis)}, repeat=$repeat"
                )
                // 成功话术**带上解析后的时间**: 用户当场核对是这条链路唯一的质量关 —— 解析错了
                // (「明天」算成后天、「8点」算成20点)只有他能发现
                ChatToolResult.successFinal(
                    "好的，$spoken 提醒你$event",
                    fcResult = buildScheduleFcResult(
                        true, DefaultTools.NAME_ADD_SCHEDULE,
                        listOf(
                            "event" to event,
                            "timeText" to timeText,
                            "time" to ScheduleTimeParser.format(startMillis),
                            "epochMillis" to startMillis,
                            "repeat" to repeat,
                            "hasTimeOfDay" to parsed.hasTimeOfDay,
                            "id" to result.id,
                            "store" to result.store
                        )
                    )
                )
            }

            ScheduleOpResult.NoPermission ->
                failed("还没给我日历权限，在手机上给我开一下就能用了")

            ScheduleOpResult.NoStore ->
                failed("手机上没找到能用的日历")

            // Failed(以及不该出现在新增路径上的 Deleted)统一按写入失败播报
            else -> failed("提醒没加上，待会儿再试一次")
        }
    }

    /**
     * 删除日程提醒
     *
     * 时间窗分三档([windowStart], [windowEnd]), 见各自的取值说明; 命中多条**全部删除**。
     */
    private fun handleDeleteSchedule(arguments: String): ChatToolResult {
        val args = parseArguments(arguments)
        val event = stringOrNull(args, "event")?.trim().orEmpty()
        val timeText = stringOrNull(args, "time")?.trim().orEmpty()
        fun failed(message: String, vararg extra: Pair<String, Any?>): ChatToolResult =
            ChatToolResult.failure(
                ERROR_SCHEDULE_FAILED,
                message,
                buildScheduleFcResult(
                    false, DefaultTools.NAME_DELETE_SCHEDULE,
                    listOf("event" to event, "timeText" to timeText) + extra
                )
            )
        if (event.isEmpty() && timeText.isEmpty()) {
            // 「哪一」会被 ChatClient 的追问关键词兜底命中 → 本轮结束后重开麦, 用户接着说不必重新唤醒
            return failed("要取消哪一个提醒呢")
        }
        val context = obtainAppContext() ?: return failed("手机日历现在用不了")
        if (!PermissionUtil.hasCalendarPermission(context)) {
            JL_Log.w(TAG, "handleDeleteSchedule", "calendar permission not granted, ask for it.")
            toolBridge?.notifyCalendarPermissionNeeded()
            return failed("还没给我日历权限，在手机上给我开一下就能用了")
        }
        val now = System.currentTimeMillis()
        val parsed = if (timeText.isEmpty()) null else ScheduleTimeParser.parse(timeText, now)
        if (timeText.isNotEmpty() && parsed == null) {
            JL_Log.w(TAG, "handleDeleteSchedule", "cannot parse time : $timeText")
            return failed("没听清是什么时候")
        }
        // 时间窗三档: 给了钟点 → 前后各留 [DELETE_WINDOW_BEFORE_MS] 的邻域(容模型两次换算的差);
        // 只给了日期 → 整天; 没给时间 → 靠内容在往后 [DELETE_NO_TIME_WINDOW_MS] 里找。
        // 整天窗口用 Calendar 推算次日零点再减 1 毫秒, 而不是 dayStart + 86400000: 跨夏令时那天
        // 会差一小时, 窗口就漏掉当天最后一小时。
        val windowStart: Long
        val windowEnd: Long
        when {
            parsed == null -> {
                windowStart = now
                windowEnd = now + DELETE_NO_TIME_WINDOW_MS
            }

            parsed.hasTimeOfDay -> {
                windowStart = parsed.timeMillis - DELETE_WINDOW_BEFORE_MS
                windowEnd = parsed.timeMillis + DELETE_WINDOW_AFTER_MS
            }

            else -> {
                windowStart = parsed.timeMillis
                windowEnd = startOfNextDay(parsed.timeMillis) - 1
            }
        }
        val startedAt = System.currentTimeMillis()
        return when (val result = ScheduleManagerFactory.create()
            .deleteSchedules(windowStart, windowEnd, event)) {
            is ScheduleOpResult.Deleted -> {
                JL_Log.i(
                    TAG, "handleDeleteSchedule",
                    "done in ${System.currentTimeMillis() - startedAt}ms. window=[$windowStart, $windowEnd], " +
                            "deleted=${result.count}, recurring=${result.recurringCount}, " +
                            "titles=${result.titles}, event=$event"
                )
                val fcResult = buildScheduleFcResult(
                    result.count > 0, DefaultTools.NAME_DELETE_SCHEDULE,
                    listOf(
                        "event" to event,
                        "timeText" to timeText,
                        "windowStart" to windowStart,
                        "windowEnd" to windowEnd,
                        "deleted" to result.count,
                        "recurring" to result.recurringCount,
                        "titles" to result.titles.joinToString("|"),
                        "stores" to result.stores.joinToString("|")
                    )
                )
                if (result.count == 0) {
                    // 删 0 条**不是出错**: 落成 success=false 会让复盘把「用户说错了 / 本来就没有」
                    // 统计成「日历坏了」, 而用户听到的也只是一句「没有找到这个提醒」
                    ChatToolResult.successFinal("没有找到这个提醒", fcResult = fcResult)
                } else {
                    val spoken = parsed?.let {
                        ScheduleTimeParser.toSpoken(it.timeMillis, it.hasTimeOfDay, null)
                    }
                    val message = when {
                        // 只删掉一条且知道时间 → 念出时间让用户核对
                        result.count == 1 && spoken != null -> "好的，已经把${spoken}的提醒删掉了"
                        result.count == 1 -> "好的，提醒已经删掉了"
                        // 多条一起删: 念时间反而像是在说只删了一条, 直接报条数更诚实
                        else -> "好的，删掉了${result.count}条提醒"
                    }
                    ChatToolResult.successFinal(message, fcResult = fcResult)
                }
            }

            ScheduleOpResult.NoPermission ->
                failed("还没给我日历权限，在手机上给我开一下就能用了")

            ScheduleOpResult.NoStore ->
                failed("手机上没找到能用的日历")

            else -> failed("提醒没能删掉，待会儿再试一次")
        }
    }

    /**
     * 工具 schema 的 repeat 字面量 → [ScheduleInfo.repeat] 的编码
     *
     * 两套取值刻意不共用(一个是模型协议、一个是日程的落地编码, 见 [ScheduleRepeat]): 翻译只此一处。
     * 认不出来的取值按**不重复**处理 —— 模型回了没见过的字, 宁可按只响一次落地: 用户当场就能发现
     * 「它只提醒了一次」, 而猜错重复方式(比如猜成每周)会让他在几周里被反复打扰。
     */
    private fun toRepeatValue(repeat: String?): Int = when (repeat) {
        DefaultTools.REPEAT_HOURLY -> ScheduleRepeat.HOURLY
        DefaultTools.REPEAT_DAILY -> ScheduleRepeat.DAILY
        DefaultTools.REPEAT_WEEKLY -> ScheduleRepeat.WEEKLY
        DefaultTools.REPEAT_MONTHLY -> ScheduleRepeat.MONTHLY
        DefaultTools.REPEAT_WEEKDAY -> ScheduleRepeat.WEEKDAY
        else -> ScheduleRepeat.NONE
    }

    /* ---------------------------------------- *
     * 工具方法
     * ---------------------------------------- */

    /**
     * 同步执行一次设备命令: 阻塞当前(工具)线程直到 SDK 回调结果, 最长 [DEVICE_CMD_TIMEOUT_MS]
     *
     * 工具接口 ([ChatToolHandler.execute]) 是同步的, 而设备命令的结果走回调 —— 与识图一样用
     * CountDownLatch 桥接。命令可能**同步**回调 (设备不支持/未连接时 SDK 在调用栈里直接 onError):
     * latch 记的是「还剩几次放行」, 已归零时 `await` 立即返回, 不会空等到超时。
     *
     * @param method 命令名 (仅日志用)
     * @param command 下发命令, 把 [OnRcspActionCallback] 交给 SDK
     * @return 结果码: [ErrorCode.ERR_NONE] 表示成功, 其余是设备/SDK 的失败码(超时为
     *         [ErrorCode.SUB_ERR_OPERATION_TIMEOUT]) —— 调用方据此给不同的话术
     */
    private fun runDeviceCommand(
        method: String,
        command: (OnRcspActionCallback<Boolean>) -> Unit
    ): Int {
        val latch = CountDownLatch(1)
        var code = ErrorCode.SUB_ERR_OP_FAILED
        var message: String? = null
        val callback = object : OnRcspActionCallback<Boolean> {
            override fun onSuccess(device: BluetoothDevice?, message: Boolean?) {
                code = ErrorCode.ERR_NONE
                latch.countDown()
            }

            override fun onError(device: BluetoothDevice?, error: BaseError?) {
                // 进了 onError 就是失败: BaseError 的 subCode 缺省为 0(= ERR_NONE), 直接采用会把失败
                // 判成成功(调用方还会照成功话术播报"已停止录像/音量已调大")。0 要退回 code, 再兜不住才用通用码。
                code = error?.subCode?.takeIf { it != ErrorCode.ERR_NONE }
                    ?: error?.code?.takeIf { it != ErrorCode.ERR_NONE }
                    ?: ErrorCode.SUB_ERR_OP_FAILED
                message = error?.message
                latch.countDown()
            }
        }
        try {
            command(callback)
        } catch (t: Throwable) {
            JL_Log.w(TAG, method, "command throw. $t")
            return ErrorCode.SUB_ERR_OP_FAILED
        }
        var finished = false
        try {
            finished = latch.await(DEVICE_CMD_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            // 会话拆除(ChatLlm.release → shutdownNow)会打断工具线程: 直接放弃本轮
            Thread.currentThread().interrupt()
        }
        if (!finished) {
            code = ErrorCode.SUB_ERR_OPERATION_TIMEOUT
        }
        if (code != ErrorCode.ERR_NONE) {
            JL_Log.w(
                TAG, method,
                "failed. finished=$finished, code=${CommonUtil.formatInt(code)}, message=$message"
            )
        }
        return code
    }

    /**
     * 取音视频能力实现 (拿不到设备/控制器时返回 null)
     *
     * 用 SDK 的单例 (与相机功能共用同一个实例), 不持有、不销毁 —— 生命周期由设备连接侧管理。
     *
     * **不在这里判能力**: 录像与录音是设备侧两套独立的功能位(录像看 `VideoFunction`, 录音看
     * `AudioFunction` 的录音文件位), 由各自的工具按自己那条位判定 —— 早先这里统一按录像能力卡,
     * 录音工具会被它误挡在门外。
     */
    private fun obtainAudioVideoCtrl(): AudioVideoCtrlImpl? {
        val controller = obtainController() ?: return null
        return AudioVideoCtrlImpl.getInstance(controller.rcspOp, device)
    }

    private fun obtainController(): RCSPController? {
        val controller = RCSPController.getInstance()
        if (controller == null) {
            JL_Log.w(TAG, "obtainController", "RCSPController is not initialized.")
        }
        return controller
    }

    /**
     * 音视频命令要带的会话号
     *
     * 优先用当前 AI 对话的设备会话号 (设备下发 [com.jieli.bluetooth.bean.ai.AIChatConfig.sessionID] 时告知),
     * 没建立会话时取一个随机值兜底 —— 与 SDK `AIChatImpl.takePhoto` 一致: 0x2C 的会话号只要与设备回报的
     * 一致即可, 设备会回显我们下发的那一个。
     */
    private fun currentAvSessionID(): Int {
        val sessionID = toolBridge?.getSessionID() ?: 0
        return if (sessionID > 0) sessionID else Random.nextInt(AV_SESSION_ID_BOUND)
    }

    /**
     * 同步调用图片理解 (阻塞当前工具线程, 最长 [IMAGE_UNDERSTAND_TIMEOUT_MS])
     *
     * [ImageUnderstanding] 是异步引擎, 而工具接口 ([ChatToolHandler.execute]) 是同步的,
     * 所以用 CountDownLatch 把回调桥接成阻塞等待 —— 与 ChatClient 合成 TTS 是同一手法。
     *
     * @param image 待理解的图片 (设备拍照回传)
     * @param question 用户想通过这张照片了解什么 (作为识图提示词)
     * @return 识图答案; 失败/超时/被打断返回 null
     */
    private fun understandImage(image: ImageInput, question: String): String? {
        val param = ImageUnderstandingParam(
            apiKey = AiKeys.ark(),
            // 与设备自主拍照那条路同源: 识图固定用快模型 + 关思考(设备端只等 30s, 见 AIConfig.ARK_IMAGE_MODEL)
            model = AIConfig.ARK_IMAGE_MODEL,
            images = listOf(image),
            prompt = question,
            systemPrompt = ChatPrompts.VISION_SYSTEM_PROMPT,
            thinking = ThinkingConfig.DISABLED
        )
        val startedAt = System.currentTimeMillis()
        val latch = CountDownLatch(1)
        val engine = ImageUnderstanding()
        var answer: String? = null
        try {
            engine.start(param, object : OnImageUnderstandingCallback {
                override fun onStart() {}

                override fun onResult(result: ImageUnderstandingResult): Boolean {
                    answer = result.content
                    // 本路径没有图片理解轮那样的会话可保持: 追问与否由 ChatClient 按答案末尾的
                    // 控制标签判定(见 ChatPrompts.VISION_SYSTEM_PROMPT), 引擎不解释这个返回值
                    return false
                }

                override fun onStop(code: Int, message: String?, keepConversation: Boolean) {
                    if (code != ErrorCode.ERR_NONE) {
                        JL_Log.w(
                            TAG, "understandImage",
                            "code=${CommonUtil.formatInt(code)}, $message"
                        )
                    }
                    latch.countDown()
                }
            })
        } catch (t: Throwable) {
            // 引擎同步抛异常(参数/状态异常)时不会有任何回调: 直接失败, 别让 latch 白等到超时
            JL_Log.w(TAG, "understandImage", "start engine failed. $t")
            return null
        }
        var finished = false
        try {
            finished = latch.await(IMAGE_UNDERSTAND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            // 会话拆除 (ChatLlm.release → shutdownNow) 会打断工具线程: 直接放弃本轮
            Thread.currentThread().interrupt()
        }
        if (!finished) {
            // 超时/被打断: 主动收掉引擎(停请求 + 关线程池), 不安置在后台继续占着连接
            JL_Log.w(
                TAG, "understandImage",
                "give up after ${System.currentTimeMillis() - startedAt}ms."
            )
            engine.stop()
            return null
        }
        return answer
    }

    /**
     * 工具线程拿 Context 的唯一入口
     *
     * 不经 [ChatToolBridge] 传 Context: 桥接接口的定位是「设备/会话信息」(设备图片、会话号),
     * 日历是**手机侧**能力, 与会话无关 —— 塞进去只会让 AIChatManager 的接口继续膨胀, 而它对
     * 日历一无所知。
     *
     * GlassesApplication.application 是 lateinit: 工具执行时它早已初始化(要建 AI 会话,
     * Application.onCreate 必然跑过), 但包一层 try 兜住单元测试与极端时序 —— 拿到 null 只是回
     * 一句失败话术, 比抛 UninitializedPropertyAccessException 崩掉整轮好。
     */
    private fun obtainAppContext(): Context? = try {
        GlassesApplication.application
    } catch (t: Throwable) {
        JL_Log.w(TAG, "obtainAppContext", "application is not initialized. $t")
        null
    }

    /**
     * 取某天指定的钟点 (年月日保留, 时分秒来自入参)
     */
    private fun withHour(millis: Long, hour: Int): Long =
        Calendar.getInstance().apply {
            timeInMillis = millis
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    /**
     * 次日 00:00
     *
     * 用 Calendar 推而不是「加 86400000 毫秒」: 跨夏令时那天会差一小时, 用来开「整天」窗口时
     * 会把当天最后一小时漏在窗口外。
     */
    private fun startOfNextDay(millis: Long): Long =
        Calendar.getInstance().apply {
            timeInMillis = millis
            add(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    /**
     * `repeat` 取值归一化: 未知值/空按不重复处理, 并记日志
     *
     * 字面量与 schema 的 enum 不一致时(schema 改了 enum 却忘了改常量), 靠这条日志能立刻发现 ——
     * 否则模型回的未知值会被静默当成「不重复」, 用户听到「好的」但提醒只响一次。
     */
    private fun normalizeRepeat(raw: String?): String {
        val value = raw?.trim()?.lowercase().orEmpty()
        return when (value) {
            DefaultTools.REPEAT_NONE, "" -> DefaultTools.REPEAT_NONE
            DefaultTools.REPEAT_DAILY, DefaultTools.REPEAT_WEEKLY,
            DefaultTools.REPEAT_MONTHLY, DefaultTools.REPEAT_WEEKDAY -> value

            else -> {
                JL_Log.w(TAG, "normalizeRepeat", "unknown repeat value : $raw")
                DefaultTools.REPEAT_NONE
            }
        }
    }

    /**
     * 构建日程工具的落库结果
     *
     * 与 [buildResultData] 的区别: 恒带 `success` 与 `action` —— 复盘时一眼看出「这次调用成没成、
     * 是加还是删」, 而单看播报话术是分不出来的(「好的，明天上午8点提醒你开会」与
     * 「没有找到这个提醒」都可能是成功)。
     */
    private fun buildScheduleFcResult(
        success: Boolean,
        action: String,
        pairs: List<Pair<String, Any?>>
    ): String = buildFlatJson(listOf("success" to success, "action" to action) + pairs)

    /**
     * 平铺的 JSON 对象 (供 [buildResultData] 与 [buildScheduleFcResult] 共用)
     */
    private fun buildFlatJson(pairs: List<Pair<String, Any?>>): String {
        return JsonObject().apply {
            pairs.forEach { (key, value) ->
                when (value) {
                    null -> add(key, JsonNull.INSTANCE)
                    is String -> addProperty(key, value)
                    is Int -> addProperty(key, value)
                    // Long 单独一支: 毫秒时间戳超出 Int 范围, 落到下面的 else 会被 toString 成
                    // **字符串**, 复盘时没法按数值排序比较(epochMillis 存在的意义就是能直接与
                    // 日志/其它记录对齐)
                    is Long -> addProperty(key, value)
                    is Boolean -> addProperty(key, value)
                    else -> addProperty(key, value.toString())
                }
            }
        }.toString()
    }

    /**
     * 构建工具结果的数据体 (落库到 `fcResult.data`, 见 [ChatToolResult.successFinal])
     *
     * 只支持 String/Int/Long/Boolean 三类平铺字段 —— 设备控制类工具的结果本就简单(做了什么、对象是谁),
     * 记下来是为了复盘时能看出「这一轮到底调了什么、参数是什么」。
     */
    private fun buildResultData(vararg pairs: Pair<String, Any?>): String = buildFlatJson(pairs.toList())

    /**
     * 构建拍照识图的落库结果 JSON
     *
     * `imagePath` 必须放在**根**上: 记录列表按它展示图片, 删会话/删记录时也按它删文件
     * (见 AIChatRecordItem / ChatRepository)。`success` 与 [ChatToolResult.failure] 的格式对齐,
     * 便于复盘时判断这张图有没有认出来 —— 识图失败也带 imagePath, 图片仍进记录、不会变成孤儿文件。
     */
    private fun buildImageFcResult(imagePath: String?, imageResult: String, success: Boolean): String {
        return JsonObject().apply {
            addProperty("success", success)
            addProperty("imagePath", imagePath.orEmpty())
            addProperty("imageResult", imageResult)
        }.toString()
    }

    private fun parseArguments(arguments: String): JsonObject {
        val json = arguments.ifBlank { "{}" }
        return try {
            JsonParser.parseString(json).asJsonObject
        } catch (e: Exception) {
            JsonObject()
        }
    }

    private fun stringOrNull(obj: JsonObject, key: String): String? {
        val element = obj.get(key) ?: return null
        return if (element.isJsonPrimitive) element.asString else null
    }

    private fun intOrNull(obj: JsonObject, key: String): Int? {
        val element = obj.get(key) ?: return null
        return if (element.isJsonPrimitive) element.asInt else null
    }
}
