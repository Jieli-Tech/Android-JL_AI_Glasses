package com.jieli.ai.glasses.tool.ai.doubao.chat.vad

import kotlin.math.max

/**
 * EnergyReleaseDetector - 「这一帧的能量已回落到说话时的水平之下」判据 (给本地 VAD 当句尾兜底)
 *
 * 为什么需要: WebRTC VAD 的 `isSpeech()` 是**锁存**语义 —— 一旦进入语音, 只有连续 [WebRtcVad]
 * 的 `silenceDurationMs` 帧被判成非语音才会翻回 false。实测 (2026-09-16) 在上行底噪抬高后的链路上
 * 这个条件永远凑不齐 (5 轮全部靠 `maxListenMillis` 20s 兜底), 而服务端返回的逐句时间轴显示用户
 * 那几轮只说了 1.1~1.4s —— 即「开口判得准、句尾判不出」。本类给出一条**完全不看 GMM 判决**的
 * 句尾判据。
 *
 * 判据: 维持一个**本轮语音电平**的参考值 [referenceRms] (快升慢降的峰值保持器), 当前帧 RMS 低于
 * 它的 [quietRatio] 倍即认为这一帧不是语音。
 *
 * 为什么是「相对本轮语音电平」而不是别的:
 * - **不是绝对阈值** —— 绝对阈值在 2026-09-10 已被证伪 (噪声 peakAmp≈268 与正常语音挤在同一区间)。
 *   这里的参考值取自**同一轮**的音频, 所以链路整体电平抬 20dB 也不改变结论, 这正是
 *   [GainNormalizer] 的噪声底跟踪器做不到的 (它 `NOISE_TRACK_UP` 慢到约 40s, 环境一吵就再跟不上)。
 * - **不是「近端/远端能量比」** —— 那是本类 2026-09-16 的初版实现, 实测在同一天 10:39 那 5 轮失败
 *   音频上**判据完全重叠**: 语音段内比值 p5 只有 1.6~8.0 (远端跟踪器会追到语音自己的波谷),
 *   而句尾静音段比值最高冲到 8.7~101.4 —— 没有任何门限能把两段分开, 5 轮触发延迟 +1.4~3.5s。
 *   换成峰值保持器后同一批数据: 语音段 RMS 200~8600、句尾静音段 RMS 1~70, 5 轮延迟 +1.06~1.78s。
 *   标定数据与脚本口径记在 [referenceRms] / [REF_SPIKE_CAP] 的注释里 —— **换链路/换固件后要重标**。
 *
 * 本类不持有音频数据, 只做判定; 逐帧调用一次 [update], **顺序敏感**(内部是逐帧递推)。
 */
class EnergyReleaseDetector(
    /**
     * 「已经不再是语音」的判定比例 —— 当前帧 RMS 低于参考电平的该比例即算安静
     *
     * 0.30 ≈ 低于参考 10.5dB。参考电平是「本轮说话时有多响」, 所以这个比例衡量的是「比说话时轻了多少」,
     * 与链路整体电平无关。调小 = 更不容易判安静 (更保守、更慢), 调大 = 更容易收尾 (更快、更易掐断)。
     */
    private val quietRatio: Double = 0.30
) {

    private companion object {
        /** 参考电平: 变响时快跟 (约 4 帧 = 80ms 到位), 别拖慢首音节的判定 */
        const val REF_RISE_ALPHA = 0.30

        /** 参考电平: 变轻时几乎不动 (时间常数约 1000 帧 = 20s) —— 本轮之内保持住「说话时有多响」 */
        const val REF_FALL_ALPHA = 0.001

        /**
         * 单帧能把参考电平抬到的倍数上限 (尖峰抑制)
         *
         * 参考电平若被一记关门/敲击顶到语音的十几倍, 后面正常说的话就全被算成「安静」, 会在句中掐断。
         * 限成 2 倍后: 持续说话仍然几帧内就追上真实语音电平 (真语音是连续多帧的), 而三五帧的瞬态顶不上去。
         * 实测 (2026-09-16 同一批音频): 在语音中间插入 3 帧 ×10 的瞬态, 触发时刻不变; 不加上限时会被提前。
         */
        const val REF_SPIKE_CAP = 2.0

        /** 参考电平下限 (RMS), 避免纯数字静音时判据贴在 0 上 */
        const val MIN_REF_RMS = 1.0
    }

    /**
     * 本轮语音电平的参考值 (帧 RMS)
     *
     * 快升慢降的峰值保持器 + 单帧抬升上限, 语义是「这一轮说话时大概有多响」。
     */
    private var referenceRms = 0.0

    /** 是否已用第一帧初始化过 (纯静音帧会让参考恒为 0, 不能靠 referenceRms<=0 判断) */
    private var initialized = false

    /**
     * 最近一帧相对参考电平的比值 (仅用于日志) —— 与 [quietRatio] 同口径, 小于它即判安静
     */
    var lastRatio = 0.0
        private set

    /**
     * 复位 (每轮拾音开头调用)
     */
    fun reset() {
        referenceRms = 0.0
        initialized = false
        lastRatio = 0.0
    }

    /**
     * 送入一帧的 RMS, 返回「这一帧是否已回落到说话时的水平之下」
     *
     * @param rms 帧 RMS (16bit 刻度, 与 [GainNormalizer.lastRms] 同一口径)
     * @return true 表示本帧不像语音 (句尾候选), false 表示仍在说话
     */
    fun update(rms: Double): Boolean {
        if (!initialized) {
            // 第一帧: 参考就从它起步, 比值天然是 1 → 判成「不是语音」
            initialized = true
            referenceRms = max(rms, MIN_REF_RMS)
        } else {
            val target = minOf(rms, referenceRms * REF_SPIKE_CAP)
            val alpha = if (target > referenceRms) REF_RISE_ALPHA else REF_FALL_ALPHA
            referenceRms += (target - referenceRms) * alpha
            if (referenceRms < MIN_REF_RMS) referenceRms = MIN_REF_RMS
        }
        lastRatio = rms / referenceRms
        return lastRatio < quietRatio
    }
}
