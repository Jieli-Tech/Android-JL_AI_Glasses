package com.jieli.ai.glasses.tool.ai.doubao.recognition;

import com.jieli.ai.glasses.tool.ai.doubao.recognition.model.response.RecognitionQueryResponse;

/**
 * OnRecognitionResultCallback
 *
 * @author ZhangHuanMing
 * @desc 录音文件识别结果回调
 * @since 2026/8/12
 */
public interface OnRecognitionResultCallback {

    /**
     * 开始识别（提交任务时回调）
     */
    void onStart();

    /**
     * 识别进度更新（轮询中回调）
     *
     * @param progress 当前轮询次数
     */
    void onProgress(int progress);

    /**
     * 识别结果回调
     *
     * @param response 识别结果
     */
    void onRecognitionResult(RecognitionQueryResponse response);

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
     * @param code    结束码（成功为0）
     * @param message 结束信息
     */
    void onStop(int code, String message);
}
