package com.jieli.ai.glasses.tool.ai.doubao.chat.llm

import com.jieli.ai.glasses.tool.ai.doubao.chat.llm.model.response.ChatLlmResult

/**
 * OnChatLlmCallback - 大模型对话结果回调
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 回调运行在工作线程, 如需更新 UI 请切换到主线程
 */
interface OnChatLlmCallback {
    /**
     * 请求开始
     */
    fun onStart()

    /**
     * 文本流式增量 (仅 stream=true 时回调)
     *
     * @param text 文本增量
     */
    fun onDelta(text: String)

    /**
     * 完整结果 (文本与工具调用)
     *
     * @param result 完整结果
     */
    fun onFinish(result: ChatLlmResult)

    /**
     * 请求结束
     *
     * @param code 结果码, ErrorCode.ERR_NONE 表示成功
     * @param message 描述信息
     */
    fun onStop(code: Int, message: String?)
}
