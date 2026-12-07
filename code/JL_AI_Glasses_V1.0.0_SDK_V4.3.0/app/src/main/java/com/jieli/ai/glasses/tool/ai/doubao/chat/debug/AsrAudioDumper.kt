package com.jieli.ai.glasses.tool.ai.doubao.chat.debug

import com.jieli.ai.glasses.GlassesApplication
import com.jieli.bluetooth.utils.JL_Log
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * AsrAudioDumper - 把送 ASR 的 PCM 原样落盘为 WAV (仅排查用)
 *
 * 为什么需要: 服务端返回 `text=""` 且无 `utterances` 时, 日志只能证明「链路送达了 N 秒音频」,
 * 无法区分下面这三种情况 —— 它们在频谱上完全不一样, 但只有拿到 PCM 才看得出来:
 * - 人声本身就轻, 服务端判成无效语音;
 * - 录进去的是噪声 / 上一轮 TTS 残留(开麦紧接播放结束时尤其可疑);
 * - 解码出来的根本是错位/损坏数据。
 *
 * 落盘内容与交给 `AudioStreamRecognition.sendAudio` 的字节**完全一致** (含端点时补的那包静音),
 * 也就是**设备解码后的原始 PCM** —— 上行链路不做任何增益, 所以 dump 的意义就在于
 * 「等于 ASR 实际收到的字节」, 听到的即设备端真实采到的环境声。
 * 不含 [com.jieli.ai.glasses.tool.ai.doubao.chat.vad.GainNormalizer] 的增益 —— 那一份只作用于
 * VAD 的副本, 从不改上行数据。
 *
 * 所有 I/O 异常都只记日志不外抛: 这是排查工具, 不能连累对话主链路。
 * 写入走 [RandomAccessFile] 的小块 write, 不阻塞上行。
 *
 * 除 WAV 外, 每轮还会落一个同名 `.log` 备注文件 ([note]): 只拿到音频还判不出「漏字/识别不到」
 * 是端点提前掐断、电平不够还是音频本身有问题, 必须把这一轮的端点原因、VAD 时间线、ASR 最终文本
 * 与音频对齐 —— 音频里只能听出「说到哪停了」, 听不出「为什么停」。
 *
 * 同时落一份设备推送过来的**原始 OPUS** ([appendOpus], 与 WAV 同名、后缀 `.ops`):
 * WAV 是「解码之后送 ASR 的字节」, 只能证明 App 送出去的是什么; 要判断问题出在
 * 设备推送、BLE 传输还是解码环节, 必须有一份**解码前**的源数据与之对齐 —— 两份文件同名成对
 * (`asr_s<会话ID>_r<轮次ID>_<时间戳>.wav` / `.ops`), 可以逐帧比。
 *
 * 文件位置: `Android/data/<包名>/files/asr_dump/asr_s<会话ID>_r<轮次ID>_<时间戳>.wav`
 *          (备注文件为同名的 `.wav.log`, 设备 OPUS 为同名的 `.ops`)
 *
 * 落盘会**跨轮累积**, 所以每轮 [start] 时按 [maxKeptRounds] / [maxKeptDays] 淘汰旧轮次 (见 [prune])。
 * 落的内容是用户真实语音, 不能无限留在机器上 —— 排查结束记得把开关关掉
 * (`AIChatManager.DUMP_ASR_AUDIO`), 保留策略只是兜底, 不是可以一直开着的理由。
 */
class AsrAudioDumper(
    private val dirName: String = "asr_dump",
    /** 最多保留多少轮 (一个 wav + 同名 log/ops 算一轮), 超出后从最旧的开始删 */
    private val maxKeptRounds: Int = 200,
    /** 最多保留多少天, 超过该天数的轮次即使没超数量上限也删 */
    private val maxKeptDays: Int = 3
) {

    private companion object {
        const val TAG = "AsrAudioDumper"

        /** PCM WAV 头长度固定 44 字节 */
        const val HEADER_BYTES = 44

        const val SAMPLE_RATE = 16000
        const val CHANNELS = 1
        const val BITS_PER_SAMPLE = 16

        const val TIME_PATTERN = "MMdd_HHmmss_SSS"

        /** 备注行的时间戳格式 (取自 startTime, 与文件名同一时刻为基准) */
        const val NOTE_TIME_PATTERN = "HH:mm:ss.SSS"

        const val WAV_SUFFIX = ".wav"
        const val LOG_SUFFIX = ".wav.log"

        /** 设备推送的原始 OPUS 后缀 (与 wav 同名, 同目录) */
        const val OPUS_SUFFIX = ".ops"

        const val MILLIS_PER_DAY = 24L * 60 * 60 * 1000
    }

    private var file: RandomAccessFile? = null
    private var path = ""

    /**
     * 设备推送的原始 OPUS 侧文件 (与 [path] 同名、后缀 [OPUS_SUFFIX])
     *
     * 与 WAV 同一轮、同生命周期: [start] 一起开, [finish] 一起收尾。
     * 内容是**解码前**的原始字节, 用于与送 ASR 的 WAV 对齐排查 (见类注释)。
     */
    private var opusFile: RandomAccessFile? = null
    private var opusPath = ""
    private var opusBytes = 0L

    /**
     * 备注文件路径
     *
     * 与 [path] 分开维护: 端点触发时会 [finish] 掉 WAV, 但 ASR 的最终文本要等末包上送之后才回来,
     * 那时也得能写进本轮备注 —— 所以本值要活到下一轮 [start] 才清。
     */
    private var notePath = ""

    /** 已写入的 PCM 字节数 (不含 WAV 头) */
    private var dataBytes = 0L

    /**
     * 开始记录新一轮
     *
     * 上一轮未收尾的文件会先被 [finish] 掉, 所以本方法可无条件调用。
     *
     * @param sessionID 设备会话ID (仅用于文件名)
     * @param roundID   轮次ID (仅用于文件名)
     */
    @Synchronized
    fun start(sessionID: Int, roundID: Int) {
        // 先断开上一轮的备注: 本轮文件建不出来时, 后续 note 也不能落到上一轮的文件里
        notePath = ""
        finish()
        // 在开新文件之前淘汰旧轮次: 此刻没有文件在写, 删谁都安全
        val removed = prune()
        val target = createFile(sessionID, roundID) ?: return
        try {
            val raf = RandomAccessFile(target, "rw")
            raf.setLength(0)
            // 先占位 WAV 头, 收尾时按真实长度回填
            raf.write(ByteArray(HEADER_BYTES))
            file = raf
            path = target.absolutePath
            dataBytes = 0L
            notePath = logPathOf(path)
            // 文件名带毫秒时间戳, 正常不会撞; 万一撞上就清掉重写, 别把两轮的备注串在一起
            deleteQuietly(notePath)
            openOpus(target.absolutePath)
            note("start", "session=$sessionID, round=$roundID, file=$path, opus=$opusPath")
            if (removed > 0) {
                note("prune", "deleted $removed old files, keep <= $maxKeptRounds rounds / $maxKeptDays days")
            }
            JL_Log.d(TAG, "start", "dump to $path, session=$sessionID, round=$roundID, pruned=$removed")
        } catch (t: Throwable) {
            JL_Log.w(TAG, "start", "open ${target.absolutePath} failed: $t")
        }
    }

    /**
     * 打开本轮的设备 OPUS 侧文件（与 WAV 同名的 `.ops`）
     *
     * 打不开只记日志: WAV 侧照常录, 不影响主链路（只是这一轮没有可比对的源数据）。
     */
    private fun openOpus(wavPath: String) {
        opusPath = ""
        opusBytes = 0L
        val target = wavPath.removeSuffix(WAV_SUFFIX) + OPUS_SUFFIX
        try {
            val raf = RandomAccessFile(target, "rw")
            raf.setLength(0)
            opusFile = raf
            opusPath = target
        } catch (t: Throwable) {
            JL_Log.w(TAG, "openOpus", "open $target failed: $t")
        }
    }

    /**
     * 追加一条本轮备注 (写入同名 `.log`)
     *
     * 与音频分开落盘、且**逐条 append**: 端点原因、VAD 时间线、ASR 最终文本是在不同时刻产生的
     * (ASR 文本甚至晚于 WAV 收尾), 攒到最后一次性写会丢事件顺序、也容易漏掉收尾之后的那几条。
     *
     * @param key 备注键, 建议用 `模块.事件` 形式 (如 `vad.end` / `endpoint` / `asr.final`)
     * @param value 备注内容
     */
    @Synchronized
    fun note(key: String, value: Any?) {
        val target = notePath
        if (target.isEmpty()) return
        try {
            val stamp = SimpleDateFormat(NOTE_TIME_PATTERN, Locale.US).format(Date())
            File(target).appendText("[$stamp] $key: $value\n")
        } catch (t: Throwable) {
            JL_Log.w(TAG, "note", "write $target failed: $t")
        }
    }

    /**
     * 追加一片 PCM (与送 ASR 的字节保持一致)
     *
     * @return true = 已写入; false = 没写(本轮没开文件 / 已 [finish] 收尾 / 写失败)。
     *         调用方据此把「送出去了但没落盘」的偏差也记进备注 —— 本类的意义就是「落盘 = 送 ASR」,
     *         任何一边不成立都要留下痕迹(见 `ChatClient.writeAudio` 的收尾竞态)。
     */
    @Synchronized
    fun append(pcm: ByteArray): Boolean {
        val raf = file ?: return false
        if (pcm.isEmpty()) return false
        return try {
            raf.write(pcm)
            dataBytes += pcm.size
            true
        } catch (t: Throwable) {
            JL_Log.w(TAG, "append", "write $path failed: $t")
            closeQuietly()
            false
        }
    }

    /**
     * 追加一片设备推送过来的原始 OPUS (解码之前的那份字节)
     *
     * 与 [append] 分开落两个文件: 这里写的是设备**推**过来的源数据, [append] 写的是解码后
     * **送 ASR** 的数据。两份同名不同后缀, 出问题时可以定位到「设备推送 / BLE 传输 / 解码」哪一环。
     *
     * 未开启落盘(本对象只在 dump 开关打开时创建)或设备偶发直给 PCM 时, 本方法不会被调用。
     */
    @Synchronized
    fun appendOpus(opus: ByteArray) {
        val raf = opusFile ?: return
        if (opus.isEmpty()) return
        try {
            raf.write(opus)
            opusBytes += opus.size
        } catch (t: Throwable) {
            JL_Log.w(TAG, "appendOpus", "write $opusPath failed: $t")
            closeOpusQuietly()
        }
    }

    /**
     * 收尾: 回填 WAV 头并关闭
     *
     * 本轮一帧音频都没收到时删除空文件, 避免刷出一堆 44 字节的无效文件。
     * 备注文件不在这里关闭 —— 之后的 ASR 最终文本还要写进去 (见 [notePath])。
     *
     * @return 落盘文件字节数 (含头); 未记录/已删除时为 0
     */
    @Synchronized
    fun finish(): Long {
        val raf = file ?: return 0L
        file = null
        val bytes = dataBytes
        dataBytes = 0L
        val savedPath = path
        path = ""
        if (bytes <= 0L) {
            closeQuietly(raf)
            deleteQuietly(savedPath)
            // 音频没留下, 同一轮的备注与设备 OPUS 也没有对照物, 一并删掉
            deleteQuietly(notePath)
            notePath = ""
            finishOpus(keep = false)
            return 0L
        }
        return try {
            raf.seek(0)
            raf.write(buildHeader(bytes))
            val total = raf.length()
            raf.close()
            JL_Log.i(TAG, "finish", "saved $total bytes (pcm=$bytes) to $savedPath")
            note("wav", "finalized pcm=$bytes bytes (${bytes / 32}ms audio)")
            finishOpus(keep = true)
            total
        } catch (t: Throwable) {
            JL_Log.w(TAG, "finish", "finalize $savedPath failed: $t")
            closeQuietly(raf)
            // 收尾失败也把已收到的 OPUS 保下来: 它正是排查要用的源数据
            finishOpus(keep = true)
            0L
        }
    }

    /**
     * 收尾设备 OPUS 侧文件
     *
     * @param keep true = 保留非空文件 (与 WAV 成对); false = 本轮无音频, 一并删掉
     */
    private fun finishOpus(keep: Boolean) {
        val raf = opusFile ?: return
        opusFile = null
        val bytes = opusBytes
        val savedPath = opusPath
        opusBytes = 0L
        opusPath = ""
        closeQuietly(raf)
        if (!keep || bytes <= 0L) {
            deleteQuietly(savedPath)
            return
        }
        JL_Log.i(TAG, "finishOpus", "saved $bytes bytes (device opus) to $savedPath")
        note("opus", "device opus finalized bytes=$bytes")
    }

    /**
     * 构造 44 字节 PCM WAV 头 (小端)
     */
    private fun buildHeader(pcmBytes: Long): ByteArray {
        val byteRate = SAMPLE_RATE * CHANNELS * BITS_PER_SAMPLE / 8
        val blockAlign = CHANNELS * BITS_PER_SAMPLE / 8
        val buf = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        // RIFF chunk 大小 = 文件总长 - 8 = 36 + PCM 数据长度
        buf.putInt((36L + pcmBytes).toInt())
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)                                  // Subchunk1Size: PCM 固定 16
        buf.putShort(1)                                 // AudioFormat: 1 = PCM
        buf.putShort(CHANNELS.toShort())
        buf.putInt(SAMPLE_RATE)
        buf.putInt(byteRate)
        buf.putShort(blockAlign.toShort())
        buf.putShort(BITS_PER_SAMPLE.toShort())
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(pcmBytes.toInt())
        return buf.array()
    }

    /**
     * 淘汰旧轮次的落盘文件, 返回删除的文件数
     *
     * 两条规则, 命中任一即删:
     * - 按修改时间倒序后, 排名超过 [maxKeptRounds] 的轮次;
     * - 修改时间早于 [maxKeptDays] 天的轮次。
     *
     * 以 `.wav` 为一轮的代表, 同名的 `.wav.log` 跟着它一起删; 另外单独清理没有对应 wav 的
     * 孤儿 log (wav 在空文件分支里被删过、或 wav 从未建成)。
     *
     * 只在 [start] 里、开新文件之前调用: 本实例此刻没有文件在写。别的实例(如测试路径另建的
     * dumper)可能正在录, 但它那份刚写过、mtime 最新, 既排不到数量阈值之外、也超不过天数阈值,
     * 所以不会被误删。
     *
     * 单个文件删不掉(被占用等)只跳过, 不影响后续。
     */
    private fun prune(): Int {
        val dir = dumpDir() ?: return 0
        val files = try {
            dir.listFiles()
        } catch (t: Throwable) {
            JL_Log.w(TAG, "prune", "list ${dir.absolutePath} failed: $t")
            null
        } ?: return 0
        if (files.isEmpty()) return 0
        val cutoff = System.currentTimeMillis() - maxKeptDays * MILLIS_PER_DAY

        var deleted = 0
        // 只按 wav 排序计数: 一轮一个 wav, log 与 ops 是它的附属
        files.filter { it.isFile && it.name.endsWith(WAV_SUFFIX) }
            .sortedByDescending { it.lastModified() }
            .forEachIndexed { index, wav ->
                val expired = index >= maxKeptRounds || wav.lastModified() < cutoff
                if (!expired) return@forEachIndexed
                if (deleteQuietly(wav.absolutePath)) deleted++
                if (deleteQuietly(logPathOf(wav.absolutePath))) deleted++
                if (deleteQuietly(opusPathOf(wav.absolutePath))) deleted++
            }
        // 孤儿文件: 对应的 wav 已经不在(或从未生成), 只按时间清
        files.filter {
            it.isFile && (it.name.endsWith(LOG_SUFFIX) || it.name.endsWith(OPUS_SUFFIX))
                    && it.lastModified() < cutoff
        }.forEach { if (deleteQuietly(it.absolutePath)) deleted++ }

        if (deleted > 0) {
            JL_Log.i(
                TAG, "prune",
                "deleted $deleted expired files (keep <= $maxKeptRounds rounds / $maxKeptDays days)"
            )
        }
        return deleted
    }

    /**
     * 某个 wav 对应的备注文件路径 (两者总是同名成对出现)
     */
    private fun logPathOf(wavPath: String): String = "$wavPath.log"

    /**
     * 某个 wav 对应的设备 OPUS 路径 (两者总是同名、只差后缀)
     */
    private fun opusPathOf(wavPath: String): String =
        wavPath.removeSuffix(WAV_SUFFIX) + OPUS_SUFFIX

    /**
     * 落盘目录 (不存在时创建); 不可用时返回 null
     */
    private fun dumpDir(): File? {
        return try {
            val root = GlassesApplication.application.getExternalFilesDir(null) ?: run {
                JL_Log.w(TAG, "dumpDir", "external files dir unavailable.")
                return null
            }
            val dir = File(root, dirName)
            if (!dir.exists() && !dir.mkdirs()) {
                JL_Log.w(TAG, "dumpDir", "mkdir ${dir.absolutePath} failed.")
                return null
            }
            dir
        } catch (t: Throwable) {
            JL_Log.w(TAG, "dumpDir", "resolve dir failed: $t")
            null
        }
    }

    private fun createFile(sessionID: Int, roundID: Int): File? {
        return try {
            val dir = dumpDir() ?: return null
            val stamp = SimpleDateFormat(TIME_PATTERN, Locale.US).format(Date())
            File(dir, "asr_s${sessionID}_r${roundID}_$stamp.wav")
        } catch (t: Throwable) {
            JL_Log.w(TAG, "createFile", "create failed: $t")
            null
        }
    }

    private fun closeQuietly(raf: RandomAccessFile) {
        try {
            raf.close()
        } catch (_: Throwable) {
        }
    }

    private fun closeQuietly() {
        val raf = file
        file = null
        path = ""
        dataBytes = 0L
        if (raf != null) closeQuietly(raf)
        // OPUS 侧一并收尾(保留已收到的源数据): 否则后续 finish() 会因 file==null 提前返回, 这个文件永不关闭
        finishOpus(keep = true)
    }

    /**
     * 关闭 OPUS 侧文件句柄但**不删文件**([appendOpus] 写失败时用, 已写入的部分留着)
     */
    private fun closeOpusQuietly() {
        val raf = opusFile ?: return
        opusFile = null
        opusBytes = 0L
        opusPath = ""
        closeQuietly(raf)
    }

    /**
     * 删除文件, 失败只记日志; 返回是否真的删掉了
     */
    private fun deleteQuietly(target: String): Boolean {
        return try {
            File(target).delete()
        } catch (_: Throwable) {
            false
        }
    }
}
