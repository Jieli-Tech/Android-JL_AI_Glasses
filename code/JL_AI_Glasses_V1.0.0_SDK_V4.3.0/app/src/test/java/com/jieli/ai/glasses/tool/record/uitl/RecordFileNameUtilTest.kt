package com.jieli.ai.glasses.tool.record.uitl

import com.jieli.ai.glasses.data.model.record.RecordType
import com.jieli.bluetooth.utils.HealthUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RecordFileNameUtil 的单元测试
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/10/14
 * note: 守的是**查询与下载两条链路口径一致**这条：同一套文件名在「查设备端有哪些新录音」和
 *       「下载完落库」里各解析一次，任何一边单独改动都会让同一条录音认得出却存不下（或反过来）。
 *       命名规范见 docs/record-file-8dot3-naming-spec.md。
 */
class RecordFileNameUtilTest {

    /* ---------------------------------------- *
     * 类型判定
     * ---------------------------------------- */

    @Test
    fun getRecordType_liveAndCall() {
        assertEquals(RecordType.LIVE_RECORDING, RecordFileNameUtil.getRecordType("L0IDEFXX.ops"))
        assertEquals(RecordType.CALL_RECORDING, RecordFileNameUtil.getRecordType("C0IDEFXX.ops"))
    }

    @Test
    fun getRecordType_isCaseInsensitive() {
        // FAT 8.3 文件名不区分大小写，设备可能给任意大小写
        assertEquals(RecordType.LIVE_RECORDING, RecordFileNameUtil.getRecordType("l0idefxx.ops"))
        assertEquals(RecordType.CALL_RECORDING, RecordFileNameUtil.getRecordType("c0idefxx.ops"))
    }

    @Test
    fun getRecordType_unknownForOtherOrShortNames() {
        assertEquals(RecordType.UNKNOWN, RecordFileNameUtil.getRecordType("X0IDEFXX.ops"))
        // 文件名体不足 8 字节（"L0IDEF" 只有 6）
        assertEquals(RecordType.UNKNOWN, RecordFileNameUtil.getRecordType("L0IDEF"))
        assertEquals(RecordType.UNKNOWN, RecordFileNameUtil.getRecordType(""))
        assertEquals(RecordType.UNKNOWN, RecordFileNameUtil.getRecordType(null))
    }

    /* ---------------------------------------- *
     * 文件名判定
     * ---------------------------------------- */

    @Test
    fun isRecordFile_acceptsBothTypes() {
        assertTrue(RecordFileNameUtil.isRecordFile("L0IDEFXX.ops"))
        assertTrue(RecordFileNameUtil.isRecordFile("C0IDEFXX.ops"))
        assertTrue(RecordFileNameUtil.isRecordFile("l0idefxx.OPS"))
    }

    @Test
    fun isRecordFile_rejectsWrongSuffixOrShape() {
        // 其它类型文件（相册/录像）不该被当成录音
        assertFalse(RecordFileNameUtil.isRecordFile("L0IDEFXX.rec"))
        assertFalse(RecordFileNameUtil.isRecordFile("L0IDEFXX.wav"))
        // 缺后缀 / 文件名体不足 8 字节
        assertFalse(RecordFileNameUtil.isRecordFile("L0IDEFXX"))
        assertFalse(RecordFileNameUtil.isRecordFile("L0IDEF.ops"))
        assertFalse(RecordFileNameUtil.isRecordFile(null))
    }

    /* ---------------------------------------- *
     * 时间戳解析
     * ---------------------------------------- */

    @Test
    fun getDevRecordFileTimeStamp_matchesSpecExample() {
        // docs/record-file-8dot3-naming-spec.md §6: 2026-08-27 15:52:53 -> 0x4236FD35 -> "0IDEFXX"
        assertEquals(
            HealthUtil.intToTime(0x4236FD35),
            RecordFileNameUtil.getDevRecordFileTimeStamp("L0IDEFXX.ops")
        )
    }

    @Test
    fun getDevRecordFileTimeStamp_fromRealDeviceFile() {
        // 真机日志里的那条：L0IHBAA1.ops -> 0x429B41C9 -> 2026-10-13 20:07:09
        assertEquals(
            HealthUtil.intToTime(0x429B41C9),
            RecordFileNameUtil.getDevRecordFileTimeStamp("L0IHBAA1.ops")
        )
    }

    /**
     * 非法字符必须落到 -1，不能"解出一个假时间"
     *
     * `HealthUtil.intToTime(-1)` 不抛异常：它按位段把 -1 解成 2073/2074 年的一天。早先的实现
     * 直接把 decode 失败的 -1 喂进去，于是坏文件名会带着一个未来时间戳落库。
     */
    @Test
    fun getDevRecordFileTimeStamp_invalidName_returnsMinusOne() {
        assertEquals(-1L, RecordFileNameUtil.getDevRecordFileTimeStamp("L0IDEF!X.ops"))
        assertEquals(-1L, RecordFileNameUtil.getDevRecordFileTimeStamp("L0IDEF.ops"))
        assertEquals(-1L, RecordFileNameUtil.getDevRecordFileTimeStamp(null))
    }

    /* ---------------------------------------- *
     * 本地展示名（= 本地文件名）
     * ---------------------------------------- */

    @Test
    fun displayPrefixOf_byType() {
        assertEquals("现场录音", RecordFileNameUtil.displayPrefixOf(RecordType.LIVE_RECORDING))
        assertEquals("通话录音", RecordFileNameUtil.displayPrefixOf(RecordType.CALL_RECORDING))
    }

    /**
     * 序号按类型分开管理，靠前缀区分；扫描目录时拿到的是**文件名**（带扩展名）
     */
    @Test
    fun parseDisplayIndex_fromNameAndFileName() {
        assertEquals(1, RecordFileNameUtil.parseDisplayIndex("现场录音-1", "现场录音"))
        assertEquals(1, RecordFileNameUtil.parseDisplayIndex("现场录音-1.wav", "现场录音"))
        assertEquals(12, RecordFileNameUtil.parseDisplayIndex("通话录音-12.srt", "通话录音"))
        assertEquals(0, RecordFileNameUtil.parseDisplayIndex("现场录音-0.wav", "现场录音"))
    }

    @Test
    fun parseDisplayIndex_rejectsMismatchOrMalformed() {
        // 前缀不对（通话录音不该算进现场录音的序号）
        assertNull(RecordFileNameUtil.parseDisplayIndex("通话录音-3.wav", "现场录音"))
        // 用户改过名的文件不参与序号计算
        assertNull(RecordFileNameUtil.parseDisplayIndex("会议记录.wav", "现场录音"))
        assertNull(RecordFileNameUtil.parseDisplayIndex("现场录音", "现场录音"))
        assertNull(RecordFileNameUtil.parseDisplayIndex("现场录音-", "现场录音"))
        assertNull(RecordFileNameUtil.parseDisplayIndex(null, "现场录音"))
    }

    /**
     * 非法字符要清洗掉 —— 直接当文件名会创建失败
     */
    @Test
    fun sanitizeFileName_replacesIllegalChars() {
        assertEquals("会议_记录", RecordFileNameUtil.sanitizeFileName("会议/记录"))
        assertEquals("a_b_c_d_e_f_g_h_i", RecordFileNameUtil.sanitizeFileName("a/b:c*d?e\"f<g>h|i"))
        // 反斜杠也是非法字符
        assertEquals("a_b", RecordFileNameUtil.sanitizeFileName("a\\b"))
    }

    @Test
    fun sanitizeFileName_trimsAndFallsBack() {
        assertEquals("会议记录", RecordFileNameUtil.sanitizeFileName("  会议记录  "))
        // 全空/全非法到空时要有兜底名，否则会推出 ".wav" 这种隐藏文件
        assertEquals("record", RecordFileNameUtil.sanitizeFileName("   "))
        assertEquals("record", RecordFileNameUtil.sanitizeFileName(""))
    }
}
