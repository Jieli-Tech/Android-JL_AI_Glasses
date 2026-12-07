package com.jieli.ai.glasses.tool.chat

import com.jieli.ai.glasses.tool.translate.codec.AudioCodec
import com.jieli.ai.glasses.tool.translate.codec.OpusCodec
import com.jieli.bluetooth.bean.ai.AITtsData
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.utils.JL_Log
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * TtsEncodeSession - 单句 TTS 的流式编码会话
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * note: 每句 TTS 一个会话: [start] → 边收 PCM 分片边 [write] → [finish] 冲刷尾片。
 *
 * 与「等整句合成完再一次性编码」的区别: PCM 分片到达即送编码器, 编码输出攒够一片就经
 * [onChunk] 上抛下发设备, 首片不必等整句合成完成 (含 TtsGenerator 最多 1500ms 的关闭握手),
 * 显著降低设备侧首音延时。
 *
 * **攒片阈值与 OPUS 帧完整性**
 * OPUS 编码比例约 16:1 —— 640 字节 PCM (320 采样 = 20ms @16k/16bit/mono) → 40 字节 OPUS,
 * 即 native 每次回调约 40 字节 = 一个完整编码帧。阈值取 [FLUSH_SIZE_FIRST] / [FLUSH_SIZE]
 * (均为 40 的整数倍), 且**只在编码回调边界上判断是否攒够**、整块上抛 —— 保证每片都是整数个
 * OPUS 帧, 设备端可直接解码。切勿按字节位置精确切片, 那会把编码帧切成两半。
 *
 * **线程约定**
 * [start]/[write]/[finish]/[abort] 由调用方在同一个串行线程上调用 (AI对话链路是 [java.util.concurrent.Executors.newSingleThreadExecutor] 的 encodeExecutor);
 * 编码回调 (_onEncodeStream_/_onStop_/_onError_) 由编码线程回调, 二者通过 [lock] 与 [finishLatch] 协作。
 *
 * @param seq 句序号, 供上层区分「哪一句」(同一会话跨轮时 sessionID 不变, 只能靠序号隔离)
 * @param sessionID 设备侧会话 ID, 写入下发的 [AITtsData]
 * @param onChunk 攒够一片或冲刷尾片时回调, 由调用方负责下发 (设备在线校验等)
 */
class TtsEncodeSession(
    val seq: Int,
    private val sessionID: Int,
    private val onChunk: (AITtsData) -> Unit,
) {

    companion object {
        private const val TAG = "TtsEncodeSession"

        /**
         * 首片攒片阈值 (字节): 5 × 40B OPUS 帧 = 100ms 音频。
         * 首片取小值, 让设备尽快有数据可播。
         */
        private const val FLUSH_SIZE_FIRST = 200

        /**
         * 后续攒片阈值 (字节): 10 × 40B OPUS 帧 = 200ms 音频。
         * 取大值减少下发次数 (每次 0x30 大数据传输都有开销)。
         */
        private const val FLUSH_SIZE = 400

        /**
         * [finish] 等待编码器冲刷尾片的超时 (毫秒)。
         *
         * [finish] 在 encodeExecutor 上阻塞, 而「本轮结束」的 drain marker 排在其后, 超时过长会把
         * 本轮结束推迟同样久 —— 设备端 `AIChatConfig.timeout` 实测 5s, 拖久了会被判超时踢掉整轮。
         * 正常冲刷是即时的 (几十毫秒), 这里只防编码器异常导致的空等。
         */
        private const val FINISH_TIMEOUT_MS = 800L
    }

    /**
     * 编码器, 在 [start] 中惰性创建 (native 初始化失败时保持 null, 本句降级为不下发)
     */
    private var codec: OpusCodec? = null
    private val lock = Any()
    private val buffer = ByteArrayOutputStream()
    private val finishLatch = CountDownLatch(1)

    /**
     * 是否已发出过首片 (决定用 [FLUSH_SIZE_FIRST] 还是 [FLUSH_SIZE])
     */
    private var firstFlushed = false

    /**
     * 已收尾 (正常冲刷 / 失败 / 中止), 之后不再接受写入与上抛
     */
    @Volatile
    private var finished = false

    /**
     * 是否仍可写入 (编码器可用且未收尾)
     */
    private var writable = false

    /**
     * 启动编码流。失败时返回 false, 调用方应放弃本句 (不再 write)。
     */
    fun start(): Boolean {
        return try {
            val enc = OpusCodec()
            synchronized(lock) {
                codec = enc
            }
            enc.startEncodeStream(object : AudioCodec.OnEncodeStreamCallback {
                override fun onStart(type: Int) {
                }

                override fun onEncodeStream(type: Int, data: ByteArray) {
                    if (data.isEmpty() || finished) return
                    // 每次回调是完整编码帧 (通常 40B/帧, 也可能一次多帧), 攒够阈值整块上抛保帧完整。
                    // 上抛放在锁内: 编码回调与 onStop 的尾片冲刷可能来自不同线程, 必须保证上抛顺序
                    // 与产出顺序一致, 否则设备会乱序解码。
                    synchronized(lock) {
                        if (finished) return
                        buffer.write(data)
                        val threshold = if (firstFlushed) FLUSH_SIZE else FLUSH_SIZE_FIRST
                        if (buffer.size() < threshold) return
                        firstFlushed = true
                        val packet = buffer.toByteArray()
                        buffer.reset()
                        emit(packet)
                    }
                }

                override fun onStop(type: Int, result: String) {
                    // 顺序要求: 先冲刷尾片, 再放行 finish()。
                    // 否则 finish() 返回后 drain marker 可能先于尾片发出, onFinish 早于最后一包 TTS。
                    onEncodeFinished()
                }

                override fun onError(type: Int, code: Int, message: String) {
                    JL_Log.w(TAG, "onError", "seq=$seq, code=$code, $message")
                    // 必须放行 finish(), 否则空等到超时
                    onEncodeFinished()
                }
            })
            synchronized(lock) {
                writable = true
            }
            true
        } catch (e: Exception) {
            JL_Log.w(TAG, "start", "seq=$seq, create encoder failed. ${e.message}")
            synchronized(lock) {
                writable = false
            }
            finished = true
            releaseCodec()
            finishLatch.countDown()
            false
        }
    }

    /**
     * 写入 PCM 分片 (16k/mono/16bit)。编码器不可用或已收尾时静默丢弃。
     *
     * 全程持有 [lock]: 释放方 [abort]/[releaseCodec] 可能来自**别的线程**（会话拆除时
     * `AIChatManager.destroy` 在主线程直接 abort，而编码任务还排在 encodeExecutor 上），
     * 不串起来就会在 native 句柄 release 之后继续写它。
     */
    fun write(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        synchronized(lock) {
            if (!writable || finished) return
            try {
                codec?.writePcmData(pcm)
            } catch (e: Exception) {
                JL_Log.w(TAG, "write", "seq=$seq, ${e.message}")
            }
        }
    }

    /**
     * 本句结束: 停止编码并等尾片冲刷完成。
     *
     * 返回时本句所有分片已经 [onChunk] 上抛完毕 —— 上层据此保证「末片先于本轮结束」。
     */
    fun finish() {
        synchronized(lock) {
            if (finished) return
            writable = false
            try {
                codec?.stopEncodeStream()
            } catch (e: Exception) {
                JL_Log.w(TAG, "finish", "seq=$seq, stopEncodeStream failed. ${e.message}")
                onEncodeFinished()
                return
            }
        }
        // 等尾片冲刷: 必须放在锁外 —— 放行它的 onEncodeFinished 要拿同一把锁
        try {
            if (!finishLatch.await(FINISH_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                JL_Log.w(TAG, "finish", "seq=$seq, encode flush timeout.")
                onEncodeFinished()
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            onEncodeFinished()
        }
    }

    /**
     * 中止: 丢弃缓冲、不冲刷尾片 (会话拆除/打断时用, 不再向设备补发音频)
     *
     * 可在任意线程调用（会话拆除时由 `AIChatManager.destroy` 在主线程直接调），
     * 与在途的 [write]/[finish] 由 [lock] 串行。
     */
    fun abort() {
        synchronized(lock) {
            if (finished) return
            finished = true
            writable = false
            buffer.reset()
        }
        releaseCodec()
        finishLatch.countDown()
    }

    /* ---------------------------------------- *
     * 内部
     * ---------------------------------------- */

    /**
     * 冲刷残余尾片 (不足阈值也发) 并释放编码器, 然后放行 [finish]。
     */
    private fun onEncodeFinished() {
        if (finished) return
        synchronized(lock) {
            if (finished) return
            finished = true
            writable = false
            if (buffer.size() > 0) {
                val tail = buffer.toByteArray()
                buffer.reset()
                emit(tail)
            }
        }
        releaseCodec()
        finishLatch.countDown()
    }

    private fun emit(payload: ByteArray) {
        if (payload.isEmpty()) return
        val tts = AITtsData()
            .setSessionID(sessionID)
            .setAudioType(Constants.AUDIO_TYPE_OPUS)
            .setTtsData(payload)
        JL_Log.d(TAG, "emit", "seq=$seq, size=${payload.size}")
        onChunk(tts)
    }

    /**
     * 释放编码器。须在 onStop 之后调用, 否则 native 仍在冲刷时释放会丢帧;
     * [OpusCodec.release] 内部会再调一次 stopEncodeStream, 有 `isEncodeStream` 守卫, 不会二次冲刷。
     *
     * 全程持有 [lock]: [write]/[finish] 都在同一把锁里碰 [codec], 释放必须与它们互斥 ——
     * 否则 native 句柄刚 release 就被在途的 write/finish 继续使用。
     */
    private fun releaseCodec() {
        synchronized(lock) {
            val enc = codec ?: return
            codec = null
            try {
                enc.stopEncodeStream()
            } catch (_: Exception) {
            }
            try {
                enc.release()
            } catch (_: Exception) {
            }
        }
    }
}
