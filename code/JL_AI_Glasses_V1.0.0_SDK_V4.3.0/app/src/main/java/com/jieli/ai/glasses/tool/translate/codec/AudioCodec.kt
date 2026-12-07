package com.jieli.ai.glasses.tool.translate.codec

import com.jieli.bluetooth.annotation.AudioType
import com.jieli.bluetooth.bean.translation.AudioData

/**
 * AudioCodec
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 音频编解码抽象基类 — 解码(音频数据→PCM) + 流式编码(PCM→音频数据)
 */
abstract class AudioCodec {

    /**
     * 上一包音频数据
     */
    var lastAudioData: AudioData? = null
        protected set

    /**
     * 音频类型
     */
    @AudioType
    abstract val audioType: Int

    abstract val isWorking: Boolean

    abstract fun startDecodeStream(callback: OnAudioStreamCallback)
    abstract fun startDecodeStream(option: Any?, callback: OnAudioStreamCallback)
    abstract fun writeAudioData(audioData: AudioData): Boolean
    abstract fun stopDecodeStream(): Boolean

    /**
     * 开启流式编码 (PCM 分片 → 编码字节回调)
     *
     * @param callback 编码流回调
     */
    abstract fun startEncodeStream(callback: OnEncodeStreamCallback)

    /**
     * 开启流式编码 (带编码参数)
     *
     * @param option 编码参数 (如 OpusOption/CodecParam, 可为 null 使用默认值)
     * @param callback 编码流回调
     */
    abstract fun startEncodeStream(option: Any?, callback: OnEncodeStreamCallback)

    /**
     * 写入 PCM 分片进行编码
     *
     * @param data PCM 数据 (16k/mono/16bit)
     * @return 是否成功接收
     */
    abstract fun writePcmData(data: ByteArray): Boolean

    /**
     * 结束流式编码 (刷新最后帧并回调 [OnEncodeStreamCallback.onStop])
     */
    abstract fun stopEncodeStream(): Boolean

    abstract fun release()

    interface OnAudioStreamCallback {
        fun onStart(@AudioType type: Int)
        fun onStop(@AudioType type: Int, result: String)
        fun onError(@AudioType type: Int, code: Int, message: String)
        fun onStream(@AudioType srcType: Int, @AudioType audioType: Int, data: ByteArray)
    }

    /**
     * 流式编码回调
     */
    interface OnEncodeStreamCallback {
        fun onStart(@AudioType type: Int)
        fun onEncodeStream(@AudioType type: Int, data: ByteArray)
        fun onStop(@AudioType type: Int, result: String)
        fun onError(@AudioType type: Int, code: Int, message: String)
    }
}
