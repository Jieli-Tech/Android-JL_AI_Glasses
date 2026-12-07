package com.jieli.ai.glasses.tool.record.uitl

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 音频解码器，使用 MediaExtractor + MediaCodec 从音频文件中提取波形振幅数据
 *
 * 支持 MP3 / M4A / AAC / WAV 等 Android 原生解码的格式。
 *
 * 调用 cancel() 可立即停止解码（释放 MediaCodec），
 * 即使 decode loop 正阻塞在 dequeueInputBuffer 也会立刻返回。
 *
 * @author zhanghuanming
 */
class AudioDecoder {

    companion object {
        private const val TAG = "AudioDecoder"
        private const val TIMEOUT_US = 10000L
        private const val DEFAULT_AMPS_PER_SECOND = 10

        /**
         * 线性振幅（0..1，相对 PCM 满量程）→ 显示高度（0..1）
         *
         * 取**平方根**而不是原值：设备端录音电平极低（实测峰值只有满量程的 1.4%~8.6%），按原值画
         * 就是贴着中线的一条线，看不出波形。但也不能改成「按本段峰值做相对归一化」—— 那会把 1.4%
         * 和 8.6% 画成一样高，用户没法比较不同录音的音量。
         *
         * 开方是这两者之间的折中，而且**恰好贴合听感**：人耳对音量的感知约为声压的 0.6 次幂，
         * 11.7 倍的声压差听起来约 4.3 倍，开方给出 3.4 倍（换成对数映射只有 1.6 倍，比听感还扁）。
         *
         * 逐点映射、**不依赖全局峰值**，所以渐进渲染（onLevel 回调）与最终结果完全一致，
         * 不会出现「解码收尾时长高一次」的跳变。
         */
        private fun amplitudeToHeight(amp: Float): Float =
            sqrt(amp.coerceIn(0f, 1f))
    }

    /** 标记解码是否已被取消 */
    @Volatile
    private var cancelled = false

    /** 当前活跃的 MediaCodec 引用，cancel() 时直接 stop 以立即打断阻塞的 dequeue */
    @Volatile
    private var activeCodec: MediaCodec? = null

    /**
     * 立即停止解码：设置取消标记 + 直接 stop MediaCodec。
     * stop() 会使 dequeueInputBuffer/dequeueOutputBuffer 立即返回，
     * 从而让 while 循环迅速退出到 finally 块执行 release。
     */
    fun cancel() {
        cancelled = true
        activeCodec?.let {
            try { it.stop() } catch (_: Exception) {}
        }
    }

    // ═══════════════════════════════════════
    // 公共 API
    // ═══════════════════════════════════════

    suspend fun extractWaveform(
        filePath: String,
        ampsPerSecond: Int = DEFAULT_AMPS_PER_SECOND,
        listener: OnLevelListener? = null
    ): WaveformData? = withContext(Dispatchers.IO) {
        cancelled = false
        var extractor: MediaExtractor? = null
        var decoder: MediaCodec? = null

        try {
            extractor = MediaExtractor()
            extractor.setDataSource(filePath)

            val trackIndex = findAudioTrack(extractor)
            if (trackIndex == -1) {
                Log.e(TAG, "No audio track: $filePath")
                return@withContext null
            }

            extractor.selectTrack(trackIndex)
            val format = extractor.getTrackFormat(trackIndex)

            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val durationUs = format.getLong(MediaFormat.KEY_DURATION)
            val durationMs = durationUs / 1000

            val samplesPerPoint =
                max(1, (sampleRate.toLong() * channelCount / ampsPerSecond).toInt())

            Log.d(
                TAG,
                "sampleRate=$sampleRate, channels=$channelCount, duration=${durationMs}ms, samplesPerPoint=$samplesPerPoint"
            )

            val mime = format.getString(MediaFormat.KEY_MIME) ?: "audio/mp4a-latm"
            decoder = MediaCodec.createDecoderByType(mime)
            activeCodec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()

            val amplitudes = mutableListOf<Float>()
            val info = MediaCodec.BufferInfo()
            var eos = false
            var peak = 0f
            var pointSamples = 0L

            while (!eos && !cancelled) {
                try {
                    // 喂入
                    val inIdx = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(inBuf, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(
                                inIdx,
                                0,
                                0,
                                0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }

                    // 取出
                    val outIdx = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
                    when {
                        outIdx >= 0 -> {
                            if (info.size > 0 && !cancelled) {
                                val outBuf = decoder.getOutputBuffer(outIdx)!!
                                outBuf.position(info.offset)
                                val shortCount = info.size / 2
                                val sb = outBuf.asShortBuffer()
                                val buf = ShortArray(min(4096, shortCount))
                                var pos = 0
                                while (pos < shortCount && !cancelled) {
                                    val chunk = min(buf.size, shortCount - pos)
                                    sb.get(buf, 0, chunk)
                                    for (i in 0 until chunk) {
                                        val s = abs(buf[i].toInt()) / 32768f
                                        if (s > peak) peak = s
                                        pointSamples++
                                        if (pointSamples >= samplesPerPoint) {
                                            val display = amplitudeToHeight(peak)
                                            amplitudes.add(display)
                                            listener?.onLevel(amplitudes.size - 1, display)
                                            peak = 0f
                                            pointSamples = 0L
                                        }
                                    }
                                    pos += chunk
                                }
                            }
                            if (!cancelled) {
                                decoder.releaseOutputBuffer(outIdx, false)
                            }
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) eos =
                                true
                        }

                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { /* 忽略 */
                        }
                    }
                } catch (e: IllegalStateException) {
                    // cancel() stop 了 codec，dequeue/release 会抛异常
                    if (!cancelled) throw e
                }
            }

            // 尾部残量（未被取消时）
            if (!cancelled && pointSamples > 0) {
                val display = amplitudeToHeight(peak)
                amplitudes.add(display)
                listener?.onLevel(amplitudes.size - 1, display)
            }

            val totalSamples = (durationUs * sampleRate) / 1_000_000L
            Log.d(
                TAG,
                if (cancelled) "cancelled at ${amplitudes.size} points" else "waveform: ${amplitudes.size} points"
            )
            if (cancelled) null else
                WaveformData(
                    amplitudes,
                    AudioInfo(sampleRate, channelCount, totalSamples, durationMs)
                )

        } catch (e: Exception) {
            Log.e(TAG, "Error: $filePath", e)
            null
        } finally {
            activeCodec = null
            decoder?.stop()
            decoder?.release()
            extractor?.release()
        }
    }

    private fun findAudioTrack(extractor: MediaExtractor): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
            if (mime?.startsWith("audio/") == true) return i
        }
        return -1
    }

    fun interface OnLevelListener {
        fun onLevel(index: Int, level: Float)
    }

    data class AudioInfo(
        val sampleRate: Int,
        val channelCount: Int,
        val totalSamples: Long,
        val durationMs: Long
    )

    data class WaveformData(
        val amplitudes: List<Float>,
        val info: AudioInfo
    )

}
