package com.jieli.ai.glasses.tool.translate.codec

import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.jl_audio_decode.callback.OnDecodeStreamCallback
import com.jieli.jl_audio_decode.callback.OnStateCallback
import com.jieli.jl_audio_decode.callback.OnEncodeStreamCallback as JlEncodeStreamCallback
import com.jieli.jl_audio_decode.constant.ErrorCode
import com.jieli.jl_audio_decode.exceptions.OpusException
import com.jieli.jl_audio_decode.opus.OpusManager
import com.jieli.jl_audio_decode.opus.model.OpusOption

/**
 * OpusCodec
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: OPUS音频编解码
 */
class OpusCodec : AudioCodec() {

    companion object {
        private const val TAG = "OpusCodec"

        /**
         * 编码PCM文件为OPUS文件
         *
         * @param pcmFilePath  PCM文件路径
         * @param opusFilePath OPUS文件路径
         * @param callback 状态回调
         */
        fun encodeFile(pcmFilePath: String, opusFilePath: String, callback: OnStateCallback?) {
            try {
                val encoder = OpusManager()
                encoder.encodeFile(pcmFilePath, opusFilePath, object : OnStateCallback {
                    override fun onStart() {
                        callback?.onStart()
                    }

                    override fun onComplete(s: String) {
                        encoder.release()
                        callback?.onComplete(s)
                    }

                    override fun onError(code: Int, msg: String) {
                        encoder.release()
                        callback?.onError(code, msg)
                    }
                })
            } catch (e: OpusException) {
                JL_Log.w(TAG, "encodeFile", "OpusException: ${e.message}")
                callback?.onError(
                    ErrorCode.ERR_NONE_INIT,
                    ErrorCode.getErrorMsg(ErrorCode.ERR_NONE_INIT)
                )
            }
        }

        /**
         * 解码OPUS文件为PCM文件
         * @param opusFilePath OPUS文件路径
         * @param pcmFilePath  PCM文件路径
         * @param callback 状态回调
         */
        fun decodeFile(
            opusFilePath: String,
            pcmFilePath: String,
            option: OpusOption,
            callback: OnStateCallback?
        ) {
            try {
                val encoder = OpusManager()
                encoder.decodeFile(opusFilePath, pcmFilePath, option, object : OnStateCallback {
                    override fun onStart() {
                        callback?.onStart()
                    }

                    override fun onComplete(s: String) {
                        encoder.release()
                        callback?.onComplete(s)
                    }

                    override fun onError(code: Int, msg: String) {
                        encoder.release()
                        callback?.onError(code, msg)
                    }
                })
            } catch (e: OpusException) {
                JL_Log.w(TAG, "encodeFile", "OpusException: ${e.message}")
                callback?.onError(
                    ErrorCode.ERR_NONE_INIT,
                    ErrorCode.getErrorMsg(ErrorCode.ERR_NONE_INIT)
                )
            }
        }
    }

    /**
     * OPUS解码器
     *
     * volatile: 字段本身只在 [decodeLock] 内改写, 但 [isWorking] 是公开属性、可能被锁外读到,
     * 用 volatile 保证「已经置空」这件事对其它线程立即可见。
     */
    @Volatile
    private var decoder: OpusManager? = null

    /**
     * 解码侧互斥锁
     *
     * [writeAudioData] 由 SDK 的 api 线程逐包调用, 而 [resetDecodeStream] 在会话轮次切换时由主线程调用
     * —— 两者会并发操作同一个 native 解码器, 必须串起来 (native 句柄并发读写是 use-after-free)。
     *
     * 只保护解码侧: 编码侧 ([encoder]) 有自己的生命周期 (经 AIChatManager 的 encodeExecutor 串行), 互不影响。
     */
    private val decodeLock = Any()

    /**
     * OPUS流式编码器 (与解码器实例分离, 互不影响)
     */
    private var encoder: OpusManager? = null

    override val audioType: Int = Constants.AUDIO_TYPE_OPUS
    override val isWorking: Boolean get() = decoder?.isDecodeStream == true

    override fun startDecodeStream(callback: OnAudioStreamCallback) {
        startDecodeStream(OpusOption(), callback)
    }

    override fun startDecodeStream(option: Any?, callback: OnAudioStreamCallback) {
        val opusOption = (option as? OpusOption) ?: OpusOption()
        synchronized(decodeLock) {
            if (decoder == null) {
                try {
                    decoder = OpusManager()
                } catch (e: OpusException) {
                    callback.onError(
                        audioType, ErrorCode.ERR_NONE_INIT,
                        "Failed to init opus manager.\nmessage: ${e.message}"
                    )
                    return
                }
            }
            decoder?.startDecodeStream(opusOption, object : OnDecodeStreamCallback {
                override fun onDecodeStream(bytes: ByteArray) {
                    callback.onStream(audioType, Constants.AUDIO_TYPE_PCM, bytes)
                }

                override fun onStart() {
                    callback.onStart(audioType)
                }

                override fun onComplete(s: String) {
                    callback.onStop(audioType, s)
                }

                override fun onError(code: Int, msg: String) {
                    callback.onError(audioType, code, msg)
                }
            })
        }
    }

    /**
     * 重置解码器流 (丢弃当前解码状态, 从零开始解下一轮)
     *
     * 为什么需要: 设备端的 OPUS **编码器每轮录音都重建** (一轮 = 一段独立的编码流)。App 侧若沿用
     * 同一个解码器跨轮解, 解码器的合成滤波记忆会带到下一轮的开头 —— 实测 (2026-09-15) 追问轮前
     * ~50ms 被解出一段设备端并未产生的衰减瞬态 (-40dBFS 量级), 约 0.79s 后才与"该轮包的忠实解码"
     * 收敛到逐样本一致; 而会话首轮从样本 0 起就逐样本一致。
     *
     * 只 stop + start, **不重建 OpusManager**: [stopDecodeStream] 本身就会清空解码器的缓存/状态,
     * 这正是它作为流式 API 的语义(反复 start/stop 是正常用法)。重建实例只会白白付一次 native 分配,
     * 还会把 [decoder] 句柄换掉、给并发路径多开一个窗口。
     *
     * 必须与 [writeAudioData] 互斥 —— 见 [decodeLock]。
     *
     * @param callback 解码回调 (通常就是原来的那个)
     */
    fun resetDecodeStream(callback: OnAudioStreamCallback) {
        // stop + start 必须在**同一个**锁里: 各自拿锁的话, 两步之间到达的上行包会被
        // [writeAudioData] 判成 `isWorking == false` 静默丢弃 —— 丢的是新一轮开头的字, 且没有任何日志。
        // 嵌套拿同一把锁是安全的: JVM 监视器可重入, 不会自锁。
        synchronized(decodeLock) {
            stopDecodeStream()
            startDecodeStream(callback)
        }
    }

    override fun writeAudioData(audioData: AudioData): Boolean {
        synchronized(decodeLock) {
            if (!isWorking || audioData.type != audioType) return false
            lastAudioData = audioData
            val rawData = audioData.audioData
            decoder?.writeAudioStream(rawData)
            return true
        }
    }

    // ---- Streaming Encode ----

    override fun startEncodeStream(callback: AudioCodec.OnEncodeStreamCallback) {
        startEncodeStream(null, callback)
    }

    override fun startEncodeStream(option: Any?, callback: AudioCodec.OnEncodeStreamCallback) {
        if (encoder == null) {
            try {
                encoder = OpusManager()
            } catch (e: OpusException) {
                JL_Log.w(TAG, "startEncodeStream", "OpusException: ${e.message}")
                callback.onError(
                    audioType, ErrorCode.ERR_NONE_INIT,
                    ErrorCode.getErrorMsg(ErrorCode.ERR_NONE_INIT)
                )
                return
            }
        }
        val opusOption = option as? OpusOption
        val enc = encoder ?: return
        val wrapper = object : JlEncodeStreamCallback {
            override fun onStart() {
                callback.onStart(audioType)
            }

            override fun onEncodeStream(data: ByteArray) {
                callback.onEncodeStream(audioType, data)
            }

            override fun onComplete(result: String) {
                callback.onStop(audioType, result)
            }

            override fun onError(code: Int, message: String) {
                callback.onError(audioType, code, message)
            }
        }
        if (opusOption != null) {
            enc.startEncodeStream(opusOption, wrapper)
        } else {
            enc.startEncodeStream(wrapper)
        }
    }

    override fun writePcmData(data: ByteArray): Boolean {
        val enc = encoder ?: return false
        if (data.isEmpty() || !enc.isEncodeStream) return false
        enc.writeEncodeStream(data)
        return true
    }

    override fun stopEncodeStream(): Boolean {
        val enc = encoder ?: return false
        if (!enc.isEncodeStream) return false
        enc.stopEncodeStream()
        return true
    }

    override fun stopDecodeStream(): Boolean {
        synchronized(decodeLock) {
            if (!isWorking) return false
            decoder?.stopDecodeStream()
            return true
        }
    }

    /**
     * 释放解码器与编码器
     *
     * 解码侧**必须**与 [writeAudioData] 互斥: 释放方是会话拆除路径（`AIChatManager.destroy` 在主线程），
     * 而 SDK 的 api 线程随时可能在 `writeAudioStream` —— 不串起来就是「释放与在途解码并发」，
     * native 句柄置空后仍被使用（use-after-free）。
     *
     * 编码侧不经 [decodeLock]: 编码器的读写与释放由持有者（`TtsEncodeSession` 的锁 /
     * `AIChatManager` 的 encodeExecutor）串行，是另一套生命周期。
     */
    override fun release() {
        synchronized(decodeLock) {
            decoder?.release()
            decoder = null
        }
        encoder?.release()
        encoder = null
    }
}
