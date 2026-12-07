package com.jieli.ai.glasses.tool.ai.doubao.tts

import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.bean.translation.TranslationResult

/**
 * OnTtsResultCallback
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: TTS结果回调
 */
interface OnTtsResultCallback {
    /**
     * 回调合成语音开始
     */
    fun onStart()

    /**
     * 回调流式TTS音频包 (边合成边编码, 逐包上抛, 用于下发设备)
     *
     * @param result 翻译结果
     * @param audioData 编码后的音频数据包 (末包也走此回调, 不再通过 [onStop] 携带整块数据)
     */
    fun onAudioData(result: TranslationResult, audioData: AudioData) {}

    /**
     * 回调合成语音结束
     *
     * @param result 翻译结果
     * @param filePaths 输出文件路径
     *
     *
     * String[0] --- 翻译文本WAV文件路径
     *
     *
     * String[1] --- 原始文本WAV文件路径
     */
    fun onStop(result: TranslationResult, filePaths: Array<String>?)

    /**
     * 回调合成语音失败
     *
     * @param result  翻译结果
     * @param code 错误码
     * @param message 错误描述
     */
    fun onError(result: TranslationResult, code: Int, message: String)
}
