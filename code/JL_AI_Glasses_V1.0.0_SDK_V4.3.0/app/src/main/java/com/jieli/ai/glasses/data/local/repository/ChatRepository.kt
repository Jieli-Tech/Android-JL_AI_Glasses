package com.jieli.ai.glasses.data.local.repository

import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.data.local.AppDatabase
import com.jieli.ai.glasses.data.local.dao.ChatDao
import com.jieli.ai.glasses.data.model.chat.ChatFcResult
import com.jieli.ai.glasses.data.model.chat.ChatRecord
import com.jieli.ai.glasses.data.model.chat.ChatSession
import com.jieli.ai.glasses.data.model.chat.ChatSessionRecord
import com.jieli.bluetooth.utils.JL_Log
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 对话记录数据变化监听 (会话/记录增删改后通知 UI 刷新)。
 */
interface OnChatDbChangeListener {
    /**
     * 对话记录数据发生变化 (主线程回调)
     */
    fun onChatDataChanged()
}

/**
 * ChatRepository
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: AI 对话功能存储器
 *
 * 命名约定: `sessionId` 表示 [ChatSession] 的数据库主键, `sessionID` 表示**库内会话键**
 * ([ChatSession.sessionID], [ChatRecord.sessionID])。对话记录以 `mac + sessionID` 归属。
 *
 * 注意 `sessionID` **不是**设备会话号: 设备会话号每次连接从 1 重来, 直接当归属键会让重连后的新会话
 * 与上一次连接的同号会话共用记录。库内键由 `AIChatManager.buildSessionKey` 生成(见那里的说明)。
 */
class ChatRepository private constructor(database: AppDatabase) {

    companion object {
        private const val TAG = "ChatRepository"

        @Volatile
        private var instance: ChatRepository? = null

        fun getInstance(): ChatRepository {
            return instance ?: synchronized(this) {
                instance ?: ChatRepository(
                    AppDatabase.getInstance(GlassesApplication.application)
                ).also { instance = it }
            }
        }
    }

    private val dao: ChatDao = database.chatDao()
    private val service: ExecutorService = Executors.newSingleThreadExecutor()

    /**
     * 数据变化监听集合 (UI 列表订阅)
     */
    private val dbChangeListeners = CopyOnWriteArrayList<OnChatDbChangeListener>()

    /**
     * 主线程 Handler (数据变化通知切主线程)
     */
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * 当前**正在写记录**的会话 ([addChatSession] 建会话时置入, [finishChatSession] /
     * [removeSessionRecord] 收尾时清空)
     *
     * 只记一个: 同一时刻只可能有一次 AI 对话会话在写记录。它的用途只有一个 —— 会话进行中用户把
     * 记录删空时, 不能连会话行一起删([removeChatRecords]), 否则这次会话之后写进去的记录就再也
     * 查不出来(记录列表是按会话表入口查的)。
     *
     * 存的是**插入后带主键**的会话: 收尾接口 ([finishChatSession] / [removeSessionRecord]) 拿到的
     * 是数据库主键, 按主键比对才认得出是不是同一个会话。
     */
    @Volatile
    private var activeSession: ChatSession? = null

    fun getDao(): ChatDao = dao

    private fun executeTask(task: Runnable) {
        if (service.isShutdown) {
            JL_Log.i(TAG, "executeTask", "service is shutdown.")
            return
        }
        service.execute(task)
    }

    /**
     * 注册对话记录数据变化监听 (主线程回调)
     */
    fun addDbChangeListener(listener: OnChatDbChangeListener) {
        dbChangeListeners.addIfAbsent(listener)
    }

    /**
     * 注销对话记录数据变化监听
     */
    fun removeDbChangeListener(listener: OnChatDbChangeListener) {
        dbChangeListeners.remove(listener)
    }

    /**
     * 广播数据变化 (切主线程, 供 UI 刷新对话记录列表)
     */
    private fun notifyDbChanged() {
        mainHandler.post {
            dbChangeListeners.forEach { it.onChatDataChanged() }
        }
    }

    // ============================================================
    // ChatSession
    // ============================================================

    fun addChatSession(session: ChatSession, callback: ((Int) -> Unit)? = null) {
        executeTask {
            val id = dao.insertChatSession(session)
            // 本次会话开始写记录: 记下来, 供删除记录时判断"会话行还删不删"([isSessionInUse])
            if (id > 0) activeSession = session.copy(id = id.toInt())
            callback?.invoke(id.toInt())
            notifyDbChanged()
        }
    }

    fun removeChatSession(sessionId: Int, callback: ((Boolean) -> Unit)? = null) {
        executeTask {
            callback?.invoke(removeSessionRecord(sessionId))
            notifyDbChanged()
        }
    }

    fun removeChatSession(sessionIds: List<Int>, callback: ((Map<Int, Boolean>) -> Unit)? = null) {
        if (sessionIds.isEmpty()) {
            callback?.invoke(emptyMap())
            return
        }
        executeTask {
            val map = mutableMapOf<Int, Boolean>()
            for (id in sessionIds) {
                map[id] = removeSessionRecord(id)
            }
            callback?.invoke(map)
            notifyDbChanged()
        }
    }

    fun updateChatSession(session: ChatSession, callback: ((Boolean) -> Unit)? = null) {
        executeTask {
            val count = dao.updateChatSession(session)
            callback?.invoke(count > 0)
            notifyDbChanged()
        }
    }

    /**
     * 会话结束收尾：清掉半截轮次，空会话删除，有记录的会话更新结束时间。
     *
     * 与 [addChatRecord] 共用同一串行线程，保证「最后一条记录先落库、本收尾后执行」，
     * 不会误删刚写进去的记录。
     *
     * @param sessionId 会话主键 ([ChatSession.id])
     * @param endTime 结束时间戳 (毫秒)
     */
    fun finishChatSession(sessionId: Int, endTime: Long, callback: ((Boolean) -> Unit)? = null) {
        executeTask {
            val session = dao.queryChatSessionById(sessionId)
            if (session == null) {
                JL_Log.w(TAG, "finishChatSession", "session not found. sessionId=$sessionId")
                callback?.invoke(false)
                return@executeTask
            }
            // 会话已收尾: 退出"正在写记录"状态, 之后删它的记录可以正常连空会话一起删
            clearActiveSession(sessionId)
            // 先清半截轮次再判空会话: 提问落库了但应答没来(设备按键打断、驱动级同步失败退出对话模式),
            // 这种"只有 ASR 没有 ANSWER"的残留既不该留在历史列表里, 也不该被回灌给模型当上下文
            val orphanCount = dao.deleteOrphanUserRecords(session.mac, session.sessionID)
            if (orphanCount > 0) {
                JL_Log.d(
                    TAG, "finishChatSession",
                    "drop $orphanCount unanswered question(s). sessionId=$sessionId"
                )
            }
            val records = dao.queryChatRecordBySessionID(session.mac, session.sessionID)
            val ret = if (records.isEmpty()) {
                // 无效会话(无对话记录): 直接删除
                JL_Log.d(TAG, "finishChatSession", "empty session, remove. sessionId=$sessionId")
                dao.deleteSessionAndRecordBySessionId(sessionId)
            } else {
                dao.updateChatSession(session.copy(endTime = endTime)) > 0
            }
            callback?.invoke(ret)
            notifyDbChanged()
        }
    }

    fun queryChatSession(sessionId: Int, callback: ((ChatSession?) -> Unit)? = null) {
        executeTask {
            callback?.invoke(dao.queryChatSessionById(sessionId))
        }
    }

    fun queryChatSessions(
        startTime: Long,
        endTime: Long,
        callback: ((List<ChatSession>) -> Unit)? = null
    ) {
        executeTask {
            callback?.invoke(dao.queryChatSessionsByTime(startTime, endTime))
        }
    }

    // ============================================================
    // ChatRecord
    // ============================================================

    fun addChatRecord(record: ChatRecord, callback: ((Int) -> Unit)? = null) {
        executeTask {
            val id = dao.insertChatRecord(record)
            callback?.invoke(id.toInt())
            notifyDbChanged()
        }
    }

    fun removeChatRecord(record: ChatRecord, callback: ((Boolean) -> Unit)? = null) {
        executeTask {
            val count = dao.deleteChatRecord(record)
            callback?.invoke(count > 0)
            notifyDbChanged()
        }
    }

    /**
     * 批量删除对话记录 (AI对话记录的编辑模式删除)
     *
     * 与 [removeSessionRecord] 一致: 记录引用图片理解的图片文件一并删除; 会话内记录被删空后,
     * 会话信息也一并删除(与 [finishChatSession] 的空会话处理保持一致),
     * **但正在进行的会话例外** —— 它还会继续写记录, 会话行删了就再也查不出来(见 [isSessionInUse])。
     *
     * @param recordIds 记录ID列表 ([ChatRecord.id])
     * @param callback 结果回调: 记录ID -> 是否删除成功
     */
    fun removeChatRecords(
        recordIds: List<Int>,
        callback: ((Map<Int, Boolean>) -> Unit)? = null
    ) {
        if (recordIds.isEmpty()) {
            callback?.invoke(emptyMap())
            return
        }
        executeTask {
            val result = mutableMapOf<Int, Boolean>()
            for (id in recordIds) {
                val record = dao.queryChatRecordById(id)
                if (record == null) {
                    JL_Log.w(TAG, "removeChatRecords", "record not found. id=$id")
                    result[id] = false
                    continue
                }
                // 先删库、成功了再删图: 反过来的话, 删库失败(行已不存在/写入异常)就留下一条指向
                // 已删文件的记录 —— 列表里永久裂图, 之后的刷新也修不回来
                val deleted =
                    dao.deleteChatRecordAndEmptySession(record, sessionInUse = isSessionInUse(record))
                if (deleted) {
                    val imagePath = extractImagePath(record.fcResult)
                    if (!TextUtils.isEmpty(imagePath)) {
                        File(imagePath).delete()
                    }
                }
                result[id] = deleted
                JL_Log.d(TAG, "removeChatRecords", "id : $id ---> $deleted")
            }
            callback?.invoke(result)
            notifyDbChanged()
        }
    }

    fun updateChatRecord(record: ChatRecord, callback: ((Boolean) -> Unit)? = null) {
        executeTask {
            val count = dao.updateChatRecord(record)
            callback?.invoke(count > 0)
            notifyDbChanged()
        }
    }

    /**
     * 删除指定设备的全部 AI 对话数据 (会话 + 记录)
     *
     * 设备从配对历史中被移除 (解除配对 / 恢复出厂设置) 时调用, 见 `GlassesViewModel.onHistoryBluetoothDeviceChange`。
     * 与其它写操作共用同一串行线程, 保证排在在途的记录写入之后执行。
     *
     * @param macs 设备的全部地址 (见 `DeviceUtil.getHistoryDeviceAddresses`)
     * @param callback 删除的对话记录行数回调
     */
    fun removeDeviceData(macs: List<String>, callback: ((Int) -> Unit)? = null) {
        if (macs.isEmpty()) {
            callback?.invoke(0)
            return
        }
        executeTask {
            val count = dao.deleteAllByMac(macs)
            // 会话行已经删了, 顺手退出"正在写记录"状态, 免得之后的 finishChatSession 拿着主键空跑
            activeSession?.let { session ->
                if (macs.any { it.equals(session.mac, true) }) activeSession = null
            }
            callback?.invoke(count)
            notifyDbChanged()
        }
    }

    /**
     * 更新对话记录的反馈 (点赞/差评)
     *
     * @param recordId 记录ID
     * @param feedback 反馈值: [ChatRecord.FEEDBACK_NONE] / [ChatRecord.FEEDBACK_LIKE] / [ChatRecord.FEEDBACK_DISLIKE]
     */
    fun updateChatRecordFeedback(recordId: Int, feedback: Int, callback: ((Boolean) -> Unit)? = null) {
        executeTask {
            val record = dao.queryChatRecordById(recordId)
            if (record == null) {
                JL_Log.w(TAG, "updateChatRecordFeedback", "record not found. id=$recordId")
                callback?.invoke(false)
                return@executeTask
            }
            val count = dao.updateChatRecord(record.copy(feedback = feedback))
            callback?.invoke(count > 0)
            notifyDbChanged()
        }
    }

    /**
     * 删除会话中指定轮次最后一条指定角色的对话记录
     *
     * 与 [addChatRecord] 共用同一串行线程, 保证「先保存、后删除」的顺序。
     *
     * 注意: 暂无调用方 —— 它是给「回滚某轮已落库记录」这类需求准备的(原先只有 ChatClient 的打断路径用,
     * 而打断自身已按协议删除, 见 `ai-chat-pending-issues.md` 的 #16)。留着是因为它与 [removeChatRecords]
     * 同属删除族 API、且不涉及任何运行时语义; 若长期无人用可直接删。
     *
     * @param mac 设备地址
     * @param sessionID 库内会话键 ([ChatSession.sessionID])
     * @param roundID 轮次ID
     * @param role 角色: [ChatRecord.ROLE_USER] 等
     */
    fun removeLastChatRecord(
        mac: String,
        sessionID: Int,
        roundID: Int,
        role: String,
        callback: ((Boolean) -> Unit)? = null
    ) {
        executeTask {
            val record = dao.queryLastChatRecord(mac, sessionID, roundID, role)
            if (record == null) {
                JL_Log.w(
                    TAG, "removeLastChatRecord",
                    "record not found. mac=$mac, sessionID=$sessionID, roundID=$roundID, role=$role"
                )
                callback?.invoke(false)
                return@executeTask
            }
            val count = dao.deleteChatRecord(record)
            JL_Log.d(
                TAG, "removeLastChatRecord",
                "mac=$mac, sessionID=$sessionID, roundID=$roundID, role=$role -> $count"
            )
            callback?.invoke(count > 0)
            notifyDbChanged()
        }
    }

    fun queryChatRecords(
        mac: String,
        sessionID: Int,
        limit: Int = 0,
        callback: ((List<ChatRecord>) -> Unit)? = null
    ) {
        executeTask {
            val list = if (limit > 0) {
                dao.queryChatRecordBySessionID(mac, sessionID, limit)
            } else {
                dao.queryChatRecordBySessionID(mac, sessionID)
            }
            callback?.invoke(list)
        }
    }

    /**
     * 取最近的一段有效对话记录，供跨会话回灌历史用（判定见 `ChatHistorySeed`）
     *
     * **不按会话过滤**：设备按键切出来的是"会话"、不是"话题" —— 用户连着按几次键聊的其实是同一段
     * 对话，回灌时要能跨过这些边界（真正的边界是应答上的 `<END>` 标签，由 `ChatHistorySeed` 判定）。
     *
     * 与写操作共用同一串行线程，保证能查到刚写完的记录（上一次会话的收尾写入与本查询都在这一条队列上）。
     *
     * @param mac 设备地址
     * @param beforeTime 时间上界（当前会话开始时刻，免得把当前会话自己的记录当历史）
     * @param limit 记录条数上限（调用方传"上限 + 1"，用来判断有没有超限）
     * @param callback 结果回调（按时间**倒序**）
     */
    fun queryHistorySeedRecords(
        mac: String,
        beforeTime: Long,
        limit: Int,
        callback: ((List<ChatRecord>) -> Unit)? = null
    ) {
        if (mac.isEmpty() || limit <= 0) {
            callback?.invoke(emptyList())
            return
        }
        executeTask {
            callback?.invoke(
                dao.queryValidChatRecords(mac, beforeTime, ChatRecord.REPLY_TAG_UNKNOWN, limit)
            )
        }
    }

    // ============================================================
    // 组合查询
    // ============================================================

    fun queryChatSessionRecord(
        sessionId: Int,
        callback: ((ChatSessionRecord?) -> Unit)? = null
    ) {
        executeTask {
            callback?.invoke(dao.queryChatSessionRecordBySessionId(sessionId))
        }
    }

    fun queryChatSessionRecordByTime(
        startTime: Long,
        endTime: Long,
        limit: Int = 0,
        callback: ((List<ChatSessionRecord>) -> Unit)? = null
    ) {
        executeTask {
            callback?.invoke(dao.queryChatSessionRecordListByTime(startTime, endTime, limit))
        }
    }

    /**
     * 清除上次进程遗留的半截轮次 (App 启动时调用一次)
     *
     * 「半截轮次」= 一轮对话只有提问没有应答。会话正常收尾时 [finishChatSession] 已经清过一遍, 这里
     * 补的是**走不到收尾**的那部分 —— App 被系统杀掉。调用时机刻意只在启动那一刻: 用户删记录后不清,
     * 否则用户删掉一条应答会连带把对应的提问也删掉("删一条变删两条")。
     *
     * 判据落在"会话有没有收尾"上(见 `ChatDao.deleteOrphanUserRecordsOfUnfinishedSessions`), 所以
     * 用户自己删出来的孤儿天然被排除。
     */
    fun cleanupStaleRecords() {
        executeTask {
            //正在写记录的会话也是"没收尾"的, 必须排除: 它当前那轮提问刚落库、应答还在路上
            val active = activeSession
            val count = dao.cleanupStaleRecords(
                active?.mac ?: "", active?.sessionID ?: ChatSession.INVALID_SESSION_ID
            )
            if (count > 0) {
                JL_Log.d(
                    TAG, "cleanupStaleRecords",
                    "drop $count unanswered question(s) of unfinished session(s)."
                )
            }
        }
    }

    /**
     * 分页查询会话记录 (按会话开始时间倒序取最近的 limit 个会话, 返回时按「旧 -> 新」排序)
     *
     * 用于对话记录列表: 默认取最新的 1 个会话, 每次上拉再往前多取 1~2 个会话。
     * 无对话记录的空会话不返回。
     *
     * @param mac 设备地址
     * @param limit 会话个数限制 (小于等于0时不查询)
     * @param callback 结果回调: 会话记录列表(旧->新) + 是否还有更早的记录
     */
    fun queryChatSessionRecordPage(
        mac: String,
        limit: Int,
        callback: ((List<ChatSessionRecord>, Boolean) -> Unit)? = null
    ) {
        if (limit <= 0) {
            callback?.invoke(emptyList(), false)
            return
        }
        executeTask {
            // 先取最近的 limit 个会话(倒序), 用于判断是否还有更早的记录
            val sessions = dao.queryChatSessionsByPage(mac, limit)
            val list = ArrayList<ChatSessionRecord>(sessions.size)
            for (session in sessions.asReversed()) {
                val records = dao.queryChatRecordBySessionID(session.mac, session.sessionID)
                if (records.isEmpty()) continue
                list.add(ChatSessionRecord(session, records))
            }
            callback?.invoke(list, sessions.size >= limit)
        }
    }

    // ============================================================
    // 内部操作
    // ============================================================

    /**
     * 删除会话及其记录, 并清理这些记录引用的图片文件
     *
     * 先删库、成功了再删图: 反过来的话, 删库失败就留下指向已删文件的记录(列表里永久裂图)。
     *
     * @param sessionId 会话主键 ([ChatSession.id])
     */
    private fun removeSessionRecord(sessionId: Int): Boolean {
        val session = dao.queryChatSessionById(sessionId)
        if (session == null) {
            JL_Log.w(TAG, "removeSessionRecord", "session not found. sessionId=$sessionId")
            return false
        }
        // 图片路径要先查出来(删库后就查不到了)
        val records = dao.queryChatRecordBySessionID(session.mac, session.sessionID)
        val ret = dao.deleteSessionAndRecordBySessionId(sessionId)
        if (ret) {
            // 会话(及其记录)已删除: 退出"正在写记录"状态
            clearActiveSession(sessionId)
            for (record in records) {
                val imagePath = extractImagePath(record.fcResult)
                if (!TextUtils.isEmpty(imagePath)) {
                    File(imagePath).delete()
                }
            }
        }
        JL_Log.d(TAG, "removeSessionRecord", "sessionId : $sessionId ---> $ret")
        return ret
    }

    /**
     * 该记录所属会话是否仍在写记录 (即 [activeSession])
     *
     * 按 `mac + 库内会话键` 比对 —— 与记录的归属条件一致([ChatRecord.sessionID] 不是数据库主键)。
     */
    private fun isSessionInUse(record: ChatRecord): Boolean {
        val session = activeSession ?: return false
        return session.mac == record.mac && session.sessionID == record.sessionID
    }

    /**
     * 清掉"正在写记录"的标记 (仅当确实是该会话时)
     */
    private fun clearActiveSession(sessionId: Int) {
        if (activeSession?.id == sessionId) activeSession = null
    }

    /**
     * 从 fcResult JSON 中提取图片本地路径
     */
    private fun extractImagePath(fcResult: String): String = ChatFcResult.extractImagePath(fcResult)
}
