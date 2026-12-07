package com.jieli.ai.glasses.tool.ai.doubao.chat.fc.schedule

import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.DefaultTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.Locale

/**
 * ScheduleTimeParser 的单元测试
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/15
 * note: 解析规则是本功能最容易出错、也最需要回归的部分(时段的上午/下午、12 点/0 点、跨年的月日、
 *       跨年的「明天」), 所以 [ScheduleTimeParser] 刻意不依赖任何 Android API —— 纯 JVM 才跑得起来
 *       这组用例: `./gradlew :app:testDebugUnitTest --tests "*ScheduleTimeParserTest"`。
 *
 * 固定「现在」为 **2026-09-15 14:30**(星期二), 所有期望值都基于这一天算, 与真实运行时间无关。
 */
class ScheduleTimeParserTest {

    /* ---------------------------------------- *
     * 绝对时间
     * ---------------------------------------- */

    @Test
    fun parse_absoluteTime() {
        assertTime("2026-09-16 08:00", millisOf(2026, 9, 16, 8, 0))
    }

    @Test
    fun parse_absoluteDateOnly_hasNoTimeOfDay() {
        // 只给日期时只回事实(当天 00:00)并置 hasTimeOfDay=false, 由调用方决定补钟点还是开整天窗
        assertTime("2026-09-16", millisOf(2026, 9, 16, 0, 0), hasTimeOfDay = false)
    }

    @Test
    fun parse_absoluteDateWithChineseClock() {
        assertTime("2026-09-16 下午3点", millisOf(2026, 9, 16, 15, 0))
    }

    @Test
    fun parse_absoluteTimeWithIsoSuffix() {
        // ISO8601 的毫秒与时区后缀都要被剥掉, 且 08:00 按**本机时区**理解(不按 UTC 换算成 16 点)
        assertTime("2026-09-16T08:00:00.000Z", millisOf(2026, 9, 16, 8, 0))
    }

    @Test
    fun parse_absoluteTimeWrappedInSentence() {
        // 模型偶尔把时间裹在句子成分里: 起点不固定在 0 也要能认出来
        assertTime("在2026-09-16 08:00 提醒我", millisOf(2026, 9, 16, 8, 0))
    }

    /* ---------------------------------------- *
     * 时段 + 钟点 (12 点 / 0 点的坑)
     * ---------------------------------------- */

    @Test
    fun parse_afternoon() {
        assertTime("今天下午3点半", millisOf(2026, 9, 15, 15, 30))
    }

    @Test
    fun parse_evening() {
        assertTime("今晚8点", millisOf(2026, 9, 15, 20, 0))
    }

    @Test
    fun parse_noon_is12NotMidnight() {
        assertTime("今天中午12点", millisOf(2026, 9, 15, 12, 0))
    }

    @Test
    fun parse_noon1Clock_is13() {
        assertTime("今天中午1点", millisOf(2026, 9, 15, 13, 0))
    }

    @Test
    fun parse_evening12Clock_isNextDayMidnight() {
        // 「晚上12点」在中文口语里是子夜, 不是中午 —— 差 12 小时, 判错会让提醒在白天响
        assertTime("晚上12点", millisOf(2026, 9, 16, 0, 0))
    }

    @Test
    fun parse_earlyMorning12Clock_isNextDayMidnight() {
        assertTime("凌晨12点", millisOf(2026, 9, 16, 0, 0))
    }

    @Test
    fun parse_bareClockInThePast_goesToTomorrow() {
        // 14:30 说「8点」指的是明早 8 点 —— 没给日期时的默认理解
        assertTime("8点", millisOf(2026, 9, 16, 8, 0))
    }

    @Test
    fun parse_bareClockWithDotSeparator() {
        // 「8.30」这种点分隔写法不能与 ISO 的小数秒混淆
        assertTime("8.30", millisOf(2026, 9, 16, 8, 30))
    }

    @Test
    fun parse_bareClockInTheFuture_staysToday() {
        assertTime("20点", millisOf(2026, 9, 15, 20, 0))
    }

    /* ---------------------------------------- *
     * 日期词 / 月日 / 星期
     * ---------------------------------------- */

    @Test
    fun parse_dayWords() {
        assertTime("明天早上8点", millisOf(2026, 9, 16, 8, 0))
        assertTime("后天早上8点", millisOf(2026, 9, 17, 8, 0))
        assertTime("大后天早上8点", millisOf(2026, 9, 18, 8, 0))
    }

    @Test
    fun parse_monthDayLaterThisYear() {
        assertTime("10月1日早上8点", millisOf(2026, 10, 1, 8, 0))
    }

    @Test
    fun parse_monthDayAlreadyPast_goesToNextYear() {
        // 9月1日已经过去 → 取「下一次」该月日, 即明年
        assertTime("9月1日早上8点", millisOf(2027, 9, 1, 8, 0))
    }

    @Test
    fun parse_weekdayFutureThisWeek() {
        // 2026-09-15 是星期二, 「周三」= 明天
        assertTime("周三8点", millisOf(2026, 9, 16, 8, 0))
    }

    @Test
    fun parse_weekdaySameDayButPast_goesToNextWeek() {
        // 今天就是周二且「周二8点」已过 → 下周二
        assertTime("周二8点", millisOf(2026, 9, 22, 8, 0))
    }

    @Test
    fun parse_weekdayWithoutTime_isDateOnly() {
        assertTime("周五", millisOf(2026, 9, 18, 0, 0), hasTimeOfDay = false)
    }

    @Test
    fun parse_nextWeekWeekday() {
        // 「下周三」= 本周三再推一周
        assertTime("下周三10点", millisOf(2026, 9, 23, 10, 0))
    }

    /* ---------------------------------------- *
     * 相对偏移
     * ---------------------------------------- */

    @Test
    fun parse_offsetDays() {
        assertTime("3天后", NOW + 3 * DAY_MILLIS)
    }

    @Test
    fun parse_offsetHours() {
        assertTime("2小时后", NOW + 2 * HOUR_MILLIS)
    }

    @Test
    fun parse_offsetDecimalHours() {
        assertTime("3.5小时后", NOW + (3.5 * HOUR_MILLIS).toLong())
    }

    @Test
    fun parse_offsetHalfHour() {
        assertTime("半小时后", NOW + 30 * MINUTE_MILLIS)
        assertTime("一个半小时后", NOW + 90 * MINUTE_MILLIS)
    }

    @Test
    fun parse_offsetMinutes() {
        assertTime("10分钟后", NOW + 10 * MINUTE_MILLIS)
    }

    @Test
    fun parse_chineseNumerals() {
        // 兜底要接住的是「模型把用户原话抄回来」, 那里面数字多半是中文
        assertTime("三天后", NOW + 3 * DAY_MILLIS)
        assertTime("一个小时后", NOW + HOUR_MILLIS)
        assertTime("两个小时以后", NOW + 2 * HOUR_MILLIS)
        assertTime("十分钟后", NOW + 10 * MINUTE_MILLIS)
        assertTime("明天早上八点", millisOf(2026, 9, 16, 8, 0))
        assertTime("今天下午三点半", millisOf(2026, 9, 15, 15, 30))
        assertTime("十月一日早上八点", millisOf(2026, 10, 1, 8, 0))
    }

    /* ---------------------------------------- *
     * 重复意图
     * ---------------------------------------- */

    @Test
    fun parse_repeatHints() {
        assertEquals(
            DefaultTools.REPEAT_HOURLY,
            ScheduleTimeParser.parse("明天早上8点开始每小时提醒我喝水", NOW)?.repeatHint
        )
        assertEquals(
            DefaultTools.REPEAT_DAILY,
            ScheduleTimeParser.parse("每天早上8点", NOW)?.repeatHint
        )
        assertEquals(
            DefaultTools.REPEAT_WEEKLY,
            ScheduleTimeParser.parse("每周一10点", NOW)?.repeatHint
        )
        assertEquals(
            DefaultTools.REPEAT_MONTHLY,
            ScheduleTimeParser.parse("每月1号上午9点", NOW)?.repeatHint
        )
        assertEquals(
            DefaultTools.REPEAT_WEEKDAY,
            ScheduleTimeParser.parse("工作日早上9点", NOW)?.repeatHint
        )
    }

    @Test
    fun parse_repeatHintIsNullWhenNotRepeating() {
        assertNull(ScheduleTimeParser.parse("明天早上8点", NOW)?.repeatHint)
    }

    /* ---------------------------------------- *
     * 认不出来的输入
     * ---------------------------------------- */

    @Test
    fun parse_unrecognizedInput() {
        assertNull(ScheduleTimeParser.parse("随便说说", NOW))
        assertNull(ScheduleTimeParser.parse("", NOW))
        assertNull(ScheduleTimeParser.parse(null, NOW))
        assertNull(ScheduleTimeParser.parse("   ", NOW))
    }

    @Test
    fun parse_overLongInputIsRejected() {
        // 超长输入说明模型没按 schema 输出: 只认绝对格式, 不能让长文本里的杂字拼出一个假时间
        assertNull(ScheduleTimeParser.parse("提醒我".repeat(20) + "明天早上8点", NOW))
    }

    /* ---------------------------------------- *
     * 口语化 (会被原样 TTS 播报)
     * ---------------------------------------- */

    @Test
    fun toSpoken_relativeDates() {
        assertEquals("明天上午8点", ScheduleTimeParser.toSpoken(millisOf(2026, 9, 16, 8, 0), true, null, NOW))
        assertEquals("后天下午3点30分", ScheduleTimeParser.toSpoken(millisOf(2026, 9, 17, 15, 30), true, null, NOW))
        assertEquals("今天凌晨零点", ScheduleTimeParser.toSpoken(millisOf(2026, 9, 15, 0, 0), true, null, NOW))
    }

    @Test
    fun toSpoken_farDateUsesMonthDay() {
        assertEquals("10月1日上午8点", ScheduleTimeParser.toSpoken(millisOf(2026, 10, 1, 8, 0), true, null, NOW))
    }

    @Test
    fun toSpoken_repeatDropsDate() {
        // 重复日程不带日期: 「每天明天上午8点」既别扭又像在说只提醒明天
        assertEquals(
            "每天上午8点",
            ScheduleTimeParser.toSpoken(millisOf(2026, 9, 16, 8, 0), true, DefaultTools.REPEAT_DAILY, NOW)
        )
        assertEquals(
            "每周三上午8点",
            ScheduleTimeParser.toSpoken(millisOf(2026, 9, 16, 8, 0), true, DefaultTools.REPEAT_WEEKLY, NOW)
        )
        assertEquals(
            "每月16号上午8点",
            ScheduleTimeParser.toSpoken(millisOf(2026, 9, 16, 8, 0), true, DefaultTools.REPEAT_MONTHLY, NOW)
        )
        assertEquals(
            "每个工作日上午8点",
            ScheduleTimeParser.toSpoken(millisOf(2026, 9, 16, 8, 0), true, DefaultTools.REPEAT_WEEKDAY, NOW)
        )
        // 每小时的重复粒度是分钟: 只念分钟, 不念「下午2点32分」那种像是只响一次的说法
        assertEquals(
            "每小时整点",
            ScheduleTimeParser.toSpoken(millisOf(2026, 9, 16, 8, 0), true, DefaultTools.REPEAT_HOURLY, NOW)
        )
        assertEquals(
            "每小时32分",
            ScheduleTimeParser.toSpoken(millisOf(2026, 9, 16, 14, 32), true, DefaultTools.REPEAT_HOURLY, NOW)
        )
    }

    @Test
    fun toSpoken_crossYearStillSaysTomorrow() {
        // 12月31日 23:00 说「明天」= 1月1日: 用毫秒差算会因为不足 24 小时而误判成「今天」
        val newYearEve = millisOf(2026, 12, 31, 23, 0)
        assertEquals(
            "明天上午8点",
            ScheduleTimeParser.toSpoken(millisOf(2027, 1, 1, 8, 0), true, null, newYearEve)
        )
    }

    /* ---------------------------------------- *
     * 工具方法
     * ---------------------------------------- */

    @Test
    fun format_matchesSchemaConvention() {
        assertEquals("2026-09-16 08:00", ScheduleTimeParser.format(millisOf(2026, 9, 16, 8, 0)))
    }

    private fun assertTime(
        text: String,
        expected: Long,
        hasTimeOfDay: Boolean = true,
        now: Long = NOW
    ) {
        val parsed = ScheduleTimeParser.parse(text, now)
        assertEquals("解析结果不对: $text", expected, parsed?.timeMillis)
        assertEquals("hasTimeOfDay 不对: $text", hasTimeOfDay, parsed?.hasTimeOfDay)
    }

    private companion object {
        /** 固定的「现在」: 2026-09-15 14:30 (星期二) */
        private val NOW = millisOf(2026, 9, 15, 14, 30)

        private const val MINUTE_MILLIS = 60 * 1000L
        private const val HOUR_MILLIS = 60 * MINUTE_MILLIS
        private const val DAY_MILLIS = 24 * HOUR_MILLIS

        private fun millisOf(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
            Calendar.getInstance(Locale.CHINA).apply {
                set(Calendar.YEAR, year)
                set(Calendar.MONTH, month - 1)
                set(Calendar.DAY_OF_MONTH, day)
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
    }
}
