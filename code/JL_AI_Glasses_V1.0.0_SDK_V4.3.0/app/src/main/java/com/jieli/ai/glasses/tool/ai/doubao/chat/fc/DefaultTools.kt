package com.jieli.ai.glasses.tool.ai.doubao.chat.fc

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * DefaultTools - 豆包 AI 眼镜默认 Function Calling 工具集
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 提供给模型的默认工具 Schema 定义, 与 ChatToolHandler 按 name 分发配合使用
 */
object DefaultTools {

    const val NAME_TAKE_PHOTO = "take_photo"
    const val NAME_WEB_SEARCH = "web_search"
    const val NAME_START_RECORDING = "start_recording"
    const val NAME_STOP_RECORDING = "stop_recording"
    const val NAME_START_AUDIO_RECORD = "start_audio_record"
    const val NAME_ADJUST_VOLUME = "adjust_volume"
    const val NAME_CONTROL_PLAYBACK = "control_playback"
    const val NAME_ADD_SCHEDULE = "add_schedule"
    const val NAME_DELETE_SCHEDULE = "delete_schedule"

    /**
     * `repeat` 的取值 (与 [NAME_ADD_SCHEDULE] 工具 schema 里的 enum **必须**一致)
     *
     * 单独抽成常量而不是在 schema 里手写字符串: enum 写错一个字母, 模型就会回一个未知值, 而代码里
     * 的 when 会静默按「不重复」处理 —— 用户听到「好的」, 提醒却只响一次, 这类 bug 只能靠对齐字面量避免。
     *
     * 这是**模型协议**里的字面量(要原样写进下面的 schema), 与日程的落地编码(见 ScheduleRepeat
     * 的 Int 取值)是两回事: 两者之间由调用方翻译, 改一边不会悄悄带偏另一边。
     */
    const val REPEAT_NONE = "none"

    /** 每小时 */
    const val REPEAT_HOURLY = "hourly"

    /** 每天 */
    const val REPEAT_DAILY = "daily"

    /** 每周 */
    const val REPEAT_WEEKLY = "weekly"

    /** 每月 */
    const val REPEAT_MONTHLY = "monthly"

    /** 工作日 (周一到周五) */
    const val REPEAT_WEEKDAY = "weekday"

    /**
     * 默认工具列表
     */
    val list: List<Tool> = listOf(
        Tool.of(
            NAME_TAKE_PHOTO,
            "调用摄像头拍照，识别并回答用户前方/眼前有什么东西。当用户说'拍照'、'我的前面是什么'、'帮我看看有什么'、'看一下'等视觉查看请求时调用。",
            schema(
                """{"type":"object","properties":{"question":{"type":"string","description":"用户想通过拍照了解什么，如'前面是什么'、'看看有什么'"}},"required":[]}"""
            )
        ),
        Tool.of(
            NAME_WEB_SEARCH,
            "联网搜索实时信息：天气、新闻、赛事、股价、路线等模型训练数据里没有的内容。" +
                    "当用户问'今天天气怎么样'、'明天要下雨吗'、'现在有什么新闻'、'某某现在多少钱'等" +
                    "需要实时信息的问题时调用。注：查'现在几点/今天几号'**不要**用它，当前时间已在系统消息里给出。",
            schema(
                """{"type":"object","properties":{"query":{"type":"string","description":"搜索关键词，用一句完整的话，如'北京今天天气'、'今天有什么热点新闻'"}},"required":["query"]}"""
            )
        ),
        Tool.of(
            NAME_START_RECORDING,
            "打开摄像头开始录像。当用户说'打开录像'、'开始录像'、'录像'（表示开始）时调用。",
            schema("""{"type":"object","properties":{},"required":[]}""")
        ),
        Tool.of(
            NAME_STOP_RECORDING,
            "停止/结束/关闭录像。当用户说'停止录像'、'结束录像'、'关闭录像'时调用。",
            schema("""{"type":"object","properties":{},"required":[]}""")
        ),
        /*
         * 录音与录像在设备侧是两套独立能力(录像看 VideoFunction, 录音看 AudioFunction 的录音文件位),
         * 但用户口语里"录音/录像"只差一个字, 模型很容易串台 —— 所以这里的 description 明确点出
         * 「只录声音、不涉及摄像头」, 并把"录像"这个词留给上面那条工具。
         *
         * 只有"开始"没有"停止": 设备侧停止录音的入口是设备按键与 App 眼镜页, 语音侧暂未开放。
         * 模型看不到停止工具就不会去调, 用户说"停止录音"时它会照实说自己做不到。
         */
        Tool.of(
            NAME_START_AUDIO_RECORD,
            "打开设备录音，把声音录成文件（只录声音，不涉及摄像头）。" +
                    "当用户说'打开录音'、'开始录音'、'启动录音'、'录个音'时调用。",
            schema("""{"type":"object","properties":{},"required":[]}""")
        ),
        Tool.of(
            NAME_ADJUST_VOLUME,
            "调节设备音量大小。当用户说'声音大一点'、'声音小一点'、'调大音量'、'调小音量'、'调整音量'等音量控制请求时调用。",
            schema(
                """{"type":"object","properties":{"direction":{"type":"string","enum":["increase","decrease"],"description":"增大还是减小音量：'声音大一点'为 increase，'声音小一点'为 decrease"},"step":{"type":"integer","description":"调整幅度百分比，默认 10；用户说'大很多/小很多'时可取 20-30"}},"required":["direction"]}"""
            )
        ),
        Tool.of(
            NAME_CONTROL_PLAYBACK,
            "控制手机上的音乐/视频播放：播放、暂停、上一首、下一首。当用户说'播放音乐'、'放首歌'、'暂停'、" +
                    "'继续放'、'下一首'、'换一首'、'上一首'等播放控制请求时调用。",
            schema(
                """{"type":"object","properties":{"action":{"type":"string","enum":["play","pause","next","previous"],"description":"播放控制指令：play=播放/继续，pause=暂停，next=下一首/下一集，previous=上一首/上一集"}},"required":["action"]}"""
            )
        ),
        /*
         * 日程工具的时间参数为什么写成「必须是绝对时间」而不是「支持自然语言」:
         *
         * 模型自己没有时间概念, 把「明天早上8点」换算成绝对日期这一步它必须做, 而且必须知道去哪儿取
         * 「现在」—— 所以 description 里**点名**了「系统消息里的当前时间」(见 ChatClient 每轮注入的
         * TIME_MESSAGE_PREFIX 那条消息)。不点名时它会编年份(实测常见写成训练数据里的年份)。
         * 给两个例子比只给格式说明有效; 再补一句「不要填自然语言」, 否则它会照训练样本的习惯回
         * 「明天早上8点」。
         *
         * App 侧仍然兜了一层中文解析(ScheduleTimeParser), 但那是**兜底**: 主路径靠这句话把时间
         * 钉死在机器可读格式上, 比在端上猜自然语言可靠得多。
         *
         * delete_schedule 的 required 保持空数组: 用户可能只说「把开会的提醒删了」(没有时间)或
         * 「取消明天8点的提醒」(没有内容), 强制任意一个都会逼模型编出用户没说的参数。
         */
        Tool.of(
            NAME_ADD_SCHEDULE,
            "添加日程/提醒事项。当用户要求'提醒我...'、'明天X点叫我'、'设个日程'等时调用。",
            schema(
                """{"type":"object","properties":{"event":{"type":"string","description":"提醒的事件内容，例如'开会'、'喝水'、'接孩子'"},"time":{"type":"string","description":"提醒时间。必须是绝对时间，格式严格为 yyyy-MM-dd HH:mm（24小时制），例如'2026-09-16 08:00'。请先读系统消息里的当前时间，把'明天早上8点'、'下周一10点'这类说法自己换算成绝对时间后再填，不要填自然语言"},"repeat":{"type":"string","enum":["none","hourly","daily","weekly","monthly","weekday"],"description":"是否重复：none=不重复（默认），hourly=每小时，daily=每天，weekly=每周，monthly=每月，weekday=工作日（周一到周五）"}},"required":["event","time"]}"""
            )
        ),
        Tool.of(
            NAME_DELETE_SCHEDULE,
            "删除/取消日程提醒事项。当用户说'删除提醒'、'取消提醒'、'删掉日程'、'取消明天X点的提醒'等时调用。",
            schema(
                """{"type":"object","properties":{"event":{"type":"string","description":"要删除的提醒内容，例如'开会'、'喝水'；用户没提内容时留空，只按时间删除"},"time":{"type":"string","description":"要删除的提醒时间。必须是绝对时间，格式为 yyyy-MM-dd HH:mm（24小时制），例如'2026-09-16 08:00'。请先读系统消息里的当前时间自行换算，不要填自然语言；用户只说日期（如'取消明天的提醒'）时可以只填 yyyy-MM-dd"}},"required":[]}"""
            )
        )
    )

    private fun schema(json: String): JsonObject =
        JsonParser.parseString(json).asJsonObject

    /**
     * 按设备能力裁剪后的工具列表
     *
     * 设备不具备的能力**不下发给模型**：模型看不到工具就不会去调，用户也就不会先听到一句
     * 「不支持」的失败话术 —— 比事后拒绝更干净。音量调节默认支持（设备基本都有），不做裁剪。
     *
     * 能力判定与 SDK 各命令自身的校验同源（设备配置的视频功能位），不会出现「列表里有、
     * 下令时才知道不支持」。
     *
     * **播放控制不参与裁剪**：它走的是手机侧媒体键（见 `DefaultToolHandler.handleControlPlayback`），
     * 不依赖设备能力。先前按设备配置的「蓝牙模式」位（`SYS_INFO_FUNCTION_BT`）裁剪过，而 AI 眼镜的
     * 配置里没有这一位 —— 实测设备明明在用 A2DP 放歌、`isSupportBluetoothMode()` 仍是 false，
     * 工具被裁掉后模型只能拿 `adjust_volume` 顶包（用户说「播放音乐」结果被调了音量）。
     *
     * **日程工具也不按「有没有日历权限」裁剪**：没权限时裁掉工具，模型只会沉默地什么都不做，
     * 用户以为眼镜坏了；留着工具、回一句「还没给我日历权限」才是他能听懂并去处理的。
     *
     * @param supportTakePhoto   是否支持拍照（视频功能位: isSupportVideo + isSupportTakePhoto）
     * @param supportVideoRecord 是否支持录像（视频功能位: isSupportVideo + isSupportVideoRecord）
     * @param supportAudioRecord 是否支持录音（音频功能位: isSupportAudio + isSupportRecordFile）
     */
    fun listFor(
        supportTakePhoto: Boolean = true,
        supportVideoRecord: Boolean = true,
        supportAudioRecord: Boolean = true
    ): List<Tool> = list.filter { tool ->
        when (tool.function.name) {
            NAME_TAKE_PHOTO -> supportTakePhoto
            NAME_START_RECORDING, NAME_STOP_RECORDING -> supportVideoRecord
            NAME_START_AUDIO_RECORD -> supportAudioRecord
            else -> true
        }
    }
}
