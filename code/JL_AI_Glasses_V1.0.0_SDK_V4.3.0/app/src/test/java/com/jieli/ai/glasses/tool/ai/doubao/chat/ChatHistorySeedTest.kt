package com.jieli.ai.glasses.tool.ai.doubao.chat

import com.jieli.ai.glasses.data.model.chat.ChatRecord
import com.jieli.ai.glasses.tool.ai.doubao.chat.model.request.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ChatHistorySeed 的单元测试
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/10/13
 * note: 守的是**「什么情况下才回灌历史、回灌到哪儿」这条口径**。判错的后果不对称：多带一段只是浪费
 *       token，少带或带错却会让模型答非所问 —— 而且它不抛异常，只在真机上表现为"AI 又忘了上一句"或
 *       "答得莫名其妙"，事后极难定位。所以下面把三道闸（间隔 / FC / `<END>` 收尾点）和两个上限
 *       （条数 / 字节）都覆盖一遍。
 *
 * 全部跑在纯 JVM 上：只构造 [ChatRecord] 数据对象，不碰 Room、不碰 Android 框架。
 */
class ChatHistorySeedTest {

    @Test
    fun `lastAnswerEnded_keepsOnlyThatTurn`() {
        // 上一轮是 <END>（模型认为聊完了）→ 只带那一组问答，再往前的属上一段话题
        val records = desc(
            answer("答2", ChatRecord.REPLY_TAG_END),
            ask("问2"),
            answer("答1", ChatRecord.REPLY_TAG_END),
            ask("问1")
        )

        val history = ChatHistorySeed.build(records, at(30_000))

        assertEquals(listOf("问2", "答2"), history.map { it.content })
    }

    @Test
    fun `lastAnswerKept_walksBackToLastEnd`() {
        // 上一轮是 <KEEP>（模型还在等用户补充）→ 一路往前走到 <END> 为止
        val records = desc(
            answer("答2", ChatRecord.REPLY_TAG_KEEP),
            ask("问2"),
            answer("答1", ChatRecord.REPLY_TAG_END),
            ask("问1")
        )

        val history = ChatHistorySeed.build(records, at(30_000))

        assertEquals(listOf("问1", "答1", "问2", "答2"), history.map { it.content })
    }

    @Test
    fun `noEndAnywhere_keepsWholeList`() {
        // 整段都没有 <END>（被掐断的会话）→ 带整段，由上限兜底
        val records = desc(
            answer("答2", ChatRecord.REPLY_TAG_KEEP),
            ask("问2"),
            answer("答1", ChatRecord.REPLY_TAG_KEEP),
            ask("问1")
        )

        val history = ChatHistorySeed.build(records, at(30_000))

        assertEquals(4, history.size)
    }

    @Test
    fun `crossSession_isAllowed`() {
        // 设备按键切出来的是"会话"、不是"话题"：连着按几次键聊的是同一段对话，要能跨过去
        val records = desc(
            answer("答2", ChatRecord.REPLY_TAG_KEEP, sessionID = 200),
            ask("问2", sessionID = 200),
            answer("答1", ChatRecord.REPLY_TAG_END, sessionID = 100),
            ask("问1", sessionID = 100)
        )

        val history = ChatHistorySeed.build(records, at(30_000))

        assertEquals(listOf("问1", "答1", "问2", "答2"), history.map { it.content })
    }

    @Test
    fun `gapOverLimit_dropsHistory`() {
        // 闸一：隔太久再按键是另起话题
        val records = desc(
            answer("答1", ChatRecord.REPLY_TAG_END),
            ask("问1")
        )

        assertTrue(ChatHistorySeed.build(records, at(ChatHistorySeed.MAX_GAP_MILLIS + 1)).isEmpty())
    }

    @Test
    fun `lastTurnIsFc_dropsHistory`() {
        // 闸二：上一轮走了工具调用/拍照识图，不是"聊到一半"
        val records = desc(
            answer("答1", ChatRecord.REPLY_TAG_END, fcResult = """{"success":true}"""),
            ask("问1")
        )

        assertTrue(ChatHistorySeed.build(records, at(30_000)).isEmpty())
    }

    @Test
    fun `overRecordLimit_truncatesToRecentPart`() {
        // 条数撞上限 → 截断保留最近的 MAX_RECORDS 条（不是整段放弃）
        val records = ArrayList<ChatRecord>()
        repeat(ChatHistorySeed.MAX_RECORDS + 1) { index ->
            records.add(answer("答$index", ChatRecord.REPLY_TAG_KEEP))
            records.add(ask("问$index"))
        }

        val history = ChatHistorySeed.build(records, at(30_000))

        assertEquals(ChatHistorySeed.MAX_RECORDS, history.size)
        // 截断后从最近的那组开始
        assertEquals("问4", history.first().content)
    }

    @Test
    fun `firstTurnOverByteLimit_keepsNothing`() {
        // 上一轮那一组问答（ASR + ANSWER）本身就超上限 → 一组都装不下，直接不回灌历史
        val huge = "啊".repeat(1000)   // 3000 字节
        val records = desc(
            answer("答$huge", ChatRecord.REPLY_TAG_END),
            ask("问$huge")
        )

        assertTrue(ChatHistorySeed.build(records, at(30_000)).isEmpty())
    }

    @Test
    fun `overByteLimit_truncatesToRecentPart`() {
        // 加得下前面几组、再加一组就超 → 停在那组之前，**不含它**；保留的都是完整问答
        val long = "啊".repeat(500)   // 1500 字节
        val huge = "啊".repeat(1000)  // 3000 字节
        val records = desc(
            answer("答2$long", ChatRecord.REPLY_TAG_KEEP),
            ask("问2$long"),
            answer("答1$huge", ChatRecord.REPLY_TAG_KEEP),
            ask("问1$huge")
        )

        val history = ChatHistorySeed.build(records, at(30_000))

        assertEquals(2, history.size)
        assertEquals("问2$long", history.first().content)
        // 保留部分的字节数不超上限（"答1/问1"那一组整组被排除，不是留半截）
        val bytes = history.sumOf { (it.content as String).toByteArray(Charsets.UTF_8).size }
        assertTrue(bytes <= ChatHistorySeed.MAX_BYTES)
    }

    @Test
    fun `orphanUser_isDropped`() {
        // 「没有应答的提问」：它的应答是失败/兜底，被 SQL 滤掉了 —— 留着会让历史里连出两条 user
        val records = desc(
            answer("答2", ChatRecord.REPLY_TAG_KEEP),
            ask("没有应答的提问"),
            ask("问2"),
            answer("答1", ChatRecord.REPLY_TAG_END),
            ask("问1")
        )

        val history = ChatHistorySeed.build(records, at(30_000))

        assertEquals(
            listOf("问1", "答1", "没有应答的提问", "答2"),
            history.map { it.content }
        )
    }

    @Test
    fun `leadingAssistant_isDropped`() {
        // 提问被走位边界截在外面，开头的应答没有意义
        val records = desc(
            answer("答2", ChatRecord.REPLY_TAG_END),
            ask("问2"),
            answer("答1(提问被截断)", ChatRecord.REPLY_TAG_KEEP)
        )

        val history = ChatHistorySeed.build(records, at(30_000))

        assertEquals(listOf("问2", "答2"), history.map { it.content })
    }

    @Test
    fun `emptyRecords_returnsEmpty`() {
        assertTrue(ChatHistorySeed.build(emptyList(), at(0)).isEmpty())
    }

    @Test
    fun `userOnly_returnsEmpty`() {
        // 列表里一条应答都没有（都被过滤了）→ 没有可用的锚点
        val records = desc(ask("问2"), ask("问1"))

        assertTrue(ChatHistorySeed.build(records, at(30_000)).isEmpty())
    }

    /** 造一条按时间倒序的列表（入参顺序即查询结果的顺序） */
    private fun desc(vararg records: ChatRecord): List<ChatRecord> = records.toList()

    private fun ask(text: String, sessionID: Int = 1): ChatRecord =
        ChatRecord(
            role = ChatRecord.ROLE_USER,
            chatContent = text,
            sessionID = sessionID,
            time = BASE_TIME
        )

    private fun answer(
        text: String,
        replyTag: String,
        sessionID: Int = 1,
        fcResult: String = ""
    ): ChatRecord =
        ChatRecord(
            role = ChatRecord.ROLE_ASSISTANT,
            chatContent = text,
            replyTag = replyTag,
            sessionID = sessionID,
            fcResult = fcResult,
            time = BASE_TIME
        )

    /** 本次会话开始时刻：锚点(BASE_TIME)之后 `gapMillis` 毫秒 */
    private fun at(gapMillis: Long): Long = BASE_TIME + gapMillis

    private companion object {
        /** 锚点记录的时间戳（毫秒） */
        const val BASE_TIME = 1_790_000_000_000L
    }
}
