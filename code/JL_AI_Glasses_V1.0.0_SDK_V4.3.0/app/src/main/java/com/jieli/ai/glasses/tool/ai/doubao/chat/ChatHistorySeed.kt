package com.jieli.ai.glasses.tool.ai.doubao.chat

import com.jieli.ai.glasses.data.model.chat.ChatRecord
import com.jieli.ai.glasses.tool.ai.doubao.chat.model.request.ChatMessage

/**
 * ChatHistorySeed - 跨会话历史种子的构造
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/10/13
 * note: 设备每次按键发起的是**新会话**，而 ChatClient 的对话历史是实例字段、随会话销毁 —— 用户隔几秒
 *       再问一句，模型完全接不上上一句（实测：说完"随便说一首古诗"再问"表达了作者怎样的思想感情"，
 *       模型反问"你是想问哪篇文章或者哪首诗"）。
 *
 *       但**不能无脑回灌**：用户隔一阵子来问个全新话题时，把上一段对话塞进去既白花 token 又可能带偏。
 *       所以这里的判定是「**上一段对话是不是刚刚聊完、且没聊到自然收尾**」：
 *
 *       1. 锚点是最近一条**有效应答**记录（跨会话找，只找一条）：`resultCode = 0` 且带过控制标签；
 *       2. **闸一**：锚点与本次会话开始的间隔 ≤ [MAX_GAP_MILLIS] —— "紧接着又按了一次键"才是追问；
 *       3. **闸二**：锚点不是 FC 轮（拍照识图/工具调用那类不是"聊到一半"）；
 *       4. 从最近一条往回走，走到标签 `<END>` 的应答为止（含）—— `<END>` 是模型自己给的"这段聊完了"的边界；
 *          一路走到底也没遇到 `<END>` 就带整段。**可以跨会话**：设备按键切出来的是"会话"不是"话题"，
 *          用户连着按几次键聊的其实是同一段对话；
 *       5. 条数/字节数**按组（一次问答）**计，加不下一组就停在那组之前、**不含它** —— 留下的都是
 *          完整问答，总文本字节也不超上限；第一组本身就超的话就是"不追加历史"。
 *
 *       独立成纯函数是为了能单测：上面的阈值和边界出错只会让模型"答非所问"，不会抛异常 ——
 *       正是该用例守的那类口径。
 */
object ChatHistorySeed {

    /**
     * 锚点记录与本次会话开始的最大间隔（毫秒）
     *
     * 用"紧接着又按了一次键"当追问的判据：实测那次上下文断裂里，上一句结束到下一次按键只隔 13 秒。
     * 隔久了就是另起话题，塞进去只会白花 token。
     */
    const val MAX_GAP_MILLIS = 60_000L

    /**
     * 回灌的最大记录条数（一条 = 一问或一答，10 条约 5 组问答）
     *
     * 按组计：加一组会超就整组不要。调用方按本值 **+1** 去查库，好让最后一组能配齐提问。
     */
    const val MAX_RECORDS = 10

    /**
     * 回灌的最大总文本字节数（UTF-8，一问一答都算）
     *
     * 中文一个字 3 字节，5KB ≈ 1700 字。和条数上限谁先到算谁 —— 中文短答通常先撞条数，
     * 这个值主要挡"图片描述"那类几百字的长应答。同样按组计，超了就整组不要。
     */
    const val MAX_BYTES = 5 * 1024

    /**
     * 把最近一段有效对话的记录转成 LLM 的历史消息（按时间升序）
     *
     * @param records 最近的有效记录，按时间**倒序**（最近的在最前）；**可以跨会话**
     * @param sessionStartTime 本次会话的开始时刻（毫秒）
     * @return 按时间升序的历史消息；不满足回灌条件时返回空列表
     */
    fun build(records: List<ChatRecord>, sessionStartTime: Long): List<ChatMessage> {
        // 锚点取最近一条**应答**：控制标签落在应答上，判断"上一轮是什么"也只能看应答那条
        // （列表里最新的可能是提问 —— 它那条应答是失败/兜底，被过滤掉了）
        val anchor = records.firstOrNull { it.role == ChatRecord.ROLE_ASSISTANT } ?: return emptyList()
        // 闸一：上一段对话得是"刚刚"聊完的
        if (sessionStartTime - anchor.time > MAX_GAP_MILLIS) return emptyList()
        // 闸二：上一轮是 FC 轮就不回灌
        if (anchor.isFcRecord()) return emptyList()

        val walked = takeRecentTurns(records)
        return toMessages(walked)
    }

    /**
     * 从最近一组往回取，取到标签 `<END>` 的那一组为止（含）
     *
     * 以**组**为粒度（一组 = 一次问答的 ASR + ANSWER）：
     * - 加这一组会超 [MAX_RECORDS] 或 [MAX_BYTES] 就**停在它之前**（不含这组）—— 留下的都是完整问答、
     *   总文本字节也不超上限；第一组本身就超的话，结果就是"不追加历史"；
     * - 一组里的应答带 `<END>` 就到此为止（再往前属上一段话题）。
     *
     * **可以跨会话**：设备按键切出来的是"会话"、不是"话题"，用户连着按几次键聊的其实是同一段对话 ——
     * 真正的边界是 `<END>`。
     *
     * @return 倒序的、确定要回灌的记录
     */
    private fun takeRecentTurns(records: List<ChatRecord>): List<ChatRecord> {
        val walked = ArrayList<ChatRecord>(records.size)
        var bytes = 0
        for (turn in groupTurns(records)) {
            val turnBytes = turn.sumOf { it.chatContent.toByteArray(Charsets.UTF_8).size }
            if (walked.size + turn.size > MAX_RECORDS || bytes + turnBytes > MAX_BYTES) break
            walked.addAll(turn)
            bytes += turnBytes
            if (turn.any {
                    it.role == ChatRecord.ROLE_ASSISTANT &&
                            it.replyTag == ChatRecord.REPLY_TAG_END
                }
            ) {
                break
            }
        }
        return walked
    }

    /**
     * 把倒序的记录切成一组一组：一组 = 应答 + 它那条提问（倒序里应答在前）
     *
     * 按**相邻**配对就够 —— 同一次问答的两条记录时间上挨着（提问先落库、应答后落库），倒序读出来必然
     * 是"应答、提问"。凑不成对的（提问的应答是失败/兜底被滤掉了，或应答对应的提问被用户删了）自成
     * 一组，交给 [toMessages] 按"凑不成问答对就丢掉"处理。
     */
    private fun groupTurns(records: List<ChatRecord>): List<List<ChatRecord>> {
        val turns = ArrayList<List<ChatRecord>>()
        var index = 0
        while (index < records.size) {
            val record = records[index]
            val next = records.getOrNull(index + 1)
            if (record.role == ChatRecord.ROLE_ASSISTANT && next?.role == ChatRecord.ROLE_USER) {
                turns.add(listOf(record, next))
                index += 2
            } else {
                turns.add(listOf(record))
                index++
            }
        }
        return turns
    }

    /**
     * 倒序记录 → 正序消息，并裁掉凑不成问答对的半截
     *
     * 孤立 user（对应的应答是失败/无标签、被 SQL 滤掉了）会让历史里连出两条 user；开头的 assistant
     * （提问被走位边界截在外面）同样没有意义 —— 两者都整条丢掉。
     */
    private fun toMessages(recordsDesc: List<ChatRecord>): List<ChatMessage> {
        val ordered = recordsDesc.asReversed()
        val messages = ArrayList<ChatMessage>(ordered.size)
        for (record in ordered) {
            when (record.role) {
                ChatRecord.ROLE_USER -> messages.add(ChatMessage.user(record.chatContent))
                ChatRecord.ROLE_ASSISTANT -> messages.add(ChatMessage.assistant(record.chatContent))
            }
        }
        val result = ArrayList<ChatMessage>(messages.size)
        for ((index, message) in messages.withIndex()) {
            when (message.role) {
                ChatMessage.ROLE_USER -> {
                    if (messages.getOrNull(index + 1)?.role == ChatMessage.ROLE_ASSISTANT) {
                        result.add(message)
                    }
                }

                ChatMessage.ROLE_ASSISTANT -> {
                    if (result.lastOrNull()?.role == ChatMessage.ROLE_USER) {
                        result.add(message)
                    }
                }
            }
        }
        return result
    }

    /**
     * 是不是 FC 轮（走了工具调用或图片理解）
     *
     * 普通语音轮的 [ChatRecord.fcContent] / [ChatRecord.fcResult] 都是空串（见 `ChatClient.buildFcContent`
     * / `buildFcResult` 的空集合分支）。
     */
    private fun ChatRecord.isFcRecord(): Boolean =
        fcContent.isNotEmpty() || fcResult.isNotEmpty()
}
