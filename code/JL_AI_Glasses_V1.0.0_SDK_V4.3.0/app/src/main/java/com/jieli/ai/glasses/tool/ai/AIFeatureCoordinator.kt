package com.jieli.ai.glasses.tool.ai

import android.bluetooth.BluetoothDevice
import com.jieli.ai.glasses.data.model.chat.ChatSession
import com.jieli.ai.glasses.tool.chat.AIChatManager
import com.jieli.bluetooth.bean.command.ai.AIOperationCmd
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.JL_Log
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * AIFeatureCoordinator
 *
 * AI 对话与 AI 翻译两种设备工作模式的互斥枢纽。
 *
 * 设备同一时刻只认一种模式：AI 对话会话进行期间（含 TTS 播报、拾音），固件会以
 * `RESULT_DEVICE_IS_BUSY` 拒绝翻译的 `setMode`。这两个功能原先互不感知 —— AI 对话没有主动
 * 退出的入口，翻译页也不知道设备已经被 AI 会话占用。本类集中维护「AI 会话是否活跃」，
 * 向翻译侧提供两个能力：
 *
 * - [awaitAIChatIdle]：进入翻译前先结束 AI 会话，并等它**真正结束**（等设备回 STATE_IDLE，
 *   而不是等 EXIT 命令的 ACK —— ACK 只代表命令被接受，设备可能还在播 TTS）；
 * - [aiChatSessionStarts]：设备拉起 AI 会话时广播事件，翻译页据此静默退出。
 *
 * 只保存设备与会话号，不持有 Context/Activity/Fragment/ViewModel；事件由 [AIChatManager]
 * 在 SDK 回调（已是主线程）中上报。
 */
object AIFeatureCoordinator {

    private const val TAG = "AIFeatureCoordinator"

    /**
     * 等 AI 会话结束的上限
     *
     * SDK 自己等设备回 STATE_IDLE 有 5s 兜底（`EXIT_IDLE_TIMEOUT_MS`），这里再留命令往返与
     * 主线程分发的余量。超过这个时间仍没结束就不要再往设备发翻译 setMode（必然 busy）。
     */
    private const val AI_EXIT_TIMEOUT_MS = 8_000L

    private val _aiChatSessionActive = MutableStateFlow(false)

    /**
     * 是否存在活跃的 AI 对话会话（会话级；不是单轮）
     */
    val aiChatSessionActive = _aiChatSessionActive.asStateFlow()

    private val _aiChatSessionStarts = MutableSharedFlow<AIChatSessionStartEvent>(
        extraBufferCapacity = 1
    )

    /**
     * 新 AI 会话开始事件
     *
     * **非粘性**：后来订阅的翻译页不会被「打开页面时已经存在」的 AI 会话误判为“刚刚开始”；
     * 那种情况由 [awaitAIChatIdle] 在进入翻译前处理。
     */
    val aiChatSessionStarts: SharedFlow<AIChatSessionStartEvent> =
        _aiChatSessionStarts.asSharedFlow()

    private var activeDevice: BluetoothDevice? = null
    private var activeSessionId: Int = ChatSession.INVALID_SESSION_ID
    private var exitRequestedSessionId: Int = ChatSession.INVALID_SESSION_ID

    fun isAIChatSessionActive(): Boolean = _aiChatSessionActive.value

    /**
     * 请求结束 AI 会话（只发 EXIT，不等待设备回 IDLE）
     *
     * 幂等：同一会话只发一次。发送前与 [AIChatManager] 对账 —— 管理器不存在或已无活跃会话时
     * 复位本地状态，避免漏收会话结束事件把翻译侧永久卡在等待上。
     */
    fun requestExitAIChat(reason: Int = AIOperationCmd.REASON_NORMAL) {
        val manager = AIChatManager.peekInstance()
        if (manager == null || !manager.isSessionActive()) {
            if (_aiChatSessionActive.value) {
                JL_Log.w(TAG, "requestExitAIChat", "no active manager session, reset state.")
                reset()
            }
            return
        }
        val sessionId = if (activeSessionId != ChatSession.INVALID_SESSION_ID) {
            activeSessionId
        } else {
            manager.getSessionID()
        }
        if (sessionId != ChatSession.INVALID_SESSION_ID && exitRequestedSessionId == sessionId) {
            JL_Log.d(TAG, "requestExitAIChat", "exit already requested. sessionId=$sessionId")
            return
        }
        if (sessionId != ChatSession.INVALID_SESSION_ID) {
            exitRequestedSessionId = sessionId
        }
        JL_Log.i(
            TAG,
            "requestExitAIChat",
            "sessionId=$sessionId, reason=${AIOperationCmd.printReason(reason)}"
        )
        manager.requestExitSession(reason)
    }

    /**
     * 等 AI 会话真正结束
     *
     * @param timeoutMs 等待上限
     * @return true 已结束或本来就没有会话；false 超时
     */
    suspend fun awaitAIChatIdle(timeoutMs: Long = AI_EXIT_TIMEOUT_MS): Boolean {
        if (!_aiChatSessionActive.value) return true
        requestExitAIChat()
        if (!_aiChatSessionActive.value) return true
        val idle = withTimeoutOrNull(timeoutMs) {
            _aiChatSessionActive.first { !it }
        }
        if (idle == null) {
            JL_Log.w(TAG, "awaitAIChatIdle", "wait ai chat idle timeout. timeoutMs=$timeoutMs")
        }
        return idle != null
    }

    /**
     * AI 会话开始（由 [AIChatManager.onChatSessionStart] 上报）
     */
    fun onAIChatSessionStarted(device: BluetoothDevice, sessionId: Int) {
        activeDevice = device
        activeSessionId = sessionId
        exitRequestedSessionId = ChatSession.INVALID_SESSION_ID
        _aiChatSessionActive.value = true
        JL_Log.i(TAG, "onAIChatSessionStarted", "device : $device, sessionId=$sessionId")
        _aiChatSessionStarts.tryEmit(AIChatSessionStartEvent(device, sessionId))
    }

    /**
     * AI 会话结束（由 [AIChatManager.onChatSessionEnd] 上报）
     */
    fun onAIChatSessionEnded(device: BluetoothDevice?, reason: Int) {
        if (device != null && activeDevice != null
            && !BluetoothUtil.deviceEquals(device, activeDevice)
        ) {
            JL_Log.d(TAG, "onAIChatSessionEnded", "ignore other device. device=$device")
            return
        }
        JL_Log.i(TAG, "onAIChatSessionEnded", "reason : ${AIOperationCmd.printReason(reason)}")
        reset()
    }

    /**
     * AI 对话管理器释放（断线/退出登录）；兜底清理，防止漏收会话结束事件
     */
    fun onAIChatManagerReleased(device: BluetoothDevice?) {
        if (device != null && activeDevice != null
            && !BluetoothUtil.deviceEquals(device, activeDevice)
        ) {
            return
        }
        JL_Log.i(TAG, "onAIChatManagerReleased", "device : $device")
        reset()
    }

    private fun reset() {
        activeDevice = null
        activeSessionId = ChatSession.INVALID_SESSION_ID
        exitRequestedSessionId = ChatSession.INVALID_SESSION_ID
        _aiChatSessionActive.value = false
    }

    /**
     * AI 会话开始事件
     *
     * @param device    设备
     * @param sessionId 设备会话号
     */
    data class AIChatSessionStartEvent(val device: BluetoothDevice, val sessionId: Int)
}
