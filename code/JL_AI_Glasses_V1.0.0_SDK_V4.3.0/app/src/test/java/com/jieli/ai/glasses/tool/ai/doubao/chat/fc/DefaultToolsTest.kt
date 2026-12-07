package com.jieli.ai.glasses.tool.ai.doubao.chat.fc

import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.schedule.ScheduleTimeParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DefaultTools 的单元测试
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/15
 * note: 这组用例守的是**只有运行时才会暴露**的一类错误: 工具 schema 是一段手写的 JSON 字符串,
 *       在 `DefaultTools` 的静态初始化里解析 —— 少一个大括号就会让 `<clinit>` 抛
 *       ExceptionInInitializerError, 表现是「AI 对话一起来就闪退」, 而编译与其它单测都发现不了
 *       (2026-09-15 真机踩过一次: delete_schedule 的 properties 漏了闭合括号)。
 */
class DefaultToolsTest {

    @Test
    fun listIsParsable() {
        // 光是读到 list 就会触发 DefaultTools 的静态初始化: schema JSON 有语法错误这里就会抛
        assertTrue("工具列表不该为空", DefaultTools.list.isNotEmpty())
    }

    @Test
    fun schemaIsValidJsonSchema() {
        DefaultTools.list.forEach { tool ->
            val parameters = tool.function.parameters
            assertNotNull("${tool.function.name} 缺少入参 schema", parameters)
            assertEquals(
                "${tool.function.name} 的 schema 顶层必须是 object",
                "object", parameters!!.get("type").asString
            )
            val properties = parameters.getAsJsonObject("properties")
            assertNotNull("${tool.function.name} 缺少 properties", properties)
            // required 里列的字段必须都真的在 properties 中, 否则模型会被要求填一个不存在的参数
            parameters.getAsJsonArray("required")?.forEach { element ->
                val name = element.asString
                assertTrue(
                    "${tool.function.name} 的 required 里有未定义的字段: $name",
                    properties.has(name)
                )
            }
        }
    }

    @Test
    fun scheduleRepeatEnumMatchesConstants() {
        // schema 的 enum 与代码里的 REPEAT_* 常量必须一一对应: 少一个值, 模型就可能回一个未知值,
        // 而 handler 的 when 会静默按「不重复」处理 —— 用户听到「好的」, 提醒却只响一次
        val expected = setOf(
            DefaultTools.REPEAT_NONE, DefaultTools.REPEAT_HOURLY, DefaultTools.REPEAT_DAILY,
            DefaultTools.REPEAT_WEEKLY, DefaultTools.REPEAT_MONTHLY, DefaultTools.REPEAT_WEEKDAY
        )
        val tool = DefaultTools.list.first { it.function.name == DefaultTools.NAME_ADD_SCHEDULE }
        val values = tool.function.parameters!!
            .getAsJsonObject("properties")
            .getAsJsonObject("repeat")
            .getAsJsonArray("enum")
            .map { it.asString }
            .toSet()
        assertEquals("repeat 的 enum 与 REPEAT_* 常量不一致", expected, values)
    }

    @Test
    fun scheduleTimeContractMatchesParser() {
        // schema 把时间钉在绝对格式上(见 ScheduleTimeParser.FORMAT_ABSOLUTE), 两侧是同一份约定:
        // 模型给的格式与解析器认的格式对不上时, 用户会莫名其妙地听到「没听清是什么时候」
        val format = ScheduleTimeParser.FORMAT_ABSOLUTE
        listOf(DefaultTools.NAME_ADD_SCHEDULE, DefaultTools.NAME_DELETE_SCHEDULE).forEach { name ->
            val tool = DefaultTools.list.first { it.function.name == name }
            val description = tool.function.parameters!!
                .getAsJsonObject("properties")
                .getAsJsonObject("time")
                .get("description").asString
            assertTrue(
                "$name 的 time 描述里必须写明绝对时间格式($format)",
                description.contains(format)
            )
        }
    }

    @Test
    fun audioRecordToolIsGatedByItsOwnCapability() {
        // 录音与录像是设备侧**两套独立功能位**(VideoFunction / AudioFunction 的录音文件位),
        // 能录像不代表能录音。裁剪时互相牵连的后果是静默的: 工具没了, 模型只会沉默地什么都不做,
        // 用户以为眼镜坏了 —— 所以这里两个方向都守一遍。
        val names = DefaultTools.list.map { it.function.name }
        assertTrue("工具列表里必须有 start_audio_record", DefaultTools.NAME_START_AUDIO_RECORD in names)

        val videoOnly = DefaultTools.listFor(
            supportTakePhoto = true, supportVideoRecord = true, supportAudioRecord = false
        ).map { it.function.name }
        assertTrue(DefaultTools.NAME_START_RECORDING in videoOnly)
        assertTrue(DefaultTools.NAME_START_AUDIO_RECORD !in videoOnly)

        val audioOnly = DefaultTools.listFor(
            supportTakePhoto = false, supportVideoRecord = false, supportAudioRecord = true
        ).map { it.function.name }
        assertTrue(DefaultTools.NAME_START_AUDIO_RECORD in audioOnly)
        assertTrue(DefaultTools.NAME_START_RECORDING !in audioOnly)
        assertTrue(DefaultTools.NAME_STOP_RECORDING !in audioOnly)
    }

    @Test
    fun scheduleToolsSurviveCapabilityFilter() {
        // 设备没有拍照/录像能力时, 日程工具仍要下发给模型 —— 被裁掉时模型只会沉默地什么都不做,
        // 用户以为眼镜坏了; 而回一句「还没给我日历权限」是他能听懂并去处理的
        val names = DefaultTools.listFor(supportTakePhoto = false, supportVideoRecord = false)
            .map { it.function.name }
        assertTrue(DefaultTools.NAME_ADD_SCHEDULE in names)
        assertTrue(DefaultTools.NAME_DELETE_SCHEDULE in names)
        assertTrue(DefaultTools.NAME_TAKE_PHOTO !in names)
    }
}
