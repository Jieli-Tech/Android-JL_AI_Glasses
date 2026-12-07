package com.jieli.ai.glasses.tool.ai.doubao.chat.vad

import com.jieli.bluetooth.utils.JL_Log
import com.konovalov.vad.webrtc.Vad
import com.konovalov.vad.webrtc.VadWebRTC
import com.konovalov.vad.webrtc.config.FrameSize
import com.konovalov.vad.webrtc.config.Mode
import com.konovalov.vad.webrtc.config.SampleRate

/**
 * WebRtcVad - 基于 WebRTC VAD (Google GMM) 的 [LocalVad] 实现
 *
 * 选它而不是 Silero: Silero VAD 本身是 MIT 免费可商用, 但必须跑在 ONNX Runtime 上, 原生库
 * 70MB (全 ABI) / 30MB (只留 arm64+armv7a); 而 WebRTC VAD 的 AAR 只有 150KB
 * (自带 libvad_jni.so 四个 ABI 合计约 250KB), 对配套 App 更合适。
 *
 * 用法约束 (库决定, 不能随便改):
 * - 16kHz 下帧长只能取 160 / 320 / 480 采样, 这里用 320 (即 20ms);
 * - [VadWebRTC.isSpeech] 返回的是「当前是否处于一段语音中」的状态, 不是逐帧判决:
 *   - 未进入语音时: 需连续 [speechDurationMs] 的有声帧才变 true (开口去抖);
 *   - 已进入语音后: 需连续 [silenceDurationMs] 的静音帧才变 false (句尾拖尾)。
 *   所以「端点」= 见过 true 之后再次变 false。
 *
 * 开麦瞬态不在本类处理 (2026-10-13 实测标定):
 * 设备开麦瞬间有一段高能量瞬态 —— 用 `AsrAudioDumper` 落盘的 WAV 逐 20ms 帧量过: 从录音起始 ~260ms
 * 起, 峰值帧 RMS 660~1730, 落到 -38dBFS 以下的时刻是 520 / 540 / 760 / 940ms (成功轮与失败轮都有)。
 * 它会让 `isSpeech()` latch, 于是被当成开口, 紧接着能量回落就报出句尾端点 —— 整轮在用户开口前被收尾
 * (追问轮实测 17/38 轮空识别)。
 *
 * 处理办法是**上游按时间跳过它**(`ChatClientConfig.vadSkipStartMillis` = 1500ms), **不是在本类里数帧**:
 * `isSpeech()` 是锁存语义, 退出要连续 [silenceDurationMs] 静音, 所以「连续 N 帧为真」这种计数挡不住
 * 瞬态 —— 瞬态 latch 之后库还会保持为真 1s 以上, 计数早就满足了(2026-10-13 实测证伪)。
 *
 * 前置静音等待 ([preSilenceMs], 对应豆包 VAD 的 `start_silence_time` 语义):
 * 本轮在累计够该时长的音频之前, **不允许**因静音报出端点 —— 用户开口慢(思考/清嗓)时, 环境噪声或
 * 开麦瞬态可能先把引擎锁存成「已开口」, 接着一句没说的静音就凑满 [silenceDurationMs], 端点提前
 * 触发, 把还没开口的用户直接掐断。
 *
 * 窗口内的端点不是丢弃, 而是**挂起**: 窗口内若又出现语音, 说明前面那次是误判, 撤销挂起、本轮继续;
 * 窗口结束仍是一片静音, 则把挂起的端点补报出去(挂起的那次多半是瞬态, 用户确实没说话)。
 * 这样窗口内的一句短话(如「停」「几点了」)最坏只是把端点推迟到窗口结束, 而不会被吞掉。
 * 代价是: 自然端点落在窗口内的短句会多等一会儿 (最多 preSilenceMs), 窗口越大越明显。
 *
 * 能量释放兜底 ([releaseMillis] > 0 时生效):
 * WebRTC VAD 的 `isSpeech()` 是**锁存**语义 —— 进入语音后, 要连续 [silenceDurationMs] 帧被判成
 * 非语音才会翻回 false。实测 (2026-09-16) 在上行底噪抬高后的链路上这个条件永远凑不齐, 5 轮全部
 * 靠 `maxListenMillis`(20s) 兜底, 而服务端返回的逐句时间轴显示那几轮用户只说了 1.1~1.4s。
 * 即: **开口判得准, 句尾判不出, 且 latched 之后没有任何退路**。
 * [EnergyReleaseDetector] 用「当前帧能量 vs 本轮语音电平」给出第二条句尾判据 (不看 GMM 判决),
 * 连续 [releaseMillis] 帧判为「已回落到说话时的水平之下」就报端点。
 * 与 [silenceDurationMs] 那条路是 **OR** 关系: 谁先满足谁触发, 只会让端点更早, 不会更晚。
 */
class WebRtcVad(
    /** 连续有声达到该时长才算「开口」(毫秒) */
    private val speechDurationMs: Int,
    /** 静音达到该时长才算「说完」, 即端点延迟 (毫秒) */
    private val silenceDurationMs: Int,
    /**
     * 前置静音等待时长 (毫秒) —— 端点最早只能在已处理这么多音频之后报出, 0 = 不设下限
     *
     * 计时起点是本实例开始喂帧(即 [reset] 之后第一帧), 上游若跳过了录音起始的瞬态窗口
     * ([com.jieli.ai.glasses.tool.ai.doubao.chat.ChatClientConfig.vadSkipStartMillis]),
     * 实际相当于录音开始后 (跳过窗 + 本值) 才允许端点。
     */
    private val preSilenceMs: Int = 0,
    /**
     * 能量释放兜底的判据时长 (毫秒), 0 = 关闭该兜底
     *
     * 语义同 [silenceDurationMs], 但判据来自 [EnergyReleaseDetector] 而不是 WebRTC GMM。
     */
    private val releaseMillis: Int = 0,
    /** 能量释放兜底的安静比例门限 (见 [EnergyReleaseDetector.quietRatio]) */
    private val releaseQuietRatio: Double = 0.30,
    private val mode: Mode = Mode.AGGRESSIVE,
    private val gainNormalizer: GainNormalizer = GainNormalizer()
) : LocalVad {

    private companion object {
        const val TAG = "WebRtcVad"

        /** 16kHz 下每帧 320 采样 = 20ms */
        const val FRAME_SAMPLES = 320
        const val FRAME_BYTES = FRAME_SAMPLES * 2

        /** 每帧时长 (毫秒), 用于前置静音计时 */
        const val FRAME_MILLIS = 20
    }

    override var onSpeechStart: (() -> Unit)? = null
    override var onSpeechEnd: (() -> Unit)? = null

    /**
     * VAD 引擎; 构造失败时为 null (等同关闭本地 VAD, 只留计时兜底)
     *
     * 构造会 `System.loadLibrary("vad_jni")`: ABI 缺失 / so 加载失败时不能连累整条对话链路。
     */
    private val engine: VadWebRTC? = try {
        Vad.builder()
            .setSampleRate(SampleRate.SAMPLE_RATE_16K)
            .setFrameSize(FrameSize.FRAME_SIZE_320)
            .setMode(mode)
            .setSpeechDurationMs(speechDurationMs)
            .setSilenceDurationMs(silenceDurationMs)
            .build()
    } catch (t: Throwable) {
        JL_Log.e(TAG, "init", "build WebRTC VAD failed: $t")
        null
    }

    /** 跨包残留的半帧 (上游每次送进来的 PCM 长度不固定, 不保证正好是一帧) */
    private val carry = ByteArray(FRAME_BYTES)
    private var carryLen = 0

    /** 帧缓冲, 复用避免每帧分配 */
    private val frameShorts = ShortArray(FRAME_SAMPLES)

    /** 本轮是否已进入过语音 (用于把 false 识别成句尾, 而不是「还没开口」) */
    override var hasSpeech: Boolean = false
        private set

    /**
     * 前置静音窗口内判出的端点 (挂起待报)
     *
     * 窗口结束后若仍无语音, 由后续帧补报; 窗口内又出现语音则撤销。
     */
    private var pendingEndpoint = false

    /**
     * 能量释放兜底的判据器; [releaseMillis] <= 0 时为 null (等同于关闭该兜底)
     */
    private val energyRelease: EnergyReleaseDetector? =
        if (releaseMillis > 0) EnergyReleaseDetector(releaseQuietRatio) else null

    /**
     * 能量释放兜底已连续判出多少毫秒「不像语音」
     *
     * 只在 WebRTC VAD 仍判「语音中」时累计 —— 它翻回 false 时走的是 [silenceDurationMs] 那条路。
     */
    private var quietMillis = 0

    private var closed = false

    /** 已处理帧数 (仅用于日志) */
    private var frames = 0L

    /**
     * 引擎是否可用; false 表示本次 [accept] 全是空转 (调用方可据此走纯计时兜底)
     */
    override val isReady: Boolean get() = engine != null && !closed

    /**
     * 与 [accept]/[close] 互斥: 复位清的是 carry 缓冲与逐帧状态(frames/hasSpeech/pendingEndpoint),
     * 开新一轮时(主线程)若与上一轮尾巴的逐帧处理(解码线程)交叉, 两边的状态会互相踩 ——
     * 表现为开轮瞬间就报出一个假端点。
     *
     * 本方法不碰 native 引擎(只复位 Kotlin 侧状态), 所以锁的意义是状态一致而不是防 use-after-free;
     * 复用同一把实例锁即可, 也顺带把它和 [close] 串起来。
     */
    @Synchronized
    override fun reset() {
        carryLen = 0
        hasSpeech = false
        pendingEndpoint = false
        energyRelease?.reset()
        quietMillis = 0
        frames = 0
    }

    /**
     * 与 [close] 互斥: native 句柄被 destroy 后若还有帧在跑, 会 use-after-free
     */
    @Synchronized
    override fun accept(pcm: ByteArray) {
        val vad = engine ?: return
        if (closed || pcm.isEmpty()) return

        var offset = 0
        while (offset < pcm.size) {
            val take = minOf(FRAME_BYTES - carryLen, pcm.size - offset)
            System.arraycopy(pcm, offset, carry, carryLen, take)
            carryLen += take
            offset += take
            if (carryLen < FRAME_BYTES) break
            carryLen = 0
            processFrame(vad)
        }
    }

    private fun processFrame(vad: VadWebRTC) {
        bytesToShorts(carry, frameShorts)
        // 上行那份 PCM 是设备解码后的原始数据(不做增益), 这里只对副本做 VAD 专用归一化
        gainNormalizer.process(frameShorts)

        // 本帧之前已处理的音频时长: 前置静音窗口按它判定 (端点只在窗口之外才被认可)
        val elapsedMs = frames * FRAME_MILLIS
        frames++

        val speech = try {
            vad.isSpeech(frameShorts)
        } catch (t: Throwable) {
            JL_Log.w(TAG, "processFrame", "isSpeech failed: $t")
            return
        }
        // 逐帧推进能量释放判据 (内部是逐帧递推, 每帧只能调一次, 且不依赖上面的 GMM 判决)
        val quiet = energyRelease?.update(gainNormalizer.lastRms) ?: false

        if (speech) {
            // 前置静音窗口内又检测到说话 → 之前挂起的端点是误判, 撤销, 本轮继续
            pendingEndpoint = false
            // 能量释放兜底: GMM 还锁着「语音中」, 但能量已连续 [releaseMillis] 回落 → 报端点。
            // 这条是今天「用户说了 1.4s、干等 20s」的直接解药, 没有它 latched 之后零退路。
            if (hasSpeech && quiet) {
                quietMillis += FRAME_MILLIS
                if (quietMillis >= releaseMillis && elapsedMs >= preSilenceMs) {
                    hasSpeech = false
                    emitSpeechEnd(elapsedMs, "energy release")
                    return
                }
            } else {
                quietMillis = 0
            }
            if (!hasSpeech) {
                hasSpeech = true
                JL_Log.d(
                    TAG, "onSpeechStart",
                    "speech start. frames=$frames, elapsed=${elapsedMs}ms, " +
                            "rms=${gainNormalizer.lastRms}, gain=${gainNormalizer.lastGain}"
                )
                onSpeechStart?.invoke()
            }
            return
        }
        quietMillis = 0
        // 由「在语音中」翻成 false: 静音已累计满 silenceDurationMs → 一句话说完
        if (hasSpeech) {
            hasSpeech = false
            // 前置静音窗口未过: 端点先挂起, 等窗口结束再报出去。
            // 不是丢弃 —— 窗口内那条「语音」可能只是个瞬态(用户还没开口), 但也可能是用户真的
            // 说了一句短的; 挂起能在两种情况下都给出正确结果(见类注释)。
            if (elapsedMs < preSilenceMs) {
                pendingEndpoint = true
                JL_Log.d(
                    TAG, "onSpeechEnd",
                    "endpoint deferred by pre-silence wait. elapsed=${elapsedMs}ms < " +
                            "${preSilenceMs}ms, rms=${gainNormalizer.lastRms}, " +
                            "gain=${gainNormalizer.lastGain}"
                )
                return
            }
            emitSpeechEnd(elapsedMs, "silence")
            return
        }
        // 静音一直持续到前置静音窗口结束: 把挂起的端点补报出去
        if (pendingEndpoint && elapsedMs >= preSilenceMs) {
            emitSpeechEnd(elapsedMs, "pre-silence elapsed")
        }
    }

    private fun emitSpeechEnd(elapsedMs: Long, cause: String) {
        pendingEndpoint = false
        quietMillis = 0
        JL_Log.d(
            TAG, "onSpeechEnd",
            "speech end (endpoint, $cause). frames=$frames, elapsed=${elapsedMs}ms, " +
                    "rms=${gainNormalizer.lastRms}, gain=${gainNormalizer.lastGain}, " +
                    "ratio=${energyRelease?.lastRatio}, " +
                    "silence=${silenceDurationMs}ms, release=${releaseMillis}ms"
        )
        onSpeechEnd?.invoke()
    }

    private fun bytesToShorts(src: ByteArray, dst: ShortArray) {
        var i = 0
        var j = 0
        while (j < dst.size) {
            val lo = src[i].toInt() and 0xFF
            val hi = src[i + 1].toInt()
            dst[j] = ((hi shl 8) or lo).toShort()
            i += 2
            j++
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        try {
            // 库内部 checkState() 后 nativeDestroy: 重复 close 会抛异常
            engine?.close()
        } catch (t: Throwable) {
            JL_Log.w(TAG, "close", "close failed: $t")
        }
        carryLen = 0
        hasSpeech = false
    }
}
