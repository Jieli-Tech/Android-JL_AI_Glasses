package com.jieli.ai.glasses.tool.ai.doubao.chat.image

import com.jieli.ai.glasses.tool.ai.doubao.chat.image.model.response.ImageUnderstandingResult

/**
 * OnImageUnderstandingCallback - 图片理解结果回调
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 回调运行在工作线程, 如需更新 UI 请切换到主线程
 */
interface OnImageUnderstandingCallback {
    /**
     * 请求开始
     */
    fun onStart()

    /**
     * 图片理解结果
     *
     * @param result 图片理解结果
     * @return boolean 本轮结束后是否保持会话（等用户继续追问），由引擎透传到 [onStop] 的
     *                 keepConversation 参数。由调用方判定（如 ChatClient 按应答末尾的控制标签），
     *                 引擎不解释其含义。
     */
    fun onResult(result: ImageUnderstandingResult): Boolean

    /**
     * 请求结束
     *
     * @param code 结果码, ErrorCode.ERR_NONE 表示成功
     * @param message 描述信息
     * @param keepConversation 本轮结束后是否保持会话 —— 取 [onResult] 的返回值；
     *                         未走到 [onResult]（失败/取消）时为 false
     */
    fun onStop(code: Int, message: String?, keepConversation: Boolean)
}
