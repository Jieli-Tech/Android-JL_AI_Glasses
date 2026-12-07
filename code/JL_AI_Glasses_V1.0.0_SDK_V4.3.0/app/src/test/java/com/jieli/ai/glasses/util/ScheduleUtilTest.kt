package com.jieli.ai.glasses.util

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.Locale

/**
 * ScheduleUtil 的单元测试
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/16
 * note: 守的是**跨年补年份**这条: 不带年份时「1月3日」在次年看会以为是刚过去的那个 1 月 3 日, 而这条
 *       只在时间真的跨年时才看得出问题, 靠真机翻系统日期去试代价太大。
 */
class ScheduleUtilTest {

    private lateinit var defaultLocale: Locale

    @Before
    fun setUp() {
        defaultLocale = Locale.getDefault()
    }

    @After
    fun tearDown() {
        // 语言是进程级全局: 不还原会污染同一 JVM 里的其它用例
        Locale.setDefault(defaultLocale)
    }

    @Test
    fun formatScheduleTime_chinese() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        assertEquals(
            "04月30日 09:30",
            ScheduleUtil.formatScheduleTime(millisOf(2026, 4, 30, 9, 30), false, millisOf(2026, 9, 16, 8, 0))
        )
        // 列表项要带星期几
        assertEquals(
            "04月30日 周四 09:30",
            ScheduleUtil.formatScheduleTime(millisOf(2026, 4, 30, 9, 30), true, millisOf(2026, 9, 16, 8, 0))
        )
    }

    @Test
    fun formatScheduleTime_english() {
        Locale.setDefault(Locale.US)
        assertEquals(
            "04-30 Thu 09:30",
            ScheduleUtil.formatScheduleTime(millisOf(2026, 4, 30, 9, 30), true, millisOf(2026, 9, 16, 8, 0))
        )
    }

    @Test
    fun formatScheduleTime_crossYearKeepsYear() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        assertEquals(
            "2027年01月03日 09:30",
            ScheduleUtil.formatScheduleTime(millisOf(2027, 1, 3, 9, 30), false, millisOf(2026, 12, 30, 8, 0))
        )
        Locale.setDefault(Locale.US)
        assertEquals(
            "2027-01-03 09:30",
            ScheduleUtil.formatScheduleTime(millisOf(2027, 1, 3, 9, 30), false, millisOf(2026, 12, 30, 8, 0))
        )
    }

    private fun millisOf(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance().apply {
            set(year, month - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
}
