package com.jieli.ai.glasses.tool.schedule

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.schedule.ScheduleInfo
import com.jieli.bluetooth.utils.JL_Log
import java.util.Calendar
import java.util.TimeZone

/**
 * PhoneCalendarScheduleManager - [ScheduleManager] 的**手机系统日历**实现
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/15
 * note: 日程存放在手机的系统日历里(CalendarContract), 到点由系统日历 App 弹提醒。眼镜自己还不支持存
 *       日程(SDK 里的 RTC 只有闹钟), 所以这是当前唯一的实现, 由 [ScheduleManagerFactory] 选出来;
 *       设备侧支持日程后本类变成回落实现, 调用方一行不用改。
 *
 * 为什么用 CalendarContract 而不是 AlarmClock 的 SET_ALARM intent: 后者只能**建**闹钟, 没有删除入口
 *       —— 用户说「取消明天8点的提醒」时删不掉, 只能把人丢到闹钟界面自己找。日历 provider 支持
 *       增/查/删, 且到点弹提醒是系统日历 App 的职责, 不需要我们持有 SCHEDULE_EXACT_ALARM。
 *
 * 阻塞式设计: 调用方是 FC 工具线程(本就同步阻塞)与界面的后台线程。这里**不做异步、不包超时** ——
 *       insert/delete 没有取消入口, 超时后只能「假失败」而写入可能仍在后台落地, 结果(用户听到
 *       「没加上」, 提醒其实加上了)比阻塞更难排查。provider 是本机进程间调用、正常毫秒级, 真正的卡死
 *       属于系统级异常, 由整轮的 30s 看门狗兜住; 每次操作的总耗时都记进日志, 真机发现慢 provider
 *       再加围栏。
 *
 * 异常口径: 对外**不抛异常**, 一律折算成 [ScheduleOpResult] / [ScheduleQueryResult]。工具侧抛异常的
 *       代价很大 —— ChatClient.executeTool 会把它变成一句 JSON 错误回填模型, 那条路径**用户听不到
 *       任何解释**。
 *
 * 读写两拨调用方都在这里: AI 对话的 FC 工具([addSchedule] / [deleteSchedules]), 以及
 *       「日程提醒」界面([querySchedules] / [deleteSchedule], 见 ui/function/schedule)。两边必须
 *       共用同一份读写口径 —— 各写各的 CalendarContract 查询, 界面上就会和提醒本身对不上账。
 */
class PhoneCalendarScheduleManager(
    private val context: Context = GlassesApplication.application
) : ScheduleManager {

    companion object {
        private const val TAG = "PhoneCalendarScheduleManager"

        /**
         * 默认事件时长 (分钟)
         *
         * 用户只说「8点提醒我」时没给时长。日历事件需要一个结束时间, 取 30 分钟 —— 它只影响日历里
         * 那一格的长度, 与「几点响」无关。
         */
        private const val DEFAULT_DURATION_MINUTES = 30

        /**
         * 时长下限 (分钟): provider 不接受 0 时长的事件
         */
        private const val MIN_DURATION_MINUTES = 1

        /**
         * 默认提前提醒量 (分钟): 0 = 事件开始时提醒
         */
        private const val DEFAULT_REMINDER_MINUTES = 0

        private const val MINUTES_PER_HOUR = 60
        private const val MILLIS_PER_MINUTE = 60_000L
        private const val MILLIS_PER_DAY = 24 * 60 * 60 * 1000L

        /**
         * 本地日历的账号名
         *
         * 建本地日历时 `NAME` 列**必须**与它一致: provider 用 `NAME` 认日历身份。
         */
        private const val LOCAL_ACCOUNT_NAME = "JL_AI_Glasses"

        /**
         * 本地日历在系统日历 App 里显示的名字
         */
        private const val LOCAL_CALENDAR_DISPLAY_NAME = "AI 助手提醒"

        /**
         * 可写判定门槛: 能改日历内容
         *
         * 低于它的档位(ROOT/READ/FREE_BUSY/RESPOND)只能看或回复邀请, 写事件会被 provider 拒。
         */
        private const val MIN_WRITABLE_ACCESS_LEVEL = CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR

        /**
         * 标题匹配时要忽略的标点
         *
         * 模型两次给的措辞常差在标点上("接孩子" / "接孩子。" / "接孩子的提醒"), 不归一化就会漏匹配。
         */
        private val PUNCTUATIONS = "，。、,.!！?？;；:：\"'“”‘’()（）【】[]-—_ \t".toSet()

        private val CALENDAR_PROJECTION = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME
        )

        /**
         * Instances 的投影: 只取 CalendarContract 官方稳定列
         *
         * 别加冷门列 —— 个别 OEM 的 provider 缺列时会直接抛 IllegalArgumentException, 而不是忽略它。
         * 我们要的标题/事件ID/实例时间/重复规则都在这里了。
         */
        private val INSTANCE_PROJECTION = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.CALENDAR_ID,
            CalendarContract.Instances.RRULE
        )

        /**
         * 查「下一次触发时刻」的时间窗长度 (天)
         *
         * 它是**采样窗口**而不是有效期: 只要覆盖最长的重复周期即可 —— 月重复里 DTSTART 落在 31 号时
         * (2 月没有 31 号)最远会跳到约 59 天之后, 62 天留够余量。
         *
         * 窗口的定位见 [querySchedules]: 它只负责「找下一次」, 窗口里没有**不等于**已过期(今年设的
         * 「明年3月1日」同样不在窗口里)。代价是用户后来在系统日历里把日程改成**按年**重复时, 下一次
         * 落在这个窗口外、会显示成原定时间 —— 我们写入的重复规则里没有按年, 这种情况只可能来自
         * 用户手动改过。
         */
        private const val NEXT_WINDOW_DAYS = 62L

        /**
         * 查「下一次触发时刻」的投影: 事件 ID + 实例开始时间
         */
        private val NEXT_START_PROJECTION = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.BEGIN
        )

        /**
         * 查本 App 日程列表的投影
         *
         * 要带 RRULE: 列表里的重复方式是它译回来的(见 [repeatOf])。
         */
        private val APP_EVENT_PROJECTION = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.CALENDAR_ID,
            CalendarContract.Events.RRULE
        )

        /**
         * 重复方式 → RRULE; 不重复返回 null
         *
         * null 表示**不写 RRULE 列**, 而不是写空串 —— 空串会被 provider 当成非法规则。
         *
         * weekday 必须带 BYDAY: 「每周一到周五」靠 DTSTART 的星期几推不出来。
         * 其余几种不写 BYDAY/BYMONTHDAY: 按 DTSTART 的星期几/日号重复本就是 RFC5545 的默认行为,
         * 多写一处只多一个可能与 DTSTART 不一致的地方。
         *
         * @param repeat 重复方式 (见 [ScheduleRepeat])
         */
        private fun rruleOf(repeat: Int): String? = when (repeat) {
            ScheduleRepeat.HOURLY -> "FREQ=HOURLY"
            ScheduleRepeat.DAILY -> "FREQ=DAILY"
            ScheduleRepeat.WEEKLY -> "FREQ=WEEKLY"
            ScheduleRepeat.MONTHLY -> "FREQ=MONTHLY"
            ScheduleRepeat.WEEKDAY -> "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR"
            else -> null
        }

        /**
         * RRULE → 重复方式 (见 [ScheduleRepeat]); 认不出来的一律按不重复
         *
         * 只认我们自己写进去的那几条规则(见 [rruleOf]): 用户在系统日历里改过的重复方式(按年、隔两周…)会
         * 落到 else 上 —— 与其猜一个相近的重复方式显示给用户, 不如按不重复回, 展示的就是它原定时间。
         */
        private fun repeatOf(rrule: String?): Int = when (rrule?.trim()) {
            "FREQ=HOURLY" -> ScheduleRepeat.HOURLY
            "FREQ=DAILY" -> ScheduleRepeat.DAILY
            "FREQ=WEEKLY" -> ScheduleRepeat.WEEKLY
            "FREQ=MONTHLY" -> ScheduleRepeat.MONTHLY
            "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR" -> ScheduleRepeat.WEEKDAY
            else -> ScheduleRepeat.NONE
        }

        /**
         * 分钟 → RFC2445 的 DURATION 串 ("PT30M" / "PT1H" / "PT1H30M")
         *
         * 格式必须是 `PT..`: 写成 "P30M" 会被 provider 判非法。
         */
        private fun durationOf(minutes: Int): String {
            val total = minutes.coerceAtLeast(MIN_DURATION_MINUTES)
            val hours = total / MINUTES_PER_HOUR
            val rest = total % MINUTES_PER_HOUR
            return when {
                hours > 0 && rest > 0 -> "PT${hours}H${rest}M"
                hours > 0 -> "PT${hours}H"
                else -> "PT${rest}M"
            }
        }

        /**
         * 把标题归一化成可比较的形态 (只留字与数字, 去空白与标点)
         */
        private fun normalizeForMatch(text: String): String =
            text.filterNot { it.isWhitespace() || it in PUNCTUATIONS }
    }

    /* ---------------------------------------- *
     * 函数
     * ---------------------------------------- */

    /**
     * 新增日程并挂上提醒
     *
     * 只认 [ScheduleInfo] 里的名称/时间/重复方式/是否开启; 序号与类型由本实现分配(见
     * [ScheduleOpResult.Added] 的 id)。关闭的日程也照样写进日历, 只是**不挂提醒行**(见 [applyReminder])
     * —— 记录留着、到点不响, 正是用户要的「先关掉」。事件时长、提前多久提醒取本实现的默认值
     * (见 [DEFAULT_DURATION_MINUTES] / [DEFAULT_REMINDER_MINUTES]): 它们只影响日历里那一格画多长和
     * 提醒挂在哪个时刻, 调用方都不需要传。
     *
     * @return 结果; 失败时是 [ScheduleOpResult.NoPermission] / [ScheduleOpResult.NoStore]
     *         / [ScheduleOpResult.Failed]
     */
    override fun addSchedule(schedule: ScheduleInfo): ScheduleOpResult {
        val startedAt = System.currentTimeMillis()
        return try {
            val repeat = schedule.repeat
            val rrule = rruleOf(repeat)
            // 「工作日」的起点若落在周末, 顺延到下一个周一(同一钟点): 周六说「每个工作日8点提醒我」
            // 时, 若照原样写, 日历里第一个实例会落在周六 —— 与「工作日」自相矛盾。
            val start = if (repeat == ScheduleRepeat.WEEKDAY) {
                clampToWeekday(schedule.dateTime)
            } else {
                schedule.dateTime
            }
            val duration = DEFAULT_DURATION_MINUTES.coerceAtLeast(MIN_DURATION_MINUTES)
            // 优先写进用户已有的可写日历; 一本都没有时(国内 ROM 常见)自建一本本地日历兜底
            val calendar = queryWritableCalendars(requireVisible = true).firstOrNull()
                ?: createLocalCalendar()
                ?: return fail("addSchedule", startedAt, "no writable calendar.", ScheduleOpResult.NoStore)
            val eventId =
                insertEvent(calendar.id, schedule.name, start, rrule, duration, schedule.isEnable)
                    ?: return fail(
                        "addSchedule", startedAt,
                        "insert event failed.", ScheduleOpResult.Failed
                    )
            // 关闭的日程一样要写进去(记录留着), 只是不挂提醒 —— 到点响不响只取决于提醒行
            if (!applyReminder(eventId, schedule.isEnable)) {
                // 回滚: 没有提醒的事件对用户毫无价值(他要的是到点响), 留在日历里反而让他以为设好了。
                // 失败就什么都不留下 —— 要么成功, 要么干净地失败。
                JL_Log.w(TAG, "addSchedule", "insert reminder failed, rollback event $eventId.")
                deleteReminders(eventId)
                deleteEvent(eventId)
                return fail("addSchedule", startedAt, "insert reminder failed.", ScheduleOpResult.Failed)
            }
            JL_Log.i(
                TAG, "addSchedule",
                "done in ${System.currentTimeMillis() - startedAt}ms. eventId=$eventId, " +
                        "calendar=${calendar.displayName}(${calendar.id}), repeat=$repeat"
            )
            ScheduleOpResult.Added(eventId, calendar.displayName)
        } catch (e: SecurityException) {
            fail("addSchedule", startedAt, "security exception. $e", ScheduleOpResult.NoPermission)
        } catch (e: Exception) {
            fail("addSchedule", startedAt, "throw. $e", ScheduleOpResult.Failed)
        }
    }

    /**
     * 修改日程提醒 (详情页保存一条已有的日程)
     *
     * 名称/时间/重复方式/开关整体重写一遍; **不换日历** —— 新增时已经定下写进哪本, 改一条不该顺手把
     * 它搬到别处。开关的处理见 [applyReminder]。
     *
     * @param schedule 要保存的日程, 用它的序号定位
     * @return [ScheduleOpResult.Updated] / [ScheduleOpResult.NoPermission] / [ScheduleOpResult.Failed]
     */
    override fun updateSchedule(schedule: ScheduleInfo): ScheduleOpResult {
        val startedAt = System.currentTimeMillis()
        return try {
            val repeat = schedule.repeat
            val rrule = rruleOf(repeat)
            // 与新增同一套口径(工作日顺延、时长下限), 见 [addSchedule]
            val start = if (repeat == ScheduleRepeat.WEEKDAY) {
                clampToWeekday(schedule.dateTime)
            } else {
                schedule.dateTime
            }
            val duration = DEFAULT_DURATION_MINUTES.coerceAtLeast(MIN_DURATION_MINUTES)
            if (updateEvent(schedule.id, schedule.name, start, rrule, duration, schedule.isEnable) <= 0) {
                // 一行都没改到: 事件已经不在了(用户在系统日历里删过, 详情页还开着), 或者 provider 拒收。
                // 不能当成功 —— 详情页会收工走人, 用户以为改好了, 回到列表却还是老样子
                return fail(
                    "updateSchedule", startedAt,
                    "update event failed. eventId=${schedule.id}", ScheduleOpResult.Failed
                )
            }
            if (!applyReminder(schedule.id, schedule.isEnable)) {
                return fail(
                    "updateSchedule", startedAt,
                    "reminder not applied. eventId=${schedule.id}", ScheduleOpResult.Failed
                )
            }
            JL_Log.i(
                TAG, "updateSchedule",
                "done in ${System.currentTimeMillis() - startedAt}ms. eventId=${schedule.id}, " +
                        "repeat=$repeat, enable=${schedule.isEnable}"
            )
            ScheduleOpResult.Updated(schedule.id)
        } catch (e: SecurityException) {
            fail("updateSchedule", startedAt, "security exception. $e", ScheduleOpResult.NoPermission)
        } catch (e: Exception) {
            fail("updateSchedule", startedAt, "throw. $e", ScheduleOpResult.Failed)
        }
    }

    /**
     * 在时间窗内删除日程 (标题模糊匹配, 命中多条**全部删除**)
     *
     * 只在**本 App 创建**的事件里找 (与列表页 [queryAppEvents] 同一归属判据): 用户自己的日历事件
     * 不归 AI 管, 不能被一句「取消明天 8 点的提醒」连带删掉。
     *
     * @param startTime 窗口起点(含)
     * @param endTime 窗口终点(含)
     * @param titleQuery 标题关键词; 空串 = 只看时间窗
     * @return [ScheduleOpResult.Deleted] (count 可能为 0 = 窗口内没有匹配, 这不是失败)
     */
    override fun deleteSchedules(startTime: Long, endTime: Long, titleQuery: String): ScheduleOpResult {
        val startedAt = System.currentTimeMillis()
        return try {
            // 删除**不过滤 VISIBLE**: 用户可能把日历在系统日历 App 里隐藏了, 但提醒还响着, 这时
            // 「删不掉」比「误删」更让人困惑。只读的订阅/节假日日历本来就被 access 门槛挡在外面。
            val calendars = queryWritableCalendars(requireVisible = false)
            if (calendars.isEmpty()) {
                return fail(
                    "deleteSchedules", startedAt,
                    "no writable calendar.", ScheduleOpResult.NoStore
                )
            }
            val nameById = calendars.associate { it.id to it.displayName }
            // **只在本 App 创建的事件里找**: 上面那批是「所有可写日历」, 用户自己的 Google/厂商日历也在
            // 里面, 而这里标题是双向模糊匹配、时间窗又只是「明天 8 点」前后各留一段 —— 不过滤就会把用户
            // 自己在那个时间段的日程一并删掉(不可逆)。归属判据与列表页 [queryAppEvents] 完全一致
            // (Events.CUSTOM_APP_PACKAGE, 插入时由 [eventValues] 写入)。
            val appEventIds = queryAppEvents().mapTo(HashSet()) { it.eventId }
            val instances = queryInstances(startTime, endTime, calendars.map { it.id }, titleQuery)
                .filter { it.eventId in appEventIds }
            if (instances.isEmpty()) {
                JL_Log.i(TAG, "deleteSchedules", "no matched instance. window=[$startTime, $endTime], title=$titleQuery")
                return ScheduleOpResult.Deleted(0, 0, emptyList(), emptyList())
            }
            var deleted = 0
            var recurringCount = 0
            val titles = mutableListOf<String>()
            val stores = mutableListOf<String>()
            instances.forEach { instance ->
                if (deleteEventAndReminders(instance.eventId) > 0) {
                    deleted++
                    if (instance.recurring) recurringCount++
                    titles.add(instance.title)
                    nameById[instance.calendarId]?.let { stores.add(it) }
                }
            }
            JL_Log.i(
                TAG, "deleteSchedules",
                "done in ${System.currentTimeMillis() - startedAt}ms. matched=${instances.size}, " +
                        "deleted=$deleted, recurring=$recurringCount, title=$titleQuery"
            )
            ScheduleOpResult.Deleted(deleted, recurringCount, titles, stores)
        } catch (e: SecurityException) {
            fail("deleteSchedules", startedAt, "security exception. $e", ScheduleOpResult.NoPermission)
        } catch (e: Exception) {
            fail("deleteSchedules", startedAt, "throw. $e", ScheduleOpResult.Failed)
        }
    }

    /**
     * 删除**单条**日程 (「日程提醒」界面的左滑删除)
     *
     * 与 [deleteSchedules] 只是入口不同: 那边按「时间窗 + 标题」找人删(AI 对话里用户说「取消明天的
     * 提醒」, 我们手里只有一句自然语言); 这边拿的是列表里那一条的事件 ID, 不需要再匹配, 也就不会
     * 误伤同名的其它日程。
     *
     * @param schedule 列表里的一条; 用它的序号(即日历事件 ID)定位
     * @return [ScheduleOpResult.Deleted] (count 恒为 1) / [ScheduleOpResult.NoPermission]
     *         / [ScheduleOpResult.Failed]
     */
    override fun deleteSchedule(schedule: ScheduleInfo): ScheduleOpResult {
        val startedAt = System.currentTimeMillis()
        return try {
            if (deleteEventAndReminders(schedule.id) <= 0) {
                // 一行都没删掉: 事件已经不在了(用户在系统日历里删过, 列表还是打开那一刻查的), 或者
                // provider 拒收。两种都得让界面知道这次没删成 —— 默默当成功, 用户下次进来还会看到它
                return fail(
                    "deleteSchedule", startedAt,
                    "delete event failed. eventId=${schedule.id}",
                    ScheduleOpResult.Failed
                )
            }
            JL_Log.i(
                TAG, "deleteSchedule",
                "done in ${System.currentTimeMillis() - startedAt}ms. eventId=${schedule.id}, " +
                        "title=${schedule.name}"
            )
            ScheduleOpResult.Deleted(1, 0, listOf(schedule.name), emptyList())
        } catch (e: SecurityException) {
            fail("deleteSchedule", startedAt, "security exception. $e", ScheduleOpResult.NoPermission)
        } catch (e: Exception) {
            fail("deleteSchedule", startedAt, "throw. $e", ScheduleOpResult.Failed)
        }
    }

    /**
     * 查询本 App 创建的全部日程提醒
     *
     * 「本 App 创建的」有两条判定, 满足其一即可(见 [queryAppEvents]):
     * ① 事件带着本 App 的包名标记 —— 新写入的事件都会打上(见 [insertEvent]);
     * ② 事件落在本 App 自建的本地日历里 —— 那本日历只有我们往里写。
     * 第②条是给**打标记之前**就写进去的老数据兜底的: 标记是后加的, 老事件身上没有。
     *
     * 计划中/已过期不解析 RRULE, 只看两件事: 事件的原定时间在不在未来、未来窗口内还有没有实例
     * (见 [queryNextStarts])。「窗口内没有实例」**不能**单独当作已过期 —— 今年设的「明年3月1日」
     * 同样不在窗口里, 却显然该算计划中; 所以还要看原定时间: 它已经过去了才算过期。
     *
     * @return 成功时按「计划中(近→远) + 已过期(新→旧)」排序; 失败时是
     *         [ScheduleQueryResult.NoPermission] / [ScheduleQueryResult.Failed]
     */
    override fun querySchedules(): ScheduleQueryResult {
        val startedAt = System.currentTimeMillis()
        return try {
            // 取一次「现在」贯穿全程: 各条日程按同一个时刻判前后, 不会出现一条算计划中、另一条算已过期
            // 而两条时间其实一样
            val now = System.currentTimeMillis()
            val events = queryAppEvents()
            val enabledIds = queryEventIdsWithReminder(events.map { it.eventId })
            val nextStartById = queryNextStarts(events.map { it.calendarId }.distinct(), now)
            val schedules = events.map { event ->
                val nextStart = nextStartById[event.eventId]
                ScheduleInfo(
                    id = event.eventId,
                    type = ScheduleManager.TYPE_NORMAL,
                    name = event.title,
                    // 计划中优先展示**下一次**触发时刻(重复日程的系列起点可能在过去), 窗口里没有就用
                    // 原定时间(单次日程、以及还没到第一次的重复日程)。已过期不占字段: 调用方拿它跟当前
                    // 时间一比就知道(见 ScheduleInfo 的说明)
                    dateTime = nextStart ?: event.startMillis,
                    repeat = repeatOf(event.rrule),
                    isEnable = enabledIds.contains(event.eventId)
                )
            }
            // 计划中在前、时间升序(最近要发生的排最前); 已过期在后、时间倒序(最近过期的排最前)。
            // 已过期不占字段: 日程时间已经过去就是过期(见 ScheduleInfo), 与列表页的判定同一口径
            val (planned, expired) = schedules.partition { it.dateTime > now }
            val sorted = planned.sortedBy { it.dateTime } + expired.sortedByDescending { it.dateTime }
            JL_Log.i(
                TAG, "querySchedules",
                "done in ${System.currentTimeMillis() - startedAt}ms. total=${sorted.size}, " +
                        "expired=${expired.size}"
            )
            ScheduleQueryResult.Success(sorted)
        } catch (e: SecurityException) {
            fail("querySchedules", startedAt, "security exception. $e", ScheduleQueryResult.NoPermission)
        } catch (e: Exception) {
            fail("querySchedules", startedAt, "throw. $e", ScheduleQueryResult.Failed)
        }
    }

    /* ---------------------------------------- *
     * 私有实现 (按调用顺序)
     * ---------------------------------------- */

    /**
     * 统一记一次失败日志并给出结果
     *
     * 每个失败出口都要打日志: 用户听到的只是一句话术, 而「为什么失败」只能从日志里看
     * (权限被撤? 没有可写日历? provider 拒收?)。
     */
    private fun <T> fail(op: String, startedAt: Long, reason: String, result: T): T {
        JL_Log.w(TAG, op, "failed in ${System.currentTimeMillis() - startedAt}ms. $reason")
        return result
    }

    /**
     * 查可写日历, 按「权限高优先、同级按 id」排序
     *
     * 排序是必须的: provider 不保证返回顺序, 不排序时同一句话在两台手机上会写进不同的日历,
     * 复盘时对不上账。
     *
     * @param requireVisible 是否要求日历可见 —— 新增要(别往用户看不到的日历里写),
     *        删除不要(理由见 [deleteSchedules])
     */
    private fun queryWritableCalendars(requireVisible: Boolean): List<CalendarInfo> {
        val selection = buildString {
            append(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL).append(" >= ?")
            if (requireVisible) {
                append(" AND ").append(CalendarContract.Calendars.VISIBLE).append(" = 1")
            }
            append(" AND ").append(CalendarContract.Calendars.DELETED).append(" = 0")
        }
        val sortOrder = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} DESC, " +
                "${CalendarContract.Calendars._ID} ASC"
        val calendars = mutableListOf<CalendarInfo>()
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            CALENDAR_PROJECTION,
            selection,
            arrayOf(MIN_WRITABLE_ACCESS_LEVEL.toString()),
            sortOrder
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                calendars.add(CalendarInfo(cursor.getLong(0), cursor.getString(1).orEmpty()))
            }
        }
        return calendars
    }

    /**
     * 建一本本 App 的本地日历 (不依赖任何账号), 供一台可写日历都没有的设备兜底
     *
     * 这是 Android 官方给出的「应用自建本地日历」配方: 必须同时带上 `CALLER_IS_SYNCADAPTER` 与
     * `ACCOUNT_TYPE_LOCAL` 才建得出来, `NAME` 列要与 `ACCOUNT_NAME` 一致, `OWNER_ACCOUNT` 必填。
     *
     * 建成功之后它就在系统里了, 下次查询直接命中, **不会重复建**。部分 ROM 的 provider 会拒绝
     * (返回 null 或抛异常) —— 调用方按「没有可写日历」回话术, 这里不重试: 重试只会让用户多等。
     *
     * @return 建好的日历; 建不出来返回 null
     */
    private fun createLocalCalendar(): CalendarInfo? {
        val uri = CalendarContract.Calendars.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, LOCAL_ACCOUNT_NAME)
            .appendQueryParameter(
                CalendarContract.Calendars.ACCOUNT_TYPE,
                CalendarContract.ACCOUNT_TYPE_LOCAL
            )
            .build()
        val values = ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, LOCAL_ACCOUNT_NAME)
            put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(CalendarContract.Calendars.NAME, LOCAL_ACCOUNT_NAME)
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, LOCAL_CALENDAR_DISPLAY_NAME)
            put(CalendarContract.Calendars.OWNER_ACCOUNT, LOCAL_ACCOUNT_NAME)
            put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
            put(CalendarContract.Calendars.VISIBLE, 1)
            put(CalendarContract.Calendars.SYNC_EVENTS, 1)
            put(
                CalendarContract.Calendars.CALENDAR_COLOR,
                ContextCompat.getColor(context, R.color.blue_3D9AFF)
            )
        }
        // 用 lastPathSegment 而不是 ContentUris.parseId: 个别 ROM 返回的 URI 结构不规范,
        // parseId 会抛 NumberFormatException
        val id = context.contentResolver.insert(uri, values)?.lastPathSegment?.toLongOrNull()
            ?: return null
        JL_Log.i(TAG, "createLocalCalendar", "created local calendar. id=$id")
        return CalendarInfo(id, LOCAL_CALENDAR_DISPLAY_NAME)
    }

    /**
     * 插入事件
     *
     * @return 事件 ID; 失败返回 null
     */
    private fun insertEvent(
        calendarId: Long,
        title: String,
        startMillis: Long,
        rrule: String?,
        durationMinutes: Int,
        enabled: Boolean
    ): Long? {
        val values = eventValues(title, startMillis, rrule, durationMinutes, enabled)
        // CALENDAR_ID 只在新增时定(修改不换日历), 所以不进 [eventValues]
        values.put(CalendarContract.Events.CALENDAR_ID, calendarId)
        return context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?.lastPathSegment?.toLongOrNull()
    }

    /**
     * 更新事件 (修改日程的落库动作)
     *
     * @return 更新的行数; 0 = 这条事件已经不在了
     */
    private fun updateEvent(
        eventId: Long,
        title: String,
        startMillis: Long,
        rrule: String?,
        durationMinutes: Int,
        enabled: Boolean
    ): Int = context.contentResolver.update(
        CalendarContract.Events.CONTENT_URI,
        eventValues(title, startMillis, rrule, durationMinutes, enabled),
        "${CalendarContract.Events._ID} = ?",
        arrayOf(eventId.toString())
    )

    /**
     * 事件的列值 (新增与修改共用)
     *
     * 合在一处是因为 DTEND/DURATION/RRULE 之间带着 provider 的硬约束(见下面注释), 两处各写一遍迟早漂
     * 掉。**反向清理**也在这里: 把一条重复日程改成不重复时, RRULE/DURATION 必须显式置空 —— 留着旧
     * 规则, 日历里仍按老的重复方式响。
     *
     * @param enabled 是否要提醒; 它决定 `HAS_ALARM`(见下方注释)
     */
    private fun eventValues(
        title: String,
        startMillis: Long,
        rrule: String?,
        durationMinutes: Int,
        enabled: Boolean
    ): ContentValues = ContentValues().apply {
        put(CalendarContract.Events.TITLE, title)
        put(CalendarContract.Events.DTSTART, startMillis)
        if (rrule == null) {
            put(CalendarContract.Events.DTEND, startMillis + durationMinutes * MILLIS_PER_MINUTE)
            putNull(CalendarContract.Events.RRULE)
            putNull(CalendarContract.Events.DURATION)
        } else {
            // 重复事件用 DURATION 而不是 DTEND: provider 同时收到 RRULE 与 DTEND 会直接拒
            // (IllegalArgumentException), RFC5545 也要求重复事件用 DURATION 表达时长。
            put(CalendarContract.Events.RRULE, rrule)
            put(CalendarContract.Events.DURATION, durationOf(durationMinutes))
            putNull(CalendarContract.Events.DTEND)
        }
        // EVENT_TIMEZONE: DTSTART 是本地时区的 epoch 毫秒, 这里必须同源(也见 ScheduleTimeParser 里
        // 「时区后缀一律丢弃」的口径), 否则同一时刻在日历里会平移。个别 ROM 缺它还会直接拒收。
        put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
        // HAS_ALARM 是冗余列(provider 按 Reminders 表维护), 但显式写更保险: 个别 ROM 的日历 App 只按
        // 这一列决定要不要画铃铛。关掉的日程写成 0 —— 那正是「记录还在、但不提醒」在日历里的样子
        put(CalendarContract.Events.HAS_ALARM, if (enabled) 1 else 0)
        put(CalendarContract.Events.STATUS, CalendarContract.Events.STATUS_CONFIRMED)
        // 事件来源标记: 「日程提醒」界面靠它认出「哪些日程是这个 App 建的」(见 queryAppEvents)。
        // 它也是 CalendarContract 特意给 App 留的列 —— 我们往**用户自己的日历**里也写事件, 不标记
        // 就再也分不清哪条是我们建的。
        put(CalendarContract.Events.CUSTOM_APP_PACKAGE, context.packageName)
    }

    /**
     * 把事件的提醒行调成「开」或「关」
     *
     * 「关闭日程」= **删提醒行、留事件**: 到点响不响只取决于 Reminders 表, 事件还在, 列表里也就还能
     * 看到这条日程 —— 用户要的正是「记录留着, 但别再响」。
     *
     * 开着的时候**已经挂着提醒就不动它**: 用户可能在系统日历里把提前量改成了「提前10分钟」, 每次保存
     * 都重挂一遍会把他的设置抹掉(还会多挂一条, 到点响两次)。
     *
     * @return 开启时事件是否挂着提醒(关闭没有失败一说)
     */
    private fun applyReminder(eventId: Long, enabled: Boolean): Boolean {
        if (!enabled) {
            deleteReminders(eventId)
            return true
        }
        if (hasReminder(eventId)) return true
        return insertReminder(eventId, DEFAULT_REMINDER_MINUTES)
    }

    /**
     * 事件是否已经挂着提醒
     */
    private fun hasReminder(eventId: Long): Boolean {
        context.contentResolver.query(
            CalendarContract.Reminders.CONTENT_URI,
            arrayOf(CalendarContract.Reminders._ID),
            "${CalendarContract.Reminders.EVENT_ID} = ?",
            arrayOf(eventId.toString()),
            null
        )?.use { cursor ->
            return cursor.moveToFirst()
        }
        return false
    }

    /**
     * 给事件挂一条提醒
     *
     * 光写事件的 `HAS_ALARM` 列**不会响**, 必须往 Reminders 表插一行 —— 这条链路存在的意义就是
     * 「到点响」, 所以调用方在它失败时会回滚整个事件。
     */
    private fun insertReminder(eventId: Long, minutes: Int): Boolean {
        val values = ContentValues().apply {
            put(CalendarContract.Reminders.EVENT_ID, eventId)
            put(CalendarContract.Reminders.MINUTES, minutes)
            put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
        }
        return context.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, values) != null
    }

    /**
     * 查时间窗内命中的事件实例 (已按事件 ID 去重、已按标题过滤)
     *
     * **必须用 Instances 而不是 Events 开窗**: 重复日程在 Events 表里只有一行, 且 DTSTART 是
     * **系列起点**(可能在过去), 按 `Events.DTSTART` 开窗永远查不到「明天8点」那条每天提醒。
     * Instances 把重复规则展开成具体实例, 窗口内命中的 BEGIN 才是用户说的「明天8点」。
     *
     * @param calendarIds 只查这些日历(可写日历), 逗号拼进 selection —— 它们来自我们自己的查询,
     *        是 Long, 没有注入风险; 日历数量也远够不上 SQLite 的 IN 上限
     */
    private fun queryInstances(
        windowStart: Long,
        windowEnd: Long,
        calendarIds: List<Long>,
        titleQuery: String
    ): List<InstanceInfo> {
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        // appendId 两次: 第一个进 begin、第二个进 end, 这是 provider 约定的取参方式
        ContentUris.appendId(builder, windowStart)
        ContentUris.appendId(builder, windowEnd)
        val selection = CalendarContract.Instances.CALENDAR_ID +
                " IN (" + calendarIds.joinToString(",") + ")"
        val matched = LinkedHashMap<Long, InstanceInfo>()
        context.contentResolver.query(
            builder.build(),
            INSTANCE_PROJECTION,
            selection,
            null,
            "${CalendarContract.Instances.BEGIN} ASC"
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val eventId = cursor.getLong(0)
                // 重复日程在窗口内会展开成多条实例, 按事件 ID 去重: 否则同一个事件会被删两次,
                // 「删掉了几条」也会多算
                if (matched.containsKey(eventId)) continue
                val title = cursor.getString(2).orEmpty()
                // 标题在**内存里**匹配, 不进 SQL:
                // ① 模型两次给的措辞可能不同("接孩子" / "接孩子的提醒"), SQL LIKE 只能单向包含;
                // ② LIKE 还要转义 % 和 _, 中文标题里带这些字符不算罕见;
                // ③ 真正需要 provider 过滤的只有时间窗(它同时把 Instances 的展开量限制住了),
                //    几十行的结果集在内存里过滤的成本可以忽略。
                if (!matches(title, titleQuery)) continue
                matched[eventId] = InstanceInfo(
                    eventId = eventId,
                    begin = cursor.getLong(1),
                    title = title,
                    calendarId = cursor.getLong(3),
                    recurring = !cursor.getString(4).isNullOrBlank()
                )
            }
        }
        return matched.values.toList()
    }

    /**
     * 删掉一个事件及其提醒行
     *
     * 先删提醒行再删事件: 依赖 provider 的外键级联不可控(各家 ROM 实现有差异), 残留的提醒行会让
     * 「已经删掉的日程」继续响 —— 这是用户唯一无法自行理解的故障表现。
     *
     * @return 事件被删掉的行数 (>0 表示事件确实没了)
     */
    private fun deleteEventAndReminders(eventId: Long): Int {
        deleteReminders(eventId)
        return deleteEvent(eventId)
    }

    /**
     * 删除提醒行
     *
     * @return 删除的行数
     */
    private fun deleteReminders(eventId: Long): Int =
        context.contentResolver.delete(
            CalendarContract.Reminders.CONTENT_URI,
            "${CalendarContract.Reminders.EVENT_ID} = ?",
            arrayOf(eventId.toString())
        )

    /**
     * 删除事件
     *
     * 重复日程在 Events 表里只有一行, 删这一行 = **整串规则一起删**。这是刻意的: 用户说「取消每天
     * 8点的提醒」要的是「别再提醒」, 不是「只跳过明天那一次」。单次例外(EXDATE / 原实例)要写
     * `Events.CONTENT_EXCEPTION_URI`, 语义复杂且用户几乎不会这么说。
     *
     * @return 删除的行数
     */
    private fun deleteEvent(eventId: Long): Int =
        context.contentResolver.delete(
            CalendarContract.Events.CONTENT_URI,
            "${CalendarContract.Events._ID} = ?",
            arrayOf(eventId.toString())
        )

    /**
     * 查本 App 创建的事件
     *
     * selection 里的 `CUSTOM_APP_PACKAGE` 是 CalendarContract 给「这个事件是哪个 App 建的」留的
     * 官方列(见 [insertEvent]), 也是「应用创建的日程」这条需求的立足点 —— 我们从**不**按「有可写
     * 权限的日历」去捞事件: 那会把用户自己建的事件一起捞进来, 界面上就会出现他从没让眼镜设过的提醒。
     *
     * OR 后面的本地日历判定是给老数据兜底的(理由见 [querySchedules])。日历 ID 是我们自己查出来的
     * Long, 拼进 selection 没有注入风险, 数量也远够不上 SQLite 的 IN 上限。
     */
    private fun queryAppEvents(): List<AppEvent> {
        val localCalendarIds = queryAppLocalCalendarIds()
        val selection = buildString {
            append(CalendarContract.Events.DELETED).append(" = 0 AND (")
            append(CalendarContract.Events.CUSTOM_APP_PACKAGE).append(" = ?")
            if (localCalendarIds.isNotEmpty()) {
                append(" OR ").append(CalendarContract.Events.CALENDAR_ID)
                append(" IN (").append(localCalendarIds.joinToString(",")).append(")")
            }
            append(")")
        }
        val events = mutableListOf<AppEvent>()
        context.contentResolver.query(
            CalendarContract.Events.CONTENT_URI,
            APP_EVENT_PROJECTION,
            selection,
            arrayOf(context.packageName),
            "${CalendarContract.Events.DTSTART} ASC"
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                events.add(
                    AppEvent(
                        eventId = cursor.getLong(0),
                        title = cursor.getString(1).orEmpty(),
                        startMillis = cursor.getLong(2),
                        calendarId = cursor.getLong(3),
                        rrule = cursor.getString(4)
                    )
                )
            }
        }
        return events
    }

    /**
     * 查本 App 自建本地日历的 ID (见 [createLocalCalendar])
     *
     * 按 `ACCOUNT_NAME` 认: 建的时候 NAME/ACCOUNT_NAME 用的都是 [LOCAL_ACCOUNT_NAME], 那是这本日历
     * 的身份。
     */
    private fun queryAppLocalCalendarIds(): List<Long> {
        val ids = mutableListOf<Long>()
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID),
            "${CalendarContract.Calendars.ACCOUNT_NAME} = ?",
            arrayOf(LOCAL_ACCOUNT_NAME),
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                ids.add(cursor.getLong(0))
            }
        }
        return ids
    }

    /**
     * 查这些事件里哪些挂着提醒 (即列表里的「已开启」)
     *
     * 不读 `Events.HAS_ALARM`: 那列由 provider 按 Reminders 表维护, 各家 ROM 什么时候刷新它不一定;
     * 提醒行本身才是「到点响不响」的唯一依据(见 [applyReminder])。
     *
     * @param eventIds 本 App 的事件 ID
     * @return 挂着提醒的事件 ID
     */
    private fun queryEventIdsWithReminder(eventIds: List<Long>): Set<Long> {
        if (eventIds.isEmpty()) return emptySet()
        val enabledIds = mutableSetOf<Long>()
        context.contentResolver.query(
            CalendarContract.Reminders.CONTENT_URI,
            arrayOf(CalendarContract.Reminders.EVENT_ID),
            "${CalendarContract.Reminders.EVENT_ID} IN (${eventIds.joinToString(",")})",
            null,
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                enabledIds.add(cursor.getLong(0))
            }
        }
        return enabledIds
    }

    /**
     * 查未来窗口内每个事件的**下一次**触发时刻
     *
     * 必须用 Instances 而非 Events.DTSTART: 重复日程在 Events 表里只有一行, DTSTART 是**系列起点**
     * (可能在过去), 直接读它会把「每天8点」显示成很久以前的时间。
     *
     * @param calendarIds 只查这些日历 —— 即本 App 事件所在的那几本(它们可能分散在用户自己的日历里)
     * @return 事件 ID → 下一次触发时刻; 窗口内没有任何实例的事件不会出现在结果里
     */
    private fun queryNextStarts(calendarIds: List<Long>, now: Long): Map<Long, Long> {
        if (calendarIds.isEmpty()) return emptyMap()
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        // appendId 两次: 第一个进 begin、第二个进 end, 这是 provider 约定的取参方式
        ContentUris.appendId(builder, now)
        ContentUris.appendId(builder, now + NEXT_WINDOW_DAYS * MILLIS_PER_DAY)
        val selection = CalendarContract.Instances.CALENDAR_ID +
                " IN (" + calendarIds.joinToString(",") + ")"
        val nextStarts = HashMap<Long, Long>()
        context.contentResolver.query(
            builder.build(),
            NEXT_START_PROJECTION,
            selection,
            null,
            "${CalendarContract.Instances.BEGIN} ASC"
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val eventId = cursor.getLong(0)
                // 已按 BEGIN 升序, 每个事件的**第一条**就是它的下一次; 重复日程在窗口内会展开成很多
                // 条, 后面的丢掉
                if (!nextStarts.containsKey(eventId)) {
                    nextStarts[eventId] = cursor.getLong(1)
                }
            }
        }
        return nextStarts
    }

    /**
     * 标题匹配: 归一化后**双向**包含即算命中
     *
     * 双向是为了容忍模型措辞的伸缩("接孩子" vs "接孩子的提醒")。关键词为空时时间窗内全算命中。
     */
    private fun matches(storedTitle: String, titleQuery: String): Boolean {
        val query = normalizeForMatch(titleQuery)
        if (query.isEmpty()) return true
        val stored = normalizeForMatch(storedTitle)
        if (stored.isEmpty()) return false
        return stored.contains(query) || query.contains(stored)
    }

    /**
     * 「工作日」的起点若落在周末, 顺延到下一个周一 (同一钟点)
     */
    private fun clampToWeekday(startMillis: Long): Long {
        val calendar = Calendar.getInstance().apply { timeInMillis = startMillis }
        val extraDays = when (calendar.get(Calendar.DAY_OF_WEEK)) {
            Calendar.SATURDAY -> 2
            Calendar.SUNDAY -> 1
            else -> 0
        }
        if (extraDays == 0) return startMillis
        val clamped = calendar.apply { add(Calendar.DAY_OF_MONTH, extraDays) }.timeInMillis
        JL_Log.i(TAG, "clampToWeekday", "start is on weekend, move to next Monday.")
        return clamped
    }

    /* ---------------------------------------- *
     * 内部类
     * ---------------------------------------- */

    /**
     * 可写日历
     */
    private data class CalendarInfo(val id: Long, val displayName: String)

    /**
     * 时间窗内命中的事件实例
     */
    private data class InstanceInfo(
        val eventId: Long,
        val begin: Long,
        val title: String,
        val calendarId: Long,
        val recurring: Boolean
    )

    /**
     * 本 App 创建的日历事件 (列表展示用, 只取用得上的列)
     */
    private data class AppEvent(
        val eventId: Long,
        val title: String,
        val startMillis: Long,
        val calendarId: Long,
        val rrule: String?
    )
}
