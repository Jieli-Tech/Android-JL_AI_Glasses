package com.jieli.ai.glasses.tool.ai.doubao.recognition;

/**
 * OnStreamRecognitionResultCallback
 *
 * @author ZhangHuanMing
 * @desc 流式语音识别结果回调
 * @since 2026/8/12
 */
public interface OnStreamRecognitionResultCallback {

    /**
     * WebSocket 连接成功，即将开始发送音频
     */
    void onConnected();

    /**
     * 收到增量识别结果
     *
     * @param text      当前识别文本（非最终）
     * @param isFinal   是否为最终结果
     * @param sequence  包序号
     * @param rawJson   原始 JSON 响应（可用于解析 utterances 等详细信息）
     */
    void onRecognitionResult(String text, boolean isFinal, int sequence, String rawJson);

    /**
     * 识别出错
     *
     * @param code    错误码
     * @param message 错误信息
     */
    void onError(int code, String message);

    /**
     * 识别结束
     *
     * @param code    结束码（0 为成功）
     * @param message 结束信息
     */
    void onStop(int code, String message);
}
