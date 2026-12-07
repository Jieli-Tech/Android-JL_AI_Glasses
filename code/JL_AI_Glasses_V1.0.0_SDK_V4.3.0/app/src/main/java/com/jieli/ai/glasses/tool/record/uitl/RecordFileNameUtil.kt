package com.jieli.ai.glasses.tool.record.uitl

import com.jieli.ai.glasses.data.model.record.RecordType
import com.jieli.bluetooth.utils.HealthUtil
import com.jieli.bluetooth.utils.JL_Log

/**
 * 设备录音文件名工具
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/10/14
 * note: 命名规范见 `docs/record-file-8dot3-naming-spec.md` —— 文件名体 8 字节 = 类型(1) + base36
 *       时间戳(7)，扩展名 3 字节。
 *
 *       「查设备端有哪些新录音」（QueryRecordFileTask）与「下载完落库」（TransferRecordFileTask）
 *       两条链路解析的是同一套文件名，口径必须一致 —— 任何一边单独改都会让同一条录音在查询时
 *       认得出、落库时认不出（或反过来），所以集中在这里，别再各写一份。
 */
object RecordFileNameUtil {

    private const val TAG = "RecordFileNameUtil"

    /* ---------------------------------------- *
     * 文件名常量
     * ---------------------------------------- */

    /** 现场录音类型字节 */
    private const val PREFIX_LIVE = "L"

    /** 通话录音类型字节 */
    private const val PREFIX_CALL = "C"

    /** 录音文件后缀 */
    private const val SUFFIX_REC = ".ops"

    /** 设备端查询录音列表用的前缀过滤 */
    val RECORD_PREFIXES = listOf(PREFIX_LIVE, PREFIX_CALL)

    private const val PREFIX_LENGTH = 1
    private const val SUFFIX_LENGTH = 4
    private const val TIMESTAMP_BASE36_LENGTH = 7

    /** 文件名体长度（类型 + 时间戳），不含扩展名 */
    private const val NAME_BODY_LENGTH = PREFIX_LENGTH + TIMESTAMP_BASE36_LENGTH

    private const val BASE36 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"

    /* ---------------------------------------- *
     * 本地展示名（= 本地文件名）
     * ---------------------------------------- */

    /** 现场录音展示名前缀 */
    private const val DISPLAY_PREFIX_LIVE = "现场录音"

    /** 通话录音展示名前缀 */
    private const val DISPLAY_PREFIX_CALL = "通话录音"

    /** 不能出现在文件名里的字符（FAT / Android 上直接创建失败） */
    private const val ILLEGAL_FILE_CHARS = "/\\:*?\"<>|"

    /** 清洗后名字为空时的兜底 */
    private const val FALLBACK_FILE_NAME = "record"

    /**
     * 某类型的展示名前缀（现场录音 / 通话录音）
     */
    fun displayPrefixOf(type: RecordType): String =
        if (type == RecordType.CALL_RECORDING) DISPLAY_PREFIX_CALL else DISPLAY_PREFIX_LIVE

    /**
     * 从「现场录音-N」这样的名字（或 `现场录音-N.wav` 这样的文件名）里解析出 N
     *
     * 前缀不匹配或没有数字返回 null。序号按类型分开管理，靠前缀区分。
     */
    fun parseDisplayIndex(name: String?, prefix: String): Int? {
        if (name == null || !name.startsWith(prefix)) return null
        val dash = name.lastIndexOf('-')
        if (dash < 0 || dash == name.length - 1) return null
        val digits = name.substring(dash + 1).takeWhile { it.isDigit() }
        return digits.toIntOrNull()
    }

    /**
     * 展示名 → 安全的文件名主体
     *
     * 用户可能输入 `/`、`:` 等非法字符，直接当文件名会创建失败。
     * **所有本地路径推导都必须走这里**，否则「文件名 = f(展示名)」这条不变式就断了
     * （同一个展示名会推出两个不同的路径）。
     */
    fun sanitizeFileName(displayName: String): String {
        val safe = displayName
            .map { if (ILLEGAL_FILE_CHARS.indexOf(it) >= 0) '_' else it }
            .joinToString("")
            .trim()
        return safe.ifEmpty { FALLBACK_FILE_NAME }
    }

    /* ---------------------------------------- *
     * 设备端文件名解析
     * ---------------------------------------- */

    /**
     * 是否形如 `L0IDEFXX.ops` / `C0IDEFXX.ops` 的设备录音文件
     */
    fun isRecordFile(fileName: String?): Boolean {
        if (fileName == null || fileName.length < NAME_BODY_LENGTH + SUFFIX_LENGTH) {
            return false
        }
        if (!hasRecordPrefix(fileName)) {
            return false
        }
        return fileName.regionMatches(
            fileName.length - SUFFIX_LENGTH, SUFFIX_REC, 0, SUFFIX_LENGTH, ignoreCase = true
        )
    }

    /**
     * 录音类型：`L` 开头为 [RecordType.LIVE_RECORDING]，`C` 开头为 [RecordType.CALL_RECORDING]，
     * 其余（含名字太短）为 [RecordType.UNKNOWN]
     */
    fun getRecordType(fileName: String?): RecordType {
        if (fileName == null || fileName.length < NAME_BODY_LENGTH) {
            return RecordType.UNKNOWN
        }
        return when {
            fileName[0].equals(PREFIX_LIVE[0], ignoreCase = true) -> RecordType.LIVE_RECORDING
            fileName[0].equals(PREFIX_CALL[0], ignoreCase = true) -> RecordType.CALL_RECORDING
            else -> RecordType.UNKNOWN
        }
    }

    /**
     * 从文件名解析设备录音时间戳（毫秒）；解析失败返回 -1
     */
    fun getDevRecordFileTimeStamp(fileName: String?): Long {
        if (fileName == null || fileName.length < NAME_BODY_LENGTH) {
            return -1
        }
        val timeStampBase36 = fileName.substring(PREFIX_LENGTH, NAME_BODY_LENGTH)
        val protocolTime = decodeTimestamp36(timeStampBase36)
        // 必须先判非法：decodeTimestamp36 失败返回 -1，而 HealthUtil.intToTime(-1) 不抛异常，
        // 它会按位段解出一个 2074 年的假时间 —— 不拦就会被当成合法时间戳落库
        if (protocolTime < 0) {
            JL_Log.w(TAG, "getDevRecordFileTimeStamp", "解析设备录音时间戳失败: $fileName")
            return -1
        }
        return try {
            HealthUtil.intToTime(protocolTime.toInt())
        } catch (e: NumberFormatException) {
            JL_Log.w(TAG, "getDevRecordFileTimeStamp", "解析设备录音时间戳失败: $fileName")
            -1
        }
    }

    /**
     * 7 位 base36 时间戳转回协议时间戳；非法字符或超范围返回 -1
     */
    private fun decodeTimestamp36(s: String): Long {
        var v = 0L
        for (c in s.uppercase()) {
            val d = BASE36.indexOf(c)
            if (d < 0) return -1L
            v = v * 36 + d
            if (v > 0xFFFFFFFFL) return -1L
        }
        return v
    }

    private fun hasRecordPrefix(fileName: String): Boolean {
        val prefix = fileName[0]
        return prefix.equals(PREFIX_LIVE[0], ignoreCase = true) ||
                prefix.equals(PREFIX_CALL[0], ignoreCase = true)
    }
}
