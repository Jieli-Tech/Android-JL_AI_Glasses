package com.jieli.ai.glasses.tool.ai.doubao.basic

import com.jieli.bluetooth.utils.CHexConver
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * WebSocketClient
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: OkHttp WebSocket客户端封装 — 包装监听器, 追踪连接状态, 透传所有事件
 */
class WebSocketClient {

    companion object {
        private const val TAG = "WebSocketClient"
    }

    /**
     * WebSocket对象
     */
    private var webSocket: WebSocket? = null

    /**
     * 是否连接上服务器
     */
    @Volatile private var isConnected: Boolean = false

    fun isConnected(): Boolean = isConnected

    fun start(request: Request, listener: WebSocketListener): WebSocket? {
        webSocket?.let {
            JL_Log.d(TAG, "start", "Close the last WebSocket connection.")
        }
        stop()
        val ws = AIConfig.httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                JL_Log.w(TAG, "onClosed", "code: ${CommonUtil.formatInt(code)}, reason: $reason")
                isConnected = false // 连接已关闭
                listener.onClosed(webSocket, code, reason)
                // 必须在回调之后清空: 上层还要用 isCurrentSocket 判断本次连接已物理断开,
                // 提前清空会让收尾逻辑失效, 只能等关闭看门狗超时; 回调期间可能已 start 新连接, 只在仍是本连接时清空
                if (webSocket == this@WebSocketClient.webSocket) {
                    this@WebSocketClient.webSocket = null
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                JL_Log.i(TAG, "onClosing", "code: ${CommonUtil.formatInt(code)}, reason: $reason")
                webSocket.close(code, reason)
                listener.onClosing(webSocket, code, reason)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                JL_Log.w(TAG, "onFailure", "throwable: ${t.message}")
                isConnected = false
                listener.onFailure(webSocket, t, response)
                // 同 onClosed: 先回调再清空, 保证上层能识别当前连接
                if (webSocket == this@WebSocketClient.webSocket) {
                    this@WebSocketClient.webSocket = null
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                JL_Log.d(TAG, "onMessage", "<<< text: $text")
                listener.onMessage(webSocket, text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                JL_Log.d(TAG, "onMessage", "<<< data: [${CHexConver.byte2HexStr(bytes.toByteArray())}]")
                listener.onMessage(webSocket, bytes)
            }

            override fun onOpen(webSocket: WebSocket, response: Response) {
                JL_Log.i(TAG, "onOpen", "response: $response")
                isConnected = true
                listener.onOpen(webSocket, response)
            }
        })
        webSocket = ws
        return ws
    }

    fun stop() {
        webSocket?.let {
            JL_Log.i(TAG, "stop", "User Stop")
            it.close(1000, "User Stop")
        }
        isConnected = false
        webSocket = null
    }

    /**
     * 指定的 WebSocket 是否为当前连接
     */
    fun isCurrentSocket(ws: WebSocket?): Boolean = ws != null && ws === webSocket

    /**
     * 仅关闭指定会话的连接 (合成结束/会话收尾用)。
     *
     * 通过持有本会话创建的 WebSocket 引用关闭, 避免在快速连续 start() 时误关下一会话的新连接
     * (若该引用已不是当前连接, 说明已被新一轮 [start] 替换, 该旧连接当时已由 [start] 内部 [stop] 关闭,
     * 此处再 close 由 OkHttp 幂等兜底)。与 [stop] 的区别: [stop] 关闭的是"当前"连接, 可能与后续连接竞态。
     */
    fun stopSocket(ws: WebSocket?) {
        if (ws == null) return
        if (webSocket === ws) {
            isConnected = false
            webSocket = null
        }
        try {
            ws.close(1000, "User Stop")
        } catch (_: Exception) {
        }
    }

    fun sendMessage(message: String): Boolean {
        if (!isConnected || webSocket == null || message.isEmpty()) return false
        val ret = webSocket!!.send(message)
        JL_Log.d(TAG, "sendMessage", ">>> $ret, message: $message")
        return ret
    }

    fun sendData(data: ByteString): Boolean {
        if (!isConnected || webSocket == null) return false
        val ret = webSocket!!.send(data)
        JL_Log.d(TAG, "sendData", ">>> $ret, data: [${CHexConver.byte2HexStr(data.toByteArray())}]")
        return ret
    }
}
