package com.jieli.ai.glasses.tool.translate.player

/**
 * OnMusicStateCallback
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/10 15:44
 * note: 音乐状态回调
 */
interface OnMusicStateCallback {

    /**
     * 回调播放开始
     *
     * @param url      唯一标识
     * @param duration 播放时长
     */
    fun onStart(url: String, duration: Int)

    /**
     * 回调播放进度
     *
     * @param url      唯一标识
     * @param position 进度
     */
    fun onProgress(url: String, position: Int)

    /**
     * 回调播放结束
     *
     * @param url 唯一标识
     */
    fun onCompletion(url: String)

    /**
     * 回调播放异常
     *
     * @param url     唯一标识
     * @param code    错误码
     * @param message 异常描述
     */
    fun onError(url: String, code: Int, message: String)
}