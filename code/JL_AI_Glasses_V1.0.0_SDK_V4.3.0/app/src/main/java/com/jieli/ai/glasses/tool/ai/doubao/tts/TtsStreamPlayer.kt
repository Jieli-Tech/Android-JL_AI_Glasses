package com.jieli.ai.glasses.tool.ai.doubao.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.bluetooth.utils.JL_Log
import java.util.concurrent.LinkedBlockingQueue

/**
 * TtsChunk - 流式 TTS 播放分片
 */
sealed interface TtsChunk

/**
 * 音频分片 (16bit/mono/16k PCM)
 */
class AudioChunk(val pcm: ByteArray) : TtsChunk

/**
 * 句尾哨兵 (无论成功/失败都必须放入, 避免播放线程永久阻塞)
 */
object EndOfSentence : TtsChunk

/**
 * Sentence - 一个待播报的句子 (含分片队列与完成状态)
 *
 * 生产者: 音频回调线程 (OkHttp reader) 调用 [putChunk]
 * 完成者: 合成线程调用 [finish] (成功/失败均会放入 [EndOfSentence])
 * 消费者: [TtsStreamPlayer] 播放线程 take
 */
class Sentence {

    private val chunks = LinkedBlockingQueue<TtsChunk>()

    @Volatile
    var finished: Boolean = false
        private set

    @Volatile
    var failed: Boolean = false
        private set

    fun putChunk(pcm: ByteArray) {
        if (finished) return
        chunks.put(AudioChunk(pcm))
    }

    fun finish(ok: Boolean) {
        if (finished) return
        finished = true
        failed = !ok
        chunks.put(EndOfSentence)
    }

    internal fun takeChunk(): TtsChunk = chunks.take()
}

/**
 * TtsStreamPlayer - 流式 TTS 播放器 (边合成边播放)
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/3
 * note: 独立 AudioTrack (16k/mono/16bit/MODE_STREAM) + 单播放线程 + 句子 FIFO 队列。
 *       句子按 LLM 输出顺序入队, 播放线程逐句逐块 write; 上一句播放时下一句已在合成缓冲 (完整流水线)。
 *       首句首块写入前通过 [preemptHook] 抢占其它播放 (如翻译)。
 *       打断: [stop] 清队列 + interrupt 播放线程 + stop AudioTrack; [release] 额外释放 AudioTrack。
 */
class TtsStreamPlayer {

    companion object {
        private const val TAG = "TtsStreamPlayer"
        private const val SAMPLE_RATE = 16000
        private const val DRAIN_TIMEOUT_MS = 2000L
    }

    private val playQueue = LinkedBlockingQueue<Sentence>()

    /**
     * AudioTrack (懒加载)
     *
     * 不在构造器/任意入队线程上创建, 仅在播放线程真正要出声时 [ensureTrack] 首次创建。
     * 避免 TtsManager 等持有本播放器但走“编码下发设备”路径时白白创建 AudioTrack
     * (在 AST/网络回调线程上原生初始化会卡住该线程并打印系统 AudioTrack 错误)。
     */
    @Volatile
    private var audioTrack: AudioTrack? = null

    private var playThread: Thread? = null

    @Volatile
    private var threadRunning = false

    @Volatile
    private var stopped = false

    @Volatile
    private var released = false

    /**
     * 本轮是否已执行过抢占 (stop 时重置, 新一轮首句重新抢占)
     */
    @Volatile
    private var preempted = false

    /**
     * 已写入的 PCM 帧数 (播放线程写; volatile 便于 stop/release 跨线程打印"还差多少帧没播")
     */
    @Volatile
    private var writeFrames = 0

    /**
     * 首句首块写入前回调 (用于抢占其它播放, 如 AudioPlayer.stop)
     */
    var preemptHook: (() -> Unit)? = null

    /**
     * 是否外放
     * <p>
     * true: AudioTrack 指定输出到内置扬声器, 避免被 A2DP 抢占路由 (仅播放线程在首块写入前应用)
     * </p>
     */
    var useSpeaker: Boolean = false

    /**
     * 整段播完回调
     * <p>
     * 播放队列清空且 AudioTrack 缓冲播空后触发; stop/release 打断不触发, 由调用方自行收尾
     * </p>
     */
    var onPlayCompleted: (() -> Unit)? = null

    /**
     * 是否仍有音频待播/在播 (队列非空, 或 AudioTrack 缓冲未播空)
     * <p>入队置位; 排空播完([notifyPlayCompleted])/ [stop] / [release] 复位。
     * 供调用方判断"本地外放是否已结束"(如多轮对话开麦前需确保应答已播完)。</p>
     */
    @Volatile
    var isPlaying: Boolean = false
        private set

    fun enqueue(sentence: Sentence) {
        if (released) return
        // 入队与「[stop] 清队列」「播放线程退场」三者必须互斥, 否则会出现丢醒(见 [runPlayLoop]):
        // 入队看到线程还活着就不起新线程, 而线程紧接着退场 —— 该句再也无人取
        synchronized(this) {
            isPlaying = true
            playQueue.put(sentence)
            ensureThreadStarted()
        }
        JL_Log.i(TAG, "enqueue", "sentence queued. queued=${playQueue.size}, threadRunning=$threadRunning")
    }

    fun stop() {
        val played = audioTrack?.safePlaybackHeadPosition() ?: -1
        JL_Log.i(
            TAG, "stop",
            "stopping. played=$played, written=$writeFrames, " +
                    "unplayed=${writeFrames - played.coerceAtLeast(0)}, " +
                    "queued=${playQueue.size}"
        )
        val drain = mutableListOf<Sentence>()
        // 打断 + 清队列整体入锁: 中断在锁内发出, 播放线程就只能在本次清理**之后**才走到退出路径,
        // 于是它退出时看到的队列内容一定是"stop 之后入队的", 可以安全接手(见 [runPlayLoop])
        synchronized(this) {
            stopped = true
            preempted = false
            isPlaying = false
            playThread?.interrupt()
            playQueue.drainTo(drain)
        }
        stopTrack()
    }

    @Synchronized
    fun release() {
        released = true
        stop()
        audioTrack?.let {
            try {
                it.release()
            } catch (_: Exception) {
            }
        }
        audioTrack = null
    }

    @Synchronized
    private fun ensureThreadStarted() {
        if (threadRunning) return
        startPlayThreadLocked()
    }

    /**
     * 启动播放线程 (调用方须持有本对象锁)
     *
     * 与 [runPlayLoop] 的退出路径互斥, 见那里对 lost-wakeup 的说明。
     */
    private fun startPlayThreadLocked() {
        stopped = false
        writeFrames = 0
        threadRunning = true
        playThread = Thread({ runPlayLoop() }, "tts_stream_play_thread").apply { start() }
    }

    /**
     * 首次调用时才创建 AudioTrack (在播放线程上执行)
     */
    @Synchronized
    private fun ensureTrack(): AudioTrack? {
        audioTrack?.let { return it }
        return try {
            val bufSize = AudioTrack.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val track = AudioTrack(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
                bufSize,
                AudioTrack.MODE_STREAM,
                AudioManager.AUDIO_SESSION_ID_GENERATE
            )
            audioTrack = track
            JL_Log.i(
                TAG, "ensureTrack",
                "AudioTrack created. state=${track.state}, sessionId=${track.audioSessionId}, " +
                        "minBufBytes=$bufSize, sampleRate=$SAMPLE_RATE, useSpeaker=$useSpeaker"
            )
            track
        } catch (e: Exception) {
            JL_Log.w(TAG, "ensureTrack", "create AudioTrack failed. ${e.message}")
            null
        }
    }

    private fun runPlayLoop() {
        try {
            while (!released) {
                val sentence = playQueue.take()
                if (!stopped) {
                    playSentence(sentence)
                    drainIfNoMore()
                }
            }
        } catch (_: InterruptedException) {
            // stop() 打断, 退出线程
        } catch (e: Exception) {
            // 兜底：AudioTrack 被并发 release（或 AudioServer 重启）抛的 IllegalStateException 若逃出
            // 这个裸线程，会直接走默认处理器杀掉整个进程。这里兜住，最坏只是本轮没播完。
            JL_Log.e(TAG, "runPlayLoop", "play thread aborted: $e")
        } finally {
            writeFrames = 0
            preempted = false
            // 退场前交代队列, 否则会丢醒: [stop] 打断后紧接着 [enqueue], 入队看到 threadRunning 仍为
            // true 就不起新线程, 若本线程直接退场, 那句永远没人取 —— isPlaying 悬停 true, 只能等上层
            // 8s 播放兜底超时。
            //
            // 此刻队列非空 ⇒ 这些句子一定是"stop 清理之后"入队的(中断与清队列同在 stop 的锁内完成,
            // 本线程只可能在清理之后才走到这里), 属于不该被丢掉的新句子, 由新线程接手。
            synchronized(this) {
                threadRunning = false
                if (!released && playQueue.isNotEmpty()) {
                    JL_Log.i(
                        TAG, "runPlayLoop",
                        "player thread exiting with pending sentence, restart. queued=${playQueue.size}"
                    )
                    startPlayThreadLocked()
                }
            }
        }
    }

    private fun playSentence(sentence: Sentence) {
        if (stopped) {
            JL_Log.w(TAG, "playSentence", "drop sentence, player stopped.")
            return
        }
        val track = ensureTrack()
        if (track == null) {
            JL_Log.w(TAG, "playSentence", "drop sentence, AudioTrack unavailable.")
            return
        }
        var first = true
        var sentenceFrames = 0
        try {
            while (!stopped) {
                when (val chunk = sentence.takeChunk()) {
                    is AudioChunk -> {
                        if (first) {
                            first = false
                            if (!preempted) {
                                preempted = true
                                preemptHook?.invoke()
                            }
                            applyRouting(track)
                            try {
                                track.play()
                            } catch (e: Exception) {
                                JL_Log.w(TAG, "playSentence", "track.play() failed. ${e.message}")
                            }
                            JL_Log.i(
                                TAG, "playSentence",
                                "first chunk written, playing. playState=${track.safePlayState()}, " +
                                        "chunkBytes=${chunk.pcm.size}, " +
                                        "routed=${track.routedDeviceName()}"
                            )
                        }
                        try {
                            // Android 17 后台音频加固: 无效生命周期下 write 会静默失败 ——
                            // 不抛异常、无错误码, 只是不写入。故必须核对返回值, 否则
                            // writeFrames 照常累加, 上层会把"没出声"当成"播完了"。
                            val written = track.write(chunk.pcm, 0, chunk.pcm.size)
                            if (written <= 0) {
                                JL_Log.w(
                                    TAG, "playSentence",
                                    "track.write blocked, sentence aborted. " +
                                            "ret=$written, playState=${track.safePlayState()}, " +
                                            "sdk=${Build.VERSION.SDK_INT}, writtenFrames=$sentenceFrames"
                                )
                                return
                            }
                            writeFrames += written / 2
                            sentenceFrames += written / 2
                        } catch (e: Exception) {
                            // AudioTrack 异常 (如 stop 后 write), 停止本句
                            JL_Log.w(
                                TAG, "playSentence",
                                "track.write failed, abort sentence. ${e.message}, " +
                                        "writtenFrames=$sentenceFrames"
                            )
                            return
                        }
                    }

                    is EndOfSentence -> break
                }
            }
            JL_Log.d(
                TAG, "playSentence",
                "sentence written. frames=$sentenceFrames (${sentenceFrames * 1000 / SAMPLE_RATE}ms), " +
                        "failed=${sentence.failed}"
            )
        } catch (_: InterruptedException) {
            // stop() 打断, 丢弃剩余分片; 恢复中断标志让 runPlayLoop 的下一次 take() 立即退出
            JL_Log.w(
                TAG, "playSentence",
                "interrupted by stop. writtenFrames=$sentenceFrames, written=${writeFrames}, " +
                        "played=${track.safePlaybackHeadPosition()}"
            )
            Thread.currentThread().interrupt()
        }
    }

    /**
     * 播完一句后: 若队列已空, 等待缓冲播空后暂停 AudioTrack (避免无数据静音播放);
     * 若期间有新句入队则立即返回继续播放 (句间无缝)。最多等待 [DRAIN_TIMEOUT_MS], 超时兜底暂停。
     *
     * stop/release 打断时直接退出、不碰 track：此刻它可能已经被 [release] 释放，读进度会抛
     * IllegalStateException（现场 FATAL 就是这行日志打出来的），而收尾本来就该由调用方负责。
     */
    private fun drainIfNoMore() {
        val track = audioTrack
        if (track == null) {
            // AudioTrack 创建失败: 实际无外放, 按"已播完"收尾, 避免 isPlaying 悬停为 true
            JL_Log.w(TAG, "drainIfNoMore", "no AudioTrack, treated as completed.")
            notifyPlayCompleted()
            return
        }
        val deadline = System.currentTimeMillis() + DRAIN_TIMEOUT_MS
        while (!stopped && !released && System.currentTimeMillis() < deadline) {
            if (playQueue.isNotEmpty()) return
            if (track.safePlaybackHeadPosition() >= writeFrames) {
                pauseTrack(track)
                JL_Log.i(
                    TAG, "drainIfNoMore",
                    "drained. played=${track.safePlaybackHeadPosition()}, written=$writeFrames"
                )
                notifyPlayCompleted()
                return
            }
            try {
                Thread.sleep(20)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
        //循环退出可能是被 stop/release 打断，而不是超时——这两种情况都不能再碰 track
        if (stopped || released) return
        pauseTrack(track)
        JL_Log.w(
            TAG, "drainIfNoMore",
            "drain timeout(${DRAIN_TIMEOUT_MS}ms). played=${track.safePlaybackHeadPosition()}, " +
                    "written=$writeFrames (still unplayed)"
        )
        notifyPlayCompleted()
    }

    private fun notifyPlayCompleted() {
        isPlaying = false
        if (stopped || released) return
        JL_Log.d(TAG, "notifyPlayCompleted", "play completed.")
        onPlayCompleted?.invoke()
    }

    /**
     * 外放时把 AudioTrack 指定输出到内置扬声器, 避免被 A2DP 抢占路由;
     * 非外放时清除首选设备, 恢复默认路由 (避免上一句的外放路由残留到下一句)
     */
    private fun applyRouting(track: AudioTrack) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        try {
            val am = GlassesApplication.application
                .getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (useSpeaker) {
                val speaker = am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                if (speaker != null) {
                    track.setPreferredDevice(speaker)
                    JL_Log.i(TAG, "applyRouting", "preferred = BUILTIN_SPEAKER")
                    return
                }
            }
            track.setPreferredDevice(null)
            // 打印所有输出设备, 用于确认 A2DP 是否可用(设备是否有声取决于此)
            val outputs = am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.joinToString {
                "${deviceTypeName(it.type)}:${it.productName}"
            }
            JL_Log.i(TAG, "applyRouting", "preferred = null(default). outputs=[$outputs]")
        } catch (e: Exception) {
            JL_Log.w(TAG, "applyRouting", "exception. ${e.message}")
        }
    }

    /**
     * 当前实际输出设备名 (API 24+ 才有 routedDevice), 仅用于日志排查路由问题
     */
    private fun AudioTrack.routedDeviceName(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return "unknown(<N)"
        return try {
            routedDevice?.let { "${deviceTypeName(it.type)}:${it.productName}" } ?: "null"
        } catch (e: Exception) {
            "err:${e.message}"
        }
    }

    private fun deviceTypeName(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "SPEAKER"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "EARPIECE"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "WIRED_HP"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "WIRED_HS"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BT_SCO"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "BT_A2DP"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "USB"
        else -> "TYPE_$type"
    }

    private fun pauseTrack(track: AudioTrack) {
        try {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.pause()
            }
        } catch (_: Exception) {
        }
    }

    private fun stopTrack() {
        audioTrack?.let { track ->
            try {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.stop()
                }
            } catch (_: Exception) {
            }
        }
        val played = audioTrack?.safePlaybackHeadPosition() ?: -1
        JL_Log.i(
            TAG, "stopTrack",
            "stopped. played=$played, written=$writeFrames, " +
                    "unplayed=${writeFrames - played.coerceAtLeast(0)}"
        )
    }

    /**
     * 读播放进度：AudioTrack 被并发 release（或 AudioServer 重启、native 指针失效）后再读会抛
     * IllegalStateException。这里只用于进度判断/日志，读不到一律按 -1 处理。
     *
     * 不能省：播放线程是裸 Thread，异常逃出去会直接走默认处理器杀掉整个进程（现场 FATAL
     * `Unable to retrieve AudioTrack pointer for getPosition()`）。
     */
    private fun AudioTrack.safePlaybackHeadPosition(): Int =
        try {
            playbackHeadPosition
        } catch (_: Exception) {
            -1
        }

    private fun AudioTrack.safePlayState(): Int =
        try {
            playState
        } catch (_: Exception) {
            AudioTrack.PLAYSTATE_STOPPED
        }
}
