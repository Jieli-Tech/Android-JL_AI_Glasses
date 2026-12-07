package com.jieli.ai.glasses.tool.translate.codec

import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.lib.audio.v2.JLAudioV2Codec
import com.jieli.lib.audio.v2.callback.OnStateCallback
import com.jieli.lib.audio.v2.callback.OnStreamStateCallback
import com.jieli.lib.audio.v2.constant.ErrorCode
import com.jieli.lib.audio.v2.model.CodecParam

/**
 * JLAV2Codec
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: JLA_V2音频编解码
 */
class JLAV2Codec : AudioCodec() {

    companion object {
        private const val TAG = "JLAV2Codec"

        /** 通话翻译的JLA_v2参数 */
        private val CODEC_PARAM = CodecParam()
            .setSampleRate(16000L).setBitRate(16000L).setFrameLenIdx(11)

        /**
         * PCM文件编码成JLA_V2文件
         *
         * @param pcmFilePath PCM文件路径
         * @param jlaFilePath JLA_v2文件路径
         * @param callback 状态回调
         */
        fun encodeFile(pcmFilePath: String, jlaFilePath: String, callback: OnStateCallback?) {
            try {
                val encoder = JLAudioV2Codec()
                encoder.encodeFile(pcmFilePath, jlaFilePath, CODEC_PARAM, object : OnStateCallback {
                    override fun onStart() { callback?.onStart() }
                    override fun onStop(s: String) {
                        encoder.release()
                        callback?.onStop(s)
                    }
                    override fun onError(code: Int, msg: String) {
                        encoder.release()
                        callback?.onError(code, msg)
                    }
                })
            } catch (e: RuntimeException) {
                JL_Log.w(TAG, "encodeFile", "RuntimeException: ${e.message}")
                callback?.onError(ErrorCode.ERR_NOT_INIT, ErrorCode.printErrorCode(ErrorCode.ERR_NOT_INIT))
            }
        }
    }

    /**
     * JLA_v2解码器
     */
    private var decoder: JLAudioV2Codec? = null

    /**
     * JLA_v2流式编码器 (与解码器实例分离, 互不影响)
     */
    private var encoder: JLAudioV2Codec? = null

    override val audioType: Int = Constants.AUDIO_TYPE_JLA_V2
    override val isWorking: Boolean get() = decoder?.isDecoding == true

    override fun startDecodeStream(callback: OnAudioStreamCallback) {
        startDecodeStream(CODEC_PARAM, callback)
    }

    override fun startDecodeStream(option: Any?, callback: OnAudioStreamCallback) {
        val param = (option as? CodecParam) ?: CODEC_PARAM
        if (decoder == null) {
            try {
                decoder = JLAudioV2Codec()
            } catch (e: RuntimeException) {
                callback.onError(audioType, ErrorCode.ERR_NOT_INIT,
                    "Failed to init jla_v2 manager. $e")
                return
            }
        }
        decoder!!.startDecodeStream(param, object : OnStreamStateCallback {
            override fun onStreamData(bytes: ByteArray) {
                callback.onStream(audioType, Constants.AUDIO_TYPE_PCM, bytes)
            }
            override fun onStart() { callback.onStart(audioType) }
            override fun onStop(s: String) { callback.onStop(audioType, s) }
            override fun onError(code: Int, msg: String) {
                if (code == ErrorCode.ERR_SDK_RELEASE) {
                    callback.onStop(audioType, "")
                    return
                }
                callback.onError(audioType, code, msg)
            }
        })
    }

    override fun writeAudioData(audioData: AudioData): Boolean {
        if (!isWorking || audioData.type != audioType) return false
        lastAudioData = audioData
        val rawData = audioData.audioData
        decoder?.writeDecodeData(rawData)
        return true
    }

    // ---- Streaming Encode ----

    override fun startEncodeStream(callback: OnEncodeStreamCallback) {
        startEncodeStream(CODEC_PARAM, callback)
    }

    override fun startEncodeStream(option: Any?, callback: OnEncodeStreamCallback) {
        val param = (option as? CodecParam) ?: CODEC_PARAM
        if (encoder == null) {
            try {
                encoder = JLAudioV2Codec()
            } catch (e: RuntimeException) {
                callback.onError(audioType, ErrorCode.ERR_NOT_INIT,
                    "Failed to init jla_v2 encoder. $e")
                return
            }
        }
        encoder!!.startEncodeStream(param, object : OnStreamStateCallback {
            override fun onStreamData(bytes: ByteArray) {
                callback.onEncodeStream(audioType, bytes)
            }

            override fun onStart() {
                callback.onStart(audioType)
            }

            override fun onStop(s: String) {
                callback.onStop(audioType, s)
            }

            override fun onError(code: Int, msg: String) {
                if (code == ErrorCode.ERR_SDK_RELEASE) {
                    callback.onStop(audioType, "")
                    return
                }
                callback.onError(audioType, code, msg)
            }
        })
    }

    override fun writePcmData(data: ByteArray): Boolean {
        val enc = encoder ?: return false
        if (data.isEmpty() || !enc.isEncoding) return false
        enc.writeEncodeData(data)
        return true
    }

    override fun stopEncodeStream(): Boolean {
        val enc = encoder ?: return false
        if (!enc.isEncoding) return false
        enc.stopEncodeStream()
        return true
    }

    override fun stopDecodeStream(): Boolean {
        if (!isWorking) return false
        decoder?.stopDecodeStream()
        return true
    }

    override fun release() {
        stopDecodeStream()
        decoder?.release()
        decoder = null
        stopEncodeStream()
        encoder?.release()
        encoder = null
    }
}
