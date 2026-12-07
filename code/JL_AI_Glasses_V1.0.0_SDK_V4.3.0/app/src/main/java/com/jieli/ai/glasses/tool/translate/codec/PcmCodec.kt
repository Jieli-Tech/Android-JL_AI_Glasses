package com.jieli.ai.glasses.tool.translate.codec

import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.ErrorCode

/**
 * PcmCodec
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: PCM直通编解码
 */
class PcmCodec : AudioCodec() {

    /**
     * 音频流回调
     */
    private var callback: OnAudioStreamCallback? = null

    /**
     * 流式编码回调
     */
    private var encodeCallback: OnEncodeStreamCallback? = null

    /**
     * 是否工作中
     */
    private var working: Boolean = false

    /**
     * 是否编码中
     */
    private var encoding: Boolean = false

    override val audioType: Int = Constants.AUDIO_TYPE_PCM
    override val isWorking: Boolean get() = working

    override fun startDecodeStream(callback: OnAudioStreamCallback) {
        startDecodeStream(null, callback)
    }

    override fun startDecodeStream(option: Any?, callback: OnAudioStreamCallback) {
        if (isWorking) {
            val code = ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS
            callback.onError(audioType, code, ErrorCode.code2Msg(code))
            return
        }
        this.callback = callback
        working = true
        callback.onStart(audioType)
    }

    override fun writeAudioData(audioData: AudioData): Boolean {
        if (!isWorking || audioData.type != audioType) return false
        lastAudioData = audioData
        callback?.onStream(audioType, Constants.AUDIO_TYPE_PCM, audioData.audioData)
        return true
    }

    // ---- Streaming Encode (PCM 直通, 不做真编码) ----

    override fun startEncodeStream(callback: OnEncodeStreamCallback) {
        startEncodeStream(null, callback)
    }

    override fun startEncodeStream(option: Any?, callback: OnEncodeStreamCallback) {
        if (encoding) {
            val code = ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS
            callback.onError(audioType, code, ErrorCode.code2Msg(code))
            return
        }
        this.encodeCallback = callback
        encoding = true
        callback.onStart(audioType)
    }

    override fun writePcmData(data: ByteArray): Boolean {
        if (!encoding) return false
        encodeCallback?.onEncodeStream(audioType, data)
        return true
    }

    override fun stopEncodeStream(): Boolean {
        if (!encoding) return false
        encoding = false
        val cb = encodeCallback
        encodeCallback = null
        cb?.onStop(audioType, "Success")
        return true
    }

    override fun stopDecodeStream(): Boolean {
        if (!isWorking) return false
        working = false
        val cb = callback
        callback = null
        cb?.onStop(audioType, "Success")
        return true
    }

    override fun release() {
        stopDecodeStream()
        stopEncodeStream()
    }
}
