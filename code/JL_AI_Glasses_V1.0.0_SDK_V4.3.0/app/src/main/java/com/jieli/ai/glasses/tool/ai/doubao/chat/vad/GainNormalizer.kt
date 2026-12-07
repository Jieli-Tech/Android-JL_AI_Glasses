package com.jieli.ai.glasses.tool.ai.doubao.chat.vad

import kotlin.math.max
import kotlin.math.sqrt

/**
 * GainNormalizer - 自适应增益归一化 (VAD 专用, 只作用于喂 VAD 的副本)
 *
 * **只作用于喂 VAD 的副本, 不改送 ASR 的上行音频** —— 上行链路不做任何增益, 送 ASR 的始终是设备
 * 解码后的原始 PCM。这里的增益只有一个目的: 把信号抬进 WebRTC VAD 的有效工作区间。
 *
 * 为什么需要: 本链路设备麦克风 OPUS 解码后的 PCM 电平极低。实测 (2026-09-10, 两份真机日志
 * 按 20ms 帧逐帧统计):
 * - 静音/底噪: 帧 RMS 中位数 1.8~2.3, p75 约 4~8
 * - 正常说话: 帧 RMS p90 约 24, p99 约 130, 最大帧约 167
 *
 * 这个电平落在 WebRTC VAD GMM 前端的有效工作区间之下, 不放大基本判不出语音 —— 这和之前手写
 * 能量 VAD「绝对阈值 300 永远够不到」是同一个根因, 换成 WebRTC VAD 后仍然要靠增益解决。
 *
 * 注意: 这里的增益**只服务于 VAD**, 不要再把它扩展到上行。历史沿革 (避免重复踩坑):
 * - (2026-09-10) 设备解码 PCM 只有 -68dBFS 量级, ASR 卡在服务端阈值边缘 (实测 -68.5dBFS 那句识别
 *   成功、-69.8dBFS 那句返回空文本), 于是上行加了一路 UplinkAgc 做自适应增益;
 * - (2026-09-14) 实测该链路电平已升到语音段 -8~-14dBFS, 远高于当初的 -27dBFS 目标, 那个 AGC 的
 *   增益恒被钳在 1.0 (只放大不衰减), 于是**只对低电平的噪声帧开火**, 在相邻 20ms 帧之间制造
 *   ±16dB 的开关式跳变, 反而把录音质量做坏了 —— 已整体删除, 上行回归原样上送。
 *
 * 换句话说: 上行要不要增益取决于**当时实测的链路电平**, 不能凭这条注释里的历史数字直接下结论;
 * 真要再开, 先按 AsrAudioDumper 落一份原始 WAV 量一遍。
 *
 * 做法:
 * 1. 逐帧算 RMS;
 * 2. 用「向下快、向上极慢」的跟踪器估噪声底 (最小值跟踪, 标准做法): 真实电平低于噪声底时几帧内
 *    就跟下去, 高于时几乎不动 —— 保证语音不会把噪声底自己抬起来;
 * 3. 只有帧 RMS 明显高于噪声底 ([activeFactor] 倍) 才认为是「可能有人在说话」, 才放大;
 *    否则增益回落 1.0 —— 纯静音/底噪原样送入, 不会被放大成假语音;
 * 4. 增益本身做「快起慢落」平滑, 避免逐帧跳变造成削波/抽吸。
 *
 * 只放大不衰减: 电平本来就够大时增益钳在 1.0 (衰减没有意义, 反而可能把 VAD 推回门限以下)。
 */
class GainNormalizer(
    /** 目标帧 RMS (16bit 刻度), 1500 ≈ -27dBFS: 明显高于 VAD 能量门限, 又留足余量不削波 */
    private val targetRms: Double = 1500.0,
    /** 增益上限, 覆盖比实测更低一档的电平 */
    private val maxGain: Double = 100.0,
    /** 帧 RMS 高于噪声底多少倍才认为「可能有人说话」 */
    private val activeFactor: Double = 2.5
) {

    private companion object {
        /**
         * 噪声底门限下限: 噪声底被压到贴近 0 时, 一点量化抖动也会显得「远高于噪声底」而被放大。
         * 实测底噪帧 RMS 中位数就有 1.8~2.3, 取 1.0 是安全的。
         */
        const val MIN_GATE_RMS = 1.0

        /** 噪声底跟踪: 变安静时快跟随 (时间常数约 2 帧 = 40ms) */
        const val NOISE_TRACK_DOWN = 0.5

        /** 噪声底跟踪: 变吵时几乎不动 (时间常数约 2000 帧 = 40s) */
        const val NOISE_TRACK_UP = 0.0005

        /** 增益平滑: 快起 —— 开口后两三帧内就拿到增益, 不拖慢 VAD 的 onset 判定 */
        const val GAIN_ATTACK = 0.6

        /** 增益平滑: 慢落 —— 句尾不突变 */
        const val GAIN_RELEASE = 0.15
    }

    /** 噪声底 (帧 RMS); <= 0 表示尚未建立 */
    private var noiseFloorRms = 0.0

    /** 当前平滑后的增益 */
    private var gain = 1.0

    /** 最近一帧的原始 RMS (仅用于日志) */
    var lastRms = 0.0
        private set

    /** 最近一帧实际施加的增益 (仅用于日志) */
    var lastGain = 1.0
        private set

    /**
     * 就地处理一帧 PCM16 数据 (长度应与 VAD 帧长一致)
     */
    fun process(frame: ShortArray) {
        lastRms = rms(frame)
        updateNoiseFloor(lastRms)

        val want = desiredGain(lastRms)
        gain += (want - gain) * (if (want > gain) GAIN_ATTACK else GAIN_RELEASE)
        lastGain = gain

        if (gain <= 1.0) return
        for (i in frame.indices) {
            val v = frame[i] * gain
            frame[i] = when {
                v > Short.MAX_VALUE -> Short.MAX_VALUE
                v < Short.MIN_VALUE -> Short.MIN_VALUE
                else -> v.toInt().toShort()
            }
        }
    }

    /**
     * 重新开始收敛 (噪声底归零, 下一帧重建)
     */
    fun reset() {
        noiseFloorRms = 0.0
        gain = 1.0
        lastRms = 0.0
        lastGain = 1.0
    }

    private fun desiredGain(rms: Double): Double {
        if (rms <= 0.0) return 1.0
        // 噪声底还没建立 (第一帧): 先不动, 等后续帧把它压下来
        if (noiseFloorRms <= 0.0) return 1.0
        val gate = max(noiseFloorRms, MIN_GATE_RMS) * activeFactor
        if (rms < gate) return 1.0
        return (targetRms / rms).coerceIn(1.0, maxGain)
    }

    private fun updateNoiseFloor(rms: Double) {
        if (noiseFloorRms <= 0.0) {
            noiseFloorRms = rms
            return
        }
        val alpha = if (rms < noiseFloorRms) NOISE_TRACK_DOWN else NOISE_TRACK_UP
        noiseFloorRms += (rms - noiseFloorRms) * alpha
    }

    private fun rms(frame: ShortArray): Double {
        var sum = 0.0
        for (s in frame) sum += s.toDouble() * s
        return sqrt(sum / frame.size)
    }
}
