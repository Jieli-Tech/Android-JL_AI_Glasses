package com.jieli.ai.glasses.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.jieli.ai.glasses.data.model.chat.ChatRecord
import com.jieli.ai.glasses.data.model.chat.ChatSession
import com.jieli.ai.glasses.data.model.chat.ChatSessionRecord

/**
 * ChatDao
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: AI 对话记录数据库操作
 *
 * 命名约定: `id` 表示 [ChatSession] 的数据库主键, `sessionID` 表示库内会话键
 * (由 `AIChatManager.buildSessionKey` 生成, **不是**设备会话号 —— 设备会话号每次连接从 1 重来,
 * 直接当归属键会让重连后的新会话与上一次连接的同号会话混在一起)
 * ([ChatSession.sessionID], [ChatRecord.sessionID])。
 * 对话记录以 `mac + sessionID` 为归属条件, 以避免不同设备/多次进入AI对话模式重号。
 */
@Dao
interface ChatDao {

    // ============================================================
    // ChatSession 操作
    // ============================================================

    /**
     * 插入 AI 对话会话信息
     */
    @Insert(entity = ChatSession::class, onConflict = OnConflictStrategy.REPLACE)
    fun insertChatSession(session: ChatSession): Long

    /**
     * 删除 AI 对话会话信息
     */
    @Delete(entity = ChatSession::class)
    fun deleteChatSession(session: ChatSession): Int

    /**
     * 根据会话主键删除 AI 对话会话信息
     */
    @Query("DELETE FROM ChatSession WHERE id = :id")
    fun deleteChatSessionById(id: Int): Int

    /**
     * 删除指定设备的全部 AI 对话会话信息
     *
     * @param macs 设备的全部地址 (见 `DeviceUtil.getHistoryDeviceAddresses`)
     */
    @Query("DELETE FROM ChatSession WHERE mac COLLATE NOCASE IN (:macs)")
    fun deleteChatSessionsByMac(macs: List<String>): Int

    /**
     * 更新 AI 对话会话信息
     */
    @Update(entity = ChatSession::class)
    fun updateChatSession(session: ChatSession): Int

    /**
     * 根据会话主键查询 AI 对话会话信息
     */
    @Query("SELECT * FROM ChatSession WHERE id = :id LIMIT 1")
    fun queryChatSessionById(id: Int): ChatSession?

    /**
     * 根据设备地址和会话ID查询 AI 对话会话信息
     */
    @Query("SELECT * FROM ChatSession WHERE mac = :mac AND sessionID = :sessionID LIMIT 1")
    fun queryChatSessionBySessionId(mac: String, sessionID: Int): ChatSession?

    /**
     * 查询指定时间段内所有会话信息
     */
    @Transaction
    @Query("SELECT * FROM ChatSession WHERE startTime >= :startTime AND endTime <= :endTime ORDER BY startTime DESC")
    fun queryChatSessionsByTime(startTime: Long, endTime: Long): List<ChatSession>

    /**
     * 分页查询指定设备的会话信息 (按开始时间倒序, 取最近的 limit 个会话)
     *
     * @param mac 设备地址
     * @param limit 会话个数限制 (大于0)
     */
    @Query("SELECT * FROM ChatSession WHERE mac = :mac ORDER BY startTime DESC, id DESC LIMIT :limit")
    fun queryChatSessionsByPage(mac: String, limit: Int): List<ChatSession>

    // ============================================================
    // ChatRecord 操作
    // ============================================================

    /**
     * 插入 AI 对话记录
     */
    @Insert(entity = ChatRecord::class, onConflict = OnConflictStrategy.REPLACE)
    fun insertChatRecord(record: ChatRecord): Long

    /**
     * 删除 AI 对话记录
     */
    @Delete(entity = ChatRecord::class)
    fun deleteChatRecord(record: ChatRecord): Int

    /**
     * 根据记录ID删除 AI 对话记录
     */
    @Query("DELETE FROM ChatRecord WHERE id = :id")
    fun deleteChatRecordById(id: Int): Int

    /**
     * 删除指定会话的所有 AI 对话记录
     */
    @Query("DELETE FROM ChatRecord WHERE mac = :mac AND sessionID = :sessionID")
    fun deleteChatRecordListBySessionID(mac: String, sessionID: Int): Int

    /**
     * 删除指定设备的全部 AI 对话记录
     *
     * @param macs 设备的全部地址 (见 `DeviceUtil.getHistoryDeviceAddresses`)
     */
    @Query("DELETE FROM ChatRecord WHERE mac COLLATE NOCASE IN (:macs)")
    fun deleteChatRecordsByMac(macs: List<String>): Int

    /**
     * 更新 AI 对话记录
     */
    @Update(entity = ChatRecord::class)
    fun updateChatRecord(record: ChatRecord): Int

    /**
     * 根据记录ID查询 AI 对话记录
     */
    @Query("SELECT * FROM ChatRecord WHERE id = :recordId LIMIT 1")
    fun queryChatRecordById(recordId: Int): ChatRecord?

    /**
     * 查询指定会话指定轮次中最后一条指定角色的对话记录 (按时间/ID倒序)
     */
    @Query(
        "SELECT * FROM ChatRecord WHERE mac = :mac AND sessionID = :sessionID" +
                " AND roundID = :roundID AND role = :role ORDER BY time DESC, id DESC LIMIT 1"
    )
    fun queryLastChatRecord(mac: String, sessionID: Int, roundID: Int, role: String): ChatRecord?

    /**
     * 根据会话ID查询 AI 对话记录 (按轮次/时间升序)
     */
    @Transaction
    @Query("SELECT * FROM ChatRecord WHERE mac = :mac AND sessionID = :sessionID ORDER BY roundID ASC, time ASC, id ASC")
    fun queryChatRecordBySessionID(mac: String, sessionID: Int): List<ChatRecord>

    /**
     * 根据会话ID查询 AI 对话记录 (取N项, 按轮次/时间升序)
     */
    @Transaction
    @Query(
        "SELECT * FROM ChatRecord WHERE mac = :mac AND sessionID = :sessionID" +
                " ORDER BY roundID ASC, time ASC, id ASC LIMIT :limit"
    )
    fun queryChatRecordBySessionID(mac: String, sessionID: Int, limit: Int): List<ChatRecord>

    /**
     * 取最近的一段**有效对话记录** (按时间/ID 倒序, 最多 limit 条)
     *
     * 用于跨会话回灌历史 (判定见 `ChatHistorySeed`)。「有效」的过滤口径:
     * - 只认 user / assistant 两种角色, 过滤掉 tool 记录(回填给模型的工具结果, 不是对话内容);
     * - `resultCode = 0` 过滤失败兜底话术 —— 那些是修复性提示语("不好意思，我没听清"),
     *   当成历史喂给模型会把它带成模型的应答风格;
     * - `replyTag != :unknownTag` 过滤没有控制标签的应答(失败/兜底, 以及升级前的老记录);
     * - 标签过滤**只作用于 assistant**: user 记录本来就没有标签(恒为 UNKNOWN), 一起滤会把提问全滤没。
     *
     * **刻意不按会话过滤**: 设备按键切出来的是"会话", 不是"话题" —— 用户连着按几次键聊的其实是同一段
     * 对话, 回灌时要能跨过这些边界。真正的边界是应答上的 `<END>` 标签, 由 `ChatHistorySeed` 判定。
     *
     * @param mac 设备地址
     * @param beforeTime 时间上界 (当前会话开始时刻, 免得把当前会话自己的记录当成历史)
     * @param unknownTag [ChatRecord.REPLY_TAG_UNKNOWN]
     * @param limit 记录条数上限 (调用方给的是"上限 + 1", 用来判断有没有超限)
     */
    @Query(
        "SELECT * FROM ChatRecord WHERE mac = :mac AND time <= :beforeTime" +
                " AND role IN ('user', 'assistant') AND resultCode = 0" +
                " AND (role = 'user' OR replyTag != :unknownTag)" +
                " ORDER BY time DESC, id DESC LIMIT :limit"
    )
    fun queryValidChatRecords(
        mac: String,
        beforeTime: Long,
        unknownTag: String,
        limit: Int
    ): List<ChatRecord>

    /**
     * 删除会话中「没有对应应答的提问」
     *
     * 一轮对话被中止时(用户按键打断、驱动级同步失败退出对话模式), 提问已经落库但应答永远不来。
     * 这种半截轮次既不该出现在历史列表里(用户只看到自己说的那句、没有回答, 会以为 AI 没理他),
     * 也不该被当成上下文回灌给模型([queryValidChatRecords] 只过滤 assistant 记录, 拦不住它)。
     *
     * 判据是**同轮次没有 assistant 记录**, 不是"记录数不是偶数": Function Calling 轮次会多出
     * tool 记录, 按条数配平会误删。
     *
     * 只删 user 记录: user 记录不携带 fcResult(见 `ChatClient.saveUserRecord`), 不需要连带删图。
     *
     * @param mac 设备地址
     * @param sessionID 库内会话键
     * @return 删除的记录条数
     */
    @Query(
        "DELETE FROM ChatRecord WHERE mac = :mac AND sessionID = :sessionID AND role = 'user'" +
                " AND roundID NOT IN (SELECT DISTINCT roundID FROM ChatRecord" +
                " WHERE mac = :mac AND sessionID = :sessionID AND role = 'assistant')"
    )
    fun deleteOrphanUserRecords(mac: String, sessionID: Int): Int

    /**
     * 删除**没走过收尾的会话**里「没有对应应答的提问」(App 启动时调用一次)
     *
     * 判据 `endTime <= startTime` = 这条会话没走到 `ChatRepository.finishChatSession`: 建会话时
     * `endTime` 留 0(见 `AIChatManager.createDbSession`), 只有收尾才填真正的结束时间。写成
     * `<= startTime` 而不是 `= 0` 是为了兼容升级前建的会话(那时建会话会把 endTime 兜底填成
     * startTime)—— 两种约定都落在同一个判据里, 老数据不用迁移。
     *
     * 必须按这个条件卡, 不能见孤儿就删: 孤儿提问有两个来源 —— **App 被系统杀掉**(会话没收尾)和
     * **用户自己删了应答**(会话早就收尾了)。后者是用户有意的操作, 清掉等于"删一条变删两条"。
     *
     * 注意只清**提问**: 孤儿应答(App 侧两条落库路径都有"本轮没落过提问就跳过"的守卫, 见
     * `ChatClient.saveAssistantRecord`)只可能是用户删了提问造成的, 一律不动。
     *
     * @param excludeMac 跳过的会话所属设备, 见 [excludeSessionID]
     * @param excludeSessionID 跳过的会话(库内会话键): 正在写记录的会话 endTime 也还是 0, 会被判据
     *                         命中, 但它当前那轮提问刚落库、应答还在路上, 清掉就真丢了。
     *                         无活动会话时传空串 + [ChatSession.INVALID_SESSION_ID]
     */
    @Query(
        "DELETE FROM ChatRecord WHERE role = 'user'" +
                " AND NOT (mac = :excludeMac AND sessionID = :excludeSessionID)" +
                " AND EXISTS (SELECT 1 FROM ChatSession s WHERE s.mac = ChatRecord.mac" +
                " AND s.sessionID = ChatRecord.sessionID AND s.endTime <= s.startTime)" +
                " AND roundID NOT IN (SELECT DISTINCT roundID FROM ChatRecord r" +
                " WHERE r.mac = ChatRecord.mac AND r.sessionID = ChatRecord.sessionID" +
                " AND r.role = 'assistant')"
    )
    fun deleteOrphanUserRecordsOfUnfinishedSessions(excludeMac: String, excludeSessionID: Int): Int

    /**
     * 删除已经没有任何对话记录的「没收尾会话」
     *
     * 必须与 [deleteOrphanUserRecordsOfUnfinishedSessions] 一起做: 记录列表的入口是会话表, 一个空
     * 会话会**占掉一个分页名额**([queryChatSessionsByPage] 按会话个数取, 取到空会话时列表直接
     * continue), 让首屏看起来是空的、而 hasMore 又是 true。
     */
    @Query(
        "DELETE FROM ChatSession WHERE endTime <= startTime" +
                " AND NOT (mac = :excludeMac AND sessionID = :excludeSessionID)" +
                " AND sessionID NOT IN (SELECT DISTINCT sessionID FROM ChatRecord WHERE mac = ChatSession.mac)"
    )
    fun deleteEmptyUnfinishedSessions(excludeMac: String, excludeSessionID: Int): Int

    /**
     * 查询所有 AI 对话记录 (用于清理未被引用的图片文件)
     */
    @Query("SELECT * FROM ChatRecord")
    fun queryAllChatRecords(): List<ChatRecord>

    // ============================================================
    // 组合操作
    // ============================================================

    /**
     * 清除上次进程遗留的半截轮次 (App 启动时调用一次)
     *
     * 「半截轮次」= 一轮对话只有提问没有应答。会话正常收尾时 `ChatRepository.finishChatSession`
     * 已经清过一遍(设备按键打断、驱动级同步失败退出对话模式都走那条路), 这里补的是**走不到收尾**
     * 的那部分 —— App 被系统杀掉。这种残留会让用户在记录里看到"自己说了一句话、AI 没理他", 也不该
     * 被当成上下文回灌给模型(见 [queryValidChatRecords], 它只过滤 assistant 记录, 拦不住孤儿提问)。
     *
     * **只认没收尾的会话**, 所以用户自己删应答留下的孤儿不会被误伤, 见
     * [deleteOrphanUserRecordsOfUnfinishedSessions]。
     *
     * 两件事必须一起做, 顺序也不能反: 先删提问, 再删因此变空的会话。
     *
     * @param excludeMac 跳过会话所属设备, 无活动会话时传空串
     * @param excludeSessionID 跳过会话(库内会话键), 无活动会话时传 [ChatSession.INVALID_SESSION_ID]
     * @return 删除的提问条数
     */
    @Transaction
    fun cleanupStaleRecords(excludeMac: String, excludeSessionID: Int): Int {
        val count = deleteOrphanUserRecordsOfUnfinishedSessions(excludeMac, excludeSessionID)
        deleteEmptyUnfinishedSessions(excludeMac, excludeSessionID)
        return count
    }

    /**
     * 删除指定设备的全部 AI 对话数据 (会话 + 记录)
     *
     * 设备从配对历史中被移除 (解除配对 / 恢复出厂设置) 时调用, 见 `DeviceUtil.getHistoryDeviceAddresses`。
     * 匹配用 `COLLATE NOCASE`: 库里的 mac 是 SDK 下发的原样值, 全工程没有大小写归一化,
     * 精确匹配会因大小写差异静默漏删。
     *
     * @param macs 设备的全部地址
     * @return 删除的对话记录行数
     */
    @Transaction
    fun deleteAllByMac(macs: List<String>): Int {
        if (macs.isEmpty()) return 0
        val count = deleteChatRecordsByMac(macs)
        deleteChatSessionsByMac(macs)
        return count
    }

    /**
     * 根据会话主键删除该会话的对话记录和会话信息
     */
    @Transaction
    fun deleteSessionAndRecordBySessionId(sessionId: Int): Boolean {
        val session = queryChatSessionById(sessionId) ?: return false
        deleteChatRecordListBySessionID(session.mac, session.sessionID)
        return deleteChatSessionById(sessionId) > 0
    }

    /**
     * 删除单条 AI 对话记录, 会话内记录被删空时一并删除会话信息
     *
     * @param record 待删除的对话记录 (按主键删除)
     * @param sessionInUse 该会话是否**仍在写记录** (`ChatRepository` 的 activeSession); 传 true 时
     *                     只删记录、保留会话行。会话进行中用户把记录删空属于这种情况: 记录列表是按
     *                     会话表入口查的([queryChatSessionsByPage] -> [queryChatRecordBySessionID]),
     *                     会话行一旦没了, 这次会话之后写进去的记录就再也查不出来 —— 只能等下次会话
     *                     结束时被 ChatRepository.finishChatSession 一并收拾(那只会删空会话, 救不回记录)。
     * @return 是否删除成功
     */
    @Transaction
    fun deleteChatRecordAndEmptySession(record: ChatRecord, sessionInUse: Boolean = false): Boolean {
        if (deleteChatRecordById(record.id) <= 0) return false
        if (sessionInUse) return true
        val session = queryChatSessionBySessionId(record.mac, record.sessionID) ?: return true
        if (queryChatRecordBySessionID(session.mac, session.sessionID).isEmpty()) {
            deleteChatSessionById(session.id)
        }
        return true
    }

    /**
     * 根据会话主键查询完整的 AI 对话会话记录
     */
    @Transaction
    fun queryChatSessionRecordBySessionId(sessionId: Int): ChatSessionRecord? {
        val session = queryChatSessionById(sessionId) ?: return null
        val records = queryChatRecordBySessionID(session.mac, session.sessionID)
        return ChatSessionRecord(session, records)
    }

    /**
     * 查询指定时间段的会话记录
     *
     * @param startTime 开始时间戳
     * @param endTime 结束时间戳
     * @param limitRecordCount 记录个数限制, 大于0为限制个数, 否则不限制
     */
    @Transaction
    fun queryChatSessionRecordListByTime(
        startTime: Long,
        endTime: Long,
        limitRecordCount: Int
    ): List<ChatSessionRecord> {
        if (startTime > endTime) return emptyList()
        val sessions = queryChatSessionsByTime(startTime, endTime)
        if (sessions.isEmpty()) return emptyList()
        val list = mutableListOf<ChatSessionRecord>()
        for (session in sessions) {
            val records = if (limitRecordCount > 0) {
                queryChatRecordBySessionID(session.mac, session.sessionID, limitRecordCount)
            } else {
                queryChatRecordBySessionID(session.mac, session.sessionID)
            }
            if (records.isEmpty()) continue
            list.add(ChatSessionRecord(session, records))
        }
        return list
    }
}
