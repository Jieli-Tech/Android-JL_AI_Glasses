package com.jieli.ai.glasses.tool.ai.doubao.chat.fc.schedule

import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.DefaultTools
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * ScheduleTimeParser - 日程时间的解析与口语化
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/15
 * note: 兜底链路里的**第二道**解析。第一道是 schema 约定: 模型应输出 `yyyy-MM-dd HH:mm`
 *       (见 [DefaultTools] 的 add_schedule.time 描述)。实测模型仍可能回自然语言("明天早上8点"),
 *       这里按常见中文写法兜一层; 兜不住返回 null, 由调用方回「没听清是什么时候」。
 *
 * 为什么是正则而不是分词/时间语义库: 说法是**封闭小集合**(今天/明天/后天、X月X日、周X、时段+钟点、
 *       N小时后), 正则覆盖得住且零依赖; 引一个 NLP 库要多几 MB, 识别率并不更高。
 *       数字按中文口语的习惯同时认阿拉伯数字与「一~十」(见 [parseCount]): 兜底要接住的正是
 *       「模型把用户原话抄回来」, 而那里面数字多半是中文(「三天后」「一个小时后」「早上八点」)。
 *
 * 为什么零 Android 依赖: 解析规则是本功能最容易出错、最需要回归的部分(时段的上午/下午、12 点/0 点、
 *       跨年的月日), 保持纯 JVM 才能用 `./gradlew :app:testDebugUnitTest` 跑用例
 *       (见 ScheduleTimeParserTest)。也正因如此这里用不了 `java.time` —— minSdk=21 且项目没开
 *       core library desugaring, 只能用 `java.util.Calendar` / `SimpleDateFormat`。
 */
object ScheduleTimeParser {

    /* ---------------------------------------- *
     * 常量
     * ---------------------------------------- */

    /**
     * 机器可读的时间格式
     *
     * 这是**与工具 schema 共用的约定**: [DefaultTools] 里两个日程工具的 `time` 描述要求模型输出的
     * 就是这个格式, 本类解析与落库也用它。公开出来是为了让 DefaultToolsTest 能断言两侧没有走偏 ——
     * 模型给的格式与解析器认的格式对不上时, 用户只会听到一句莫名其妙的「没听清是什么时候」。
     */
    const val FORMAT_ABSOLUTE = "yyyy-MM-dd HH:mm"

    /**
     * 输入长度上限 (字符)
     *
     * 超长输入几乎必然是模型没按 schema 输出(把整句话/整段话塞进来了)。此时**只认绝对格式**,
     * 不再走中文规则解析 —— 长文本里随便一个「点」字都会被正则当钟点捡起来, 拼出一个假时间,
     * 比直接回「没听清」糟得多。
     */
    private const val MAX_INPUT_LENGTH = 40

    /**
     * 绝对格式里的「带钟点」标志
     */
    private const val TIME_OF_DAY_FLAG = "HH"

    private const val HOURS_PER_HALF_DAY = 12
    private const val MAX_HOUR = 23
    private const val MINUTES_PER_QUARTER = 15
    private const val MINUTES_PER_HALF = 30

    private const val MILLIS_PER_MINUTE = 60_000L
    private const val MILLIS_PER_HOUR = 60 * MILLIS_PER_MINUTE

    /**
     * 日期推进量 (天): 解析出的时刻**已过去**时, 各「日期来源」该往后推几天才符合口语习惯
     *
     * - [ADJUST_NEXT_DAY]: 没给日期, 只说「8点」—— 下午说「8点」指的是明早 8 点
     * - [ADJUST_NEXT_WEEK]: 只说了「周三」没带「下」—— 周三当天说「周三」且时刻已过, 指下周三
     * - [ADJUST_NONE]: 日期已由「今天/明天/N月N日/下周X」明确给定, **不推** ——
     *   说「今天8点」时若已经 10 点, 那是用户说错了, 该报「时间已经过去了」, 而不是悄悄挪到明天
     */
    private const val ADJUST_NONE = 0
    private const val ADJUST_NEXT_DAY = 1
    private const val ADJUST_NEXT_WEEK = 7

    /**
     * 口语里用相对说法(今天/明天/后天)的最大天数: 再远就报「M月d日」
     *
     * 用户核对的是「几点」而不是「今天几号」, 而「3天后」这种说法在耳边听起来还要自己掰手指,
     * 不如直接报日期。
     */
    private const val SPOKEN_RELATIVE_DAYS = 2

    /**
     * 「工作日」的标记词 (见 [detectRepeatHint])
     */
    private const val WORD_WORKDAY = "工作日"

    /**
     * 数字在正则里的写法: 阿拉伯数字 或 中文数字
     *
     * **不能写成字符类** `[\d一两二三四五六七八九十]` —— 它会把「周三8点」里的「三8」当成一个数
     * (「三」与 8 都是类成员), 匹配从「三」开始并吃掉「8」, 真正的钟点反而被跳过。而「周X + 钟点」
     * 恰恰是最常见的说法之一。两个分支各自定长, 边界才落在数字之外。
     */
    private const val COUNT_PATTERN = "(?:\\d{1,4}|[一两二三四五六七八九十]{1,3})"

    /**
     * 带小数的数字: 小数只有阿拉伯数字有
     */
    private const val DECIMAL_PATTERN = "(?:\\d{1,4}(?:[.．]\\d)?|[一两二三四五六七八九十]{1,3})"

    /**
     * 中文数字 → 数值 (只到 9: 两位数由 [parseCount] 单独处理)
     */
    private val CHINESE_DIGITS = mapOf(
        '零' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
        '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9
    )

    /**
     * 绝对时间格式 (必须带**日期**, 允许不带钟点)
     *
     * 顺序即优先级: **长的、信息多的在前** —— `yyyy-MM-dd` 若排在 `yyyy-MM-dd HH:mm` 之前,
     * 它会把前半段先匹配掉, 08:30 的分钟就丢了。
     * **不放裸钟点格式**("HH:mm"/"H点"): 它们没有日期, 走中文规则里「下一个该钟点」的语义更准。
     */
    private val ABSOLUTE_PATTERNS = listOf(
        "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd HH",
        "yyyy-MM-dd", "yyyy/MM/dd HH:mm", "yyyy/MM/dd",
        "yyyy.MM.dd HH:mm", "yyyy.MM.dd",
        "yyyy年MM月dd日 HH:mm", "yyyy年MM月dd日", "yyyy年M月d日"
    )

    /**
     * 时段词 → 钟点修正值 (下午/晚上这类要在钟点上 +12)
     *
     * 「今晚」既是日期词(今天)又是时段词(晚上), 两个规则表里都登记 —— 各自独立匹配, 不冲突。
     */
    private val PERIOD_OFFSETS = mapOf(
        "凌晨" to 0, "清晨" to 0, "早上" to 0, "早晨" to 0, "上午" to 0,
        "中午" to HOURS_PER_HALF_DAY, "下午" to HOURS_PER_HALF_DAY, "傍晚" to HOURS_PER_HALF_DAY,
        "今晚" to HOURS_PER_HALF_DAY, "晚上" to HOURS_PER_HALF_DAY, "夜里" to HOURS_PER_HALF_DAY,
        "夜晚" to HOURS_PER_HALF_DAY, "半夜" to HOURS_PER_HALF_DAY
    )

    /**
     * 这些时段的「12点」指**次日 0 点**(子夜), 而不是中午 12 点
     *
     * 「晚上12点」「半夜12点」「凌晨12点」在中文口语里都是子夜; 而「中午12点」「下午12点」是正午。
     * 同一个「12点」差出 12 小时, 判错会让提醒在白天响, 是最容易被用户察觉的错误。
     */
    private val PERIOD_MIDNIGHT_WORDS = setOf("凌晨", "今晚", "晚上", "夜里", "夜晚", "半夜")

    /**
     * 日期词 → 距今天数
     */
    private val DAY_WORD_OFFSETS = linkedMapOf(
        "大后天" to 3, "后天" to 2, "明天" to 1, "明日" to 1, "今晚" to 0, "今天" to 0, "今日" to 0
    )

    /**
     * 星期几 → [Calendar.DAY_OF_WEEK]
     */
    private val WEEKDAY_VALUES = mapOf(
        "一" to Calendar.MONDAY, "二" to Calendar.TUESDAY, "三" to Calendar.WEDNESDAY,
        "四" to Calendar.THURSDAY, "五" to Calendar.FRIDAY, "六" to Calendar.SATURDAY,
        "日" to Calendar.SUNDAY, "天" to Calendar.SUNDAY, "末" to Calendar.SUNDAY
    )

    /**
     * 星期几的中文名 (下标 = [Calendar.DAY_OF_WEEK] - 1, 即 1=周日)
     */
    private val WEEKDAY_NAMES = arrayOf("日", "一", "二", "三", "四", "五", "六")

    private val REGEX_PERIOD = Regex("(" + PERIOD_OFFSETS.keys.joinToString("|") + ")")

    /**
     * 钟点: 「8点」「8点半」「8点一刻」「8点30分」「8:30」「8.30」「八点」
     *
     * 分隔符带 `.` 是给「8.30」这种写法留的: 它不会与小数相撞 —— 相对偏移("3.5小时后")
     * 在 [parseChinese] 里**先于**钟点解析, 能命中的早就被 [parseOffset] 吃掉了。
     */
    private val REGEX_CLOCK =
        Regex("""($COUNT_PATTERN)\s*[点時时:.：]\s*(半|一刻|$COUNT_PATTERN\s*分?)?""")

    private val REGEX_MONTH_DAY =
        Regex("""($COUNT_PATTERN)\s*月\s*($COUNT_PATTERN)\s*[日号]""")

    /**
     * 星期: 「周三」「星期三」「礼拜天」「下周三」「下下周三」("下"的个数即周数偏移)
     */
    private val REGEX_WEEKDAY = Regex("""(下+)?\s*(?:周|星期|礼拜)\s*([一二三四五六日天末])""")

    private val REGEX_DAY_OFFSET = Regex("""($COUNT_PATTERN)\s*天\s*(?:后|以后|之后)""")
    private val REGEX_HALF_HOUR_OFFSET =
        Regex("""($COUNT_PATTERN)\s*个\s*半\s*小时\s*(?:后|以后|之后)""")
    private val REGEX_PLAIN_HALF_HOUR = Regex("""半\s*个?\s*小时\s*(?:后|以后|之后)""")
    private val REGEX_HOUR_OFFSET =
        Regex("""($DECIMAL_PATTERN)\s*个?\s*小时\s*(?:后|以后|之后)""")
    private val REGEX_MINUTE_OFFSET = Regex("""($COUNT_PATTERN)\s*分钟?\s*(?:后|以后|之后)""")

    private val REGEX_EVERY_HOUR = Regex("""每\s*个?\s*小时""")
    private val REGEX_EVERY_DAY = Regex("""每\s*(?:天|日)""")
    private val REGEX_EVERY_WEEK = Regex("""每\s*(?:周|星期|礼拜)""")
    private val REGEX_EVERY_MONTH = Regex("""每\s*个?\s*月""")

    /* ---------------------------------------- *
     * 变量
     * ---------------------------------------- */

    /**
     * 绝对格式的解析器 (与 [ABSOLUTE_PATTERNS] 一一对应, 第二项是「该格式是否带钟点」)
     *
     * 预建而不是每次 new: 同一句话要按「数字起点 × 格式」逐个试([parseAbsolute]),
     * 每次都造 SimpleDateFormat 会白白多出上百次对象构造。
     * `isLenient = false`: 让 "2026-13-45" 这类非法值直接解析失败, 而不是被宽容地滚动成明年某天。
     */
    private val absoluteFormatters: List<Pair<SimpleDateFormat, Boolean>> by lazy {
        ABSOLUTE_PATTERNS.map { pattern ->
            SimpleDateFormat(pattern, Locale.CHINA).apply {
                isLenient = false
                timeZone = TimeZone.getDefault()
            } to pattern.contains(TIME_OF_DAY_FLAG)
        }
    }

    /* ---------------------------------------- *
     * 函数
     * ---------------------------------------- */

    /**
     * 解析时间
     *
     * @param raw 模型给的时间字符串 (绝对时间或自然语言)
     * @param now 当前时间戳, 便于单测注入固定的「现在」
     * @return 解析结果; 认不出来返回 null (调用方回「没听清是什么时候」)
     */
    fun parse(raw: String?, now: Long = System.currentTimeMillis()): ParsedTime? {
        val text = normalize(raw) ?: return null
        // 超长输入只认绝对格式, 理由见 [MAX_INPUT_LENGTH]
        parseAbsolute(text)?.let { return it }
        if (text.length > MAX_INPUT_LENGTH) return null
        return parseChinese(text, now)
    }

    /**
     * 把时间戳格式化成 schema 约定的机器可读格式 (落库/日志用, 与 [FORMAT_ABSOLUTE] 同源)
     */
    fun format(timeMillis: Long): String =
        SimpleDateFormat(FORMAT_ABSOLUTE, Locale.CHINA).format(Date(timeMillis))

    /**
     * 把时间说成人话, 用于成功话术 (会**原样 TTS 播报**)
     *
     * 为什么要转换而不是直接把 `2026-09-16 08:00` 播出去: TTS 会把「2026」念成「二零二六」、
     * 「08:00」念成「零八点零零分」, 又长又不像人话。这里输出「明天上午8点」「每天上午8点」——
     * 用户核对是这条链路唯一的质量关, 必须一听就懂。
     *
     * 重复日程**不带日期**: 「每天早上8点」的起点可能是明天, 说成「每天明天上午8点」既别扭又
     * 像是在说只提醒明天。重复日程换个说法交代日期: 每周带星期几(与 RRULE 的按 DTSTART 星期几
     * 重复一致)、每月带几号、工作日直接说「每个工作日」; 每小时的**重复粒度是分钟**, 只念分钟
     * (见下面对 [DefaultTools.REPEAT_HOURLY] 的处理)。
     *
     * @param timeMillis 时间戳
     * @param hasTimeOfDay 是否解析出了钟点 (false 只念日期)
     * @param repeat 重复方式 (见 [DefaultTools] 的 REPEAT_* 常量); 不重复传 null
     * @param now 当前时间戳, 便于单测注入固定的「今天」
     */
    fun toSpoken(
        timeMillis: Long,
        hasTimeOfDay: Boolean,
        repeat: String? = null,
        now: Long = System.currentTimeMillis()
    ): String {
        // 每小时重复的其实是**分钟**(「每小时提醒我」= 每个小时的第几分钟响): 只说「每小时32分」,
        // 不说「每小时下午2点32分」—— 后者听着像只在下午2点响一次
        if (repeat == DefaultTools.REPEAT_HOURLY) {
            return "每小时" + if (hasTimeOfDay) spokenMinuteOfHour(timeMillis) else ""
        }
        return buildString {
            when (repeat) {
                DefaultTools.REPEAT_DAILY -> append("每天")
                DefaultTools.REPEAT_WEEKLY -> append("每周").append(spokenWeekdayName(timeMillis))
                DefaultTools.REPEAT_MONTHLY -> append("每月").append(spokenMonthDay(timeMillis))
                DefaultTools.REPEAT_WEEKDAY -> append("每个工作日")
                else -> append(spokenDate(timeMillis, now))
            }
            if (hasTimeOfDay) append(spokenClock(timeMillis))
        }
    }

    /* ---------------------------------------- *
     * 私有实现 (按调用顺序)
     * ---------------------------------------- */

    /**
     * 归一化: 去首尾空白、统一全角标点、剥掉 ISO8601 的 'T' 与毫秒/时区后缀、压缩连续空白
     */
    private fun normalize(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        var result = text.replace('：', ':').replace('．', '.')
        // ISO8601 的时区后缀**一律丢弃**, 按本机时区理解: 模型写 2026-09-16T08:00:00+08:00 时,
        // 08:00 本来就是它眼里的本地时间; 但它若写成 ...Z, 严格按 UTC 换算会把用户说的「8点」
        // 变成 16 点 —— 宁可当成本机 8 点: 模型的意图是「用户说的 8 点」, 后缀只是它的格式化习惯。
        result = result.replace(Regex("""(Z|[+-]\d{2}:?\d{2})$"""), "")
        // 毫秒后缀只在**紧跟在「秒」后面**时才剥: 直接 replace("""\.\d+""", "") 会把 "8.30"
        // 这类点分隔时刻一起吃掉(用户口语里确实有人这么写)。
        result = result.replace(Regex("""(?<=\d{2}:\d{2})\.\d+$"""), "")
        // 日期与时间之间的 'T' 拆成空格, 交给绝对格式去匹配
        result = result.replace(Regex("""(?<=\d)T(?=\d)"""), " ")
        return result.replace(Regex("""\s+"""), " ").trim().ifEmpty { null }
    }

    /**
     * 解析绝对时间 (schema 约定的主路径)
     *
     * 起点不固定在 0: 模型偶尔会把时间裹在句子成分里("在2026-09-16 08:00")。逐个数一下
     * 「数字段」的起点去试, 代价可忽略 —— 一段文本里数字段通常就一两个。
     */
    private fun parseAbsolute(text: String): ParsedTime? {
        val starts = digitRunStarts(text)
        absoluteFormatters.forEach { (formatter, hasTimeOfDay) ->
            starts.forEach { start ->
                val position = ParsePosition(start)
                val date = formatter.parse(text, position) ?: return@forEach
                if (position.index <= start) return@forEach
                if (hasTimeOfDay) {
                    return ParsedTime(date.time, true, detectRepeatHint(text))
                }
                // 只匹配到日期: 原文里可能还跟着钟点("2026-09-16 下午3点")。
                // 只在**日期之后的剩余部分**里找钟点, 不能拿整句去找 —— "2026.09.16" 里的 "09.16"
                // 会被钟点正则当成「9点16分」, 把日期本身读成时间。
                val clock = parseClock(text.substring(position.index))
                return ParsedTime(
                    clock?.let { applyClock(startOfDay(date.time), it) } ?: startOfDay(date.time),
                    clock != null,
                    detectRepeatHint(text)
                )
            }
        }
        return null
    }

    /**
     * 解析中文自然语言
     */
    private fun parseChinese(text: String, now: Long): ParsedTime? {
        val repeatHint = detectRepeatHint(text)
        // 相对偏移**最优先**: 「3天后」没有歧义, 也不该被后面的时段/钟点规则改写
        parseOffset(text, now)?.let { return ParsedTime(it, true, repeatHint) }
        val base = parseBaseDate(text, now)
        val clock = parseClock(text)
        if (!base.matched && clock == null) return null
        if (clock == null) {
            // 只给了日期(或只有日期词), 没给钟点: 交回事实, 由调用方按新增/删除各自的口径处理
            return ParsedTime(base.millis, false, repeatHint)
        }
        var millis = applyClock(base.millis, clock)
        // 时刻已过去时按日期来源决定要不要往后挪, 见 [ADJUST_NEXT_DAY] 的说明
        if (base.adjustDays > ADJUST_NONE && millis <= now) {
            millis = addDays(millis, base.adjustDays)
        }
        return ParsedTime(millis, true, repeatHint)
    }

    /**
     * 解析基准日期 (当天 00:00), 并给出「时刻已过去时该往后挪几天」
     *
     * 优先级: 日期词 > N月N日 > 星期几 > 无。
     *
     * @return [BaseDate.matched] 为 false 表示原文里没有任何日期信息 —— 此时只有钟点有效
     *         (如「8点」), 调用方据此判断「什么都没解析出来」。
     */
    private fun parseBaseDate(text: String, now: Long): BaseDate {
        DAY_WORD_OFFSETS.forEach { (word, offset) ->
            if (text.contains(word)) {
                return BaseDate(addDays(startOfDay(now), offset), ADJUST_NONE, true)
            }
        }
        REGEX_MONTH_DAY.find(text)?.let { match ->
            val month = parseCount(match.groupValues[1])
            val day = parseCount(match.groupValues[2])
            if (month != null && day != null && month in 1..12 && day in 1..31) {
                // 按**今年**算; 该日期已过 → 取明年(「下一次该月日」, 与裸钟点同一套「下一次」语义)
                val calendar = calendarOf(now)
                var millis = atDate(calendar.get(Calendar.YEAR), month, day)
                if (millis < startOfDay(now)) {
                    millis = atDate(calendar.get(Calendar.YEAR) + 1, month, day)
                }
                return BaseDate(millis, ADJUST_NONE, true)
            }
        }
        REGEX_WEEKDAY.find(text)?.let { match ->
            val weekday = WEEKDAY_VALUES[match.groupValues[2]]
            if (weekday != null) {
                val today = calendarOf(now)
                var delta = (weekday - today.get(Calendar.DAY_OF_WEEK) + 7) % 7
                // 「下周三」: 在「本周该天」的基础上再推一周 —— 说了「下」就是已经定好的未来日期,
                // 不再参与后面的「已过去就往后挪」, 所以按整周直接加掉。
                if (match.groupValues[1].isNotEmpty()) {
                    delta += 7 * match.groupValues[1].length
                }
                // 不带「下」时, 该时刻可能已过去(周三当天说「周三8点」), 那时指下周三
                val adjust = if (match.groupValues[1].isEmpty()) ADJUST_NEXT_WEEK else ADJUST_NONE
                return BaseDate(addDays(startOfDay(now), delta), adjust, true)
            }
        }
        return BaseDate(startOfDay(now), ADJUST_NEXT_DAY, false)
    }

    /**
     * 解析钟点 (含时段修正), 认不出返回 null
     */
    private fun parseClock(text: String): Clock? {
        val period = REGEX_PERIOD.find(text)?.value
        val match = REGEX_CLOCK.findAll(text).firstOrNull { candidate ->
            val hour = parseCount(candidate.groupValues[1])
            hour != null && hour in 0..MAX_HOUR
        } ?: return null
        val rawHour = parseCount(match.groupValues[1]) ?: return null
        val minute = parseMinute(match.groupValues[2])
        var hour = rawHour + (PERIOD_OFFSETS[period] ?: 0)
        // 「下午12点」= 正午: +12 后溢出到 24 点, 折回 12 点
        if (hour > MAX_HOUR) hour -= HOURS_PER_HALF_DAY
        // 「晚上12点」这类是次日子夜, 不是中午 —— 见 [PERIOD_MIDNIGHT_WORDS]
        val nextDay = rawHour == HOURS_PER_HALF_DAY && period in PERIOD_MIDNIGHT_WORDS
        return Clock(if (nextDay) 0 else hour, minute, nextDay)
    }

    /**
     * 解析「几分」: 「半」=30、「一刻」=15、数字(可带「分」)原样, 其余按 0
     */
    private fun parseMinute(raw: String): Int {
        val value = raw.trim()
        val minute = when {
            value.isEmpty() -> 0
            value.startsWith("半") -> MINUTES_PER_HALF
            value.startsWith("一刻") -> MINUTES_PER_QUARTER
            else -> parseCount(value.removeSuffix("分")) ?: 0
        }
        return if (minute in 0..59) minute else 0
    }

    /**
     * 解析相对偏移 ("3天后"/"2小时后"/"3.5小时后"/"一个半小时后"/"半小时后"/"10分钟后")
     *
     * 时间基准直接取 [now] 本身(不是当天 00:00): 说「3天后」时用户想的是**此刻**推三天,
     * 不是三天后的零点。
     *
     * @return 时间戳; 没有相对偏移的说法返回 null
     */
    private fun parseOffset(text: String, now: Long): Long? {
        REGEX_DAY_OFFSET.find(text)?.let {
            val days = parseCount(it.groupValues[1]) ?: return@let
            return addDays(now, days)
        }
        // 「一个半小时后」要排在「N小时后」之前: 后者在「1个半小时」里匹配不到(个后面不是小时),
        // 但把更具体的形态排在前面, 读起来与匹配次序一致, 改规则时不容易踩到
        REGEX_HALF_HOUR_OFFSET.find(text)?.let {
            val hours = parseCount(it.groupValues[1]) ?: return@let
            return now + hours * MILLIS_PER_HOUR + MINUTES_PER_HALF * MILLIS_PER_MINUTE
        }
        REGEX_PLAIN_HALF_HOUR.find(text)?.let {
            return now + MINUTES_PER_HALF * MILLIS_PER_MINUTE
        }
        REGEX_HOUR_OFFSET.find(text)?.let {
            // 支持「3.5小时后」的小数写法(归一化已把全角点转成半角); 中文数字没有小数形式,
            // 走 parseCount 的整数分支
            val raw = it.groupValues[1].replace('．', '.')
            val hours = raw.toDoubleOrNull() ?: parseCount(raw)?.toDouble() ?: return@let
            return now + (hours * MILLIS_PER_HOUR).toLong()
        }
        REGEX_MINUTE_OFFSET.find(text)?.let {
            val minutes = parseCount(it.groupValues[1]) ?: return@let
            return now + minutes * MILLIS_PER_MINUTE
        }
        return null
    }

    /**
     * 解析计数: 阿拉伯数字原样, 中文数字支持「一」~「九」、「十」、「十五」、「二十」、「二十五」
     *
     * 只做到 99: 口语里说出的天数/小时数/分钟数不会更大, 而更复杂的数字(「一百二十」)在这个场景
     * 里没有意义 —— 与其写一个完整的中文数字解析器, 不如让它落到「没听清是什么时候」。
     *
     * @return 数值; 认不出返回 null
     */
    private fun parseCount(raw: String): Int? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        value.toIntOrNull()?.let { return it }
        if (value == "十") return 10
        if (value.length == 1) return CHINESE_DIGITS[value[0]]
        val tenIndex = value.indexOf('十')
        if (tenIndex < 0) return null
        val tens = if (tenIndex == 0) 1 else CHINESE_DIGITS[value[0]] ?: return null
        // 「十」结尾 = 整十; 否则取「十」后面的个位
        val ones = if (tenIndex == value.lastIndex) {
            0
        } else {
            CHINESE_DIGITS[value[tenIndex + 1]] ?: return null
        }
        return tens * 10 + ones
    }

    /**
     * 从文本里读出重复意图 (仅在模型没给 repeat 时采用)
     *
     * 只认「每X」「工作日」这类明确说法, 不做「天天」之外的同义扩展 —— 猜错会写出用户没要的
     * 重复日程, 而重复日程的删除是整串删, 代价比漏判大。
     */
    private fun detectRepeatHint(text: String): String? = when {
        REGEX_EVERY_HOUR.containsMatchIn(text) -> DefaultTools.REPEAT_HOURLY
        REGEX_EVERY_DAY.containsMatchIn(text) -> DefaultTools.REPEAT_DAILY
        REGEX_EVERY_WEEK.containsMatchIn(text) -> DefaultTools.REPEAT_WEEKLY
        REGEX_EVERY_MONTH.containsMatchIn(text) -> DefaultTools.REPEAT_MONTHLY
        text.contains(WORD_WORKDAY) -> DefaultTools.REPEAT_WEEKDAY
        else -> null
    }

    /**
     * 文本里各个「数字段」的起点下标 (段的第一个字符)
     */
    private fun digitRunStarts(text: String): List<Int> {
        val starts = mutableListOf<Int>()
        text.forEachIndexed { index, char ->
            if (char.isDigit() && (index == 0 || !text[index - 1].isDigit())) {
                starts.add(index)
            }
        }
        return starts
    }

    /**
     * 把基准日的年月日与钟点拼成时间戳 (含「晚上12点」→ 次日子夜的处理)
     */
    private fun applyClock(dayMillis: Long, clock: Clock): Long {
        val millis = calendarOf(dayMillis).apply {
            set(Calendar.HOUR_OF_DAY, clock.hour)
            set(Calendar.MINUTE, clock.minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return if (clock.nextDay) addDays(millis, 1) else millis
    }

    /**
     * 相对日期 → 口语说法 (今天/明天/后天), 超出范围退回「M月d日」
     */
    private fun spokenDate(timeMillis: Long, now: Long): String = when (dayOffset(timeMillis, now)) {
        0 -> "今天"
        1 -> "明天"
        2 -> "后天"
        else -> SimpleDateFormat("M月d日", Locale.CHINA).format(Date(timeMillis))
    }

    /**
     * 钟点 → 口语说法 (上午8点 / 下午3点30分 / 中午12点 / 晚上8点 / 零点)
     */
    /**
     * 分钟 → 口语说法 (「每小时X分」用); 整点说「整点」而不是「0分」
     */
    private fun spokenMinuteOfHour(timeMillis: Long): String {
        val minute = calendarOf(timeMillis).get(Calendar.MINUTE)
        return if (minute == 0) "整点" else "${minute}分"
    }

    private fun spokenClock(timeMillis: Long): String {
        val calendar = calendarOf(timeMillis)
        val hour = calendar.get(Calendar.HOUR_OF_DAY)
        val minute = calendar.get(Calendar.MINUTE)
        val (period, displayHour) = when {
            hour == 0 -> "凌晨" to "零点"
            hour < 6 -> "凌晨" to "${hour}点"
            hour < 12 -> "上午" to "${hour}点"
            hour == 12 -> "中午" to "12点"
            hour < 18 -> "下午" to "${hour - 12}点"
            else -> "晚上" to "${hour - 12}点"
        }
        return if (minute == 0) "$period$displayHour" else "$period$displayHour${minute}分"
    }

    /**
     * 星期几的名字 (只有「三」这样的单字 —— 「周」由调用处的「每周」提供, 拼成「每周三」而不是
     * 「每周周三」)
     */
    private fun spokenWeekdayName(timeMillis: Long): String {
        val weekday = calendarOf(timeMillis).get(Calendar.DAY_OF_WEEK)
        return WEEKDAY_NAMES[weekday - 1]
    }

    private fun spokenMonthDay(timeMillis: Long): String =
        calendarOf(timeMillis).get(Calendar.DAY_OF_MONTH).toString() + "号"

    /**
     * 目标日期与今天相差几天 (0=今天/1=明天/2=后天), 超出 [SPOKEN_RELATIVE_DAYS] 返回 -1
     *
     * 逐个与「今天 + N 天」的**日起点**比对, 而不是用毫秒差除以一天: 后者在跨年
     * (12月31日 23:00 → 1月1日 08:00 只有 9 小时) 与夏令时切换时都会算错, 而跨年恰恰是
     * 「明天」最常被说出口的时候。
     */
    private fun dayOffset(timeMillis: Long, now: Long): Int {
        val target = startOfDay(timeMillis)
        for (offset in 0..SPOKEN_RELATIVE_DAYS) {
            if (target == startOfDay(addDays(now, offset))) return offset
        }
        return -1
    }

    /**
     * 取某天的 00:00 (用 Calendar 而不是毫秒运算, 跨夏令时不会差一小时)
     */
    private fun startOfDay(millis: Long): Long =
        calendarOf(millis).apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun addDays(millis: Long, days: Int): Long =
        calendarOf(millis).apply { add(Calendar.DAY_OF_MONTH, days) }.timeInMillis

    /**
     * 取某年某月某日的 00:00
     *
     * 日期非法(如 2 月 30 日)时 Calendar 不抛异常而是宽放成 3 月 2 日 —— 这里保持宽放:
     * 用户说「2月30号」本就无处安放, 落到最近的合法日期比回一句失败话术更可接受。
     */
    private fun atDate(year: Int, month: Int, day: Int): Long =
        calendarOf(System.currentTimeMillis()).apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun calendarOf(millis: Long): Calendar =
        Calendar.getInstance().apply { timeInMillis = millis }

    /* ---------------------------------------- *
     * 内部类
     * ---------------------------------------- */

    /**
     * 解析结果
     *
     * @param timeMillis 解析出的时间戳(本地时区); [hasTimeOfDay]=false 时是**当天 00:00**
     * @param hasTimeOfDay 是否解析出了钟点。false = 只给了日期(如模型只回 "2026-09-16"),
     *        新增要按默认钟点补、删除要按整天开窗 —— 两者口径不同, 所以只给事实、由调用方决策
     * @param repeatHint 文本里看出的重复意图(见 [DefaultTools] 的 REPEAT_* 常量);
     *        仅**模型没给 repeat** 时才采用
     */
    data class ParsedTime(
        val timeMillis: Long,
        val hasTimeOfDay: Boolean,
        val repeatHint: String? = null
    )

    /**
     * 基准日期
     *
     * @param millis 当天 00:00
     * @param adjustDays 解析出的时刻已过去时该往后挪几天 (见 ADJUST_* 常量)
     * @param matched 原文里是否**真的**有日期信息(日期词/月日/星期几)
     */
    private data class BaseDate(val millis: Long, val adjustDays: Int, val matched: Boolean)

    /**
     * 钟点
     *
     * @param nextDay 「晚上12点」这类要不要落到次日 (见 [PERIOD_MIDNIGHT_WORDS])
     */
    private data class Clock(val hour: Int, val minute: Int, val nextDay: Boolean = false)
}
