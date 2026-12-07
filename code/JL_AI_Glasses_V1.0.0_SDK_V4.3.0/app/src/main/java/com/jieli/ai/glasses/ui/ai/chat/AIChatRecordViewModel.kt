package com.jieli.ai.glasses.ui.ai.chat

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.jieli.ai.glasses.data.local.repository.ChatRepository
import com.jieli.ai.glasses.data.local.repository.OnChatDbChangeListener
import com.jieli.ai.glasses.data.model.chat.ChatRecord
import com.jieli.ai.glasses.data.model.chat.ChatSessionRecord
import com.jieli.ai.glasses.ui.base.BaseViewModel
import com.jieli.ai.glasses.util.DeviceUtil

/**
 * AIChatRecordViewModel
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc AI对话记录逻辑实现
 * @since 2026/9/2
 *
 * 记录按会话分页加载: 默认展示最新的 [DEFAULT_SESSION_COUNT] 个会话, 上拉每次再往前
 * 加载 [LOAD_MORE_SESSION_COUNT] 个会话; 会话/对话记录变化由数据库回调触发刷新。
 */
class AIChatRecordViewModel : BaseViewModel() {

    companion object {
        /**
         * 首屏加载的会话个数 (默认展示最新的会话记录)
         */
        private const val DEFAULT_SESSION_COUNT = 1

        /**
         * 上拉加载每次追加的会话个数
         */
        private const val LOAD_MORE_SESSION_COUNT = 2
    }

    /**
     * 会话记录分页结果
     *
     * @param records 会话记录列表 (按「旧 -> 新」排序)
     * @param hasMore 是否还有更早的记录
     */
    data class SessionRecordPage(
        val records: List<ChatSessionRecord>,
        val hasMore: Boolean
    )

    /**
     * 已加载的会话个数 (分页游标, 数据刷新时按该数量重新查询)
     */
    private var loadedSessionCount = DEFAULT_SESSION_COUNT

    /**
     * 是否正在加载更早的记录 (防止重复累加游标)
     */
    @Volatile
    private var isLoadingMore = false

    /**
     * 会话记录分页结果
     */
    private val _sessionRecordPageMLD = MutableLiveData<SessionRecordPage>()
    val sessionRecordPageMLD: LiveData<SessionRecordPage> = _sessionRecordPageMLD

    /**
     * 对话记录数据变化监听 (会话/对话记录增删改后刷新列表)
     */
    private val dbChangeListener = object : OnChatDbChangeListener {

        override fun onChatDataChanged() {
            loadSessionRecords()
        }
    }

    init {
        ChatRepository.getInstance().addDbChangeListener(dbChangeListener)
    }

    /**
     * 加载已加载过的会话记录 (首次进入、数据变化时刷新)
     */
    fun loadSessionRecords() {
        querySessionRecords()
    }

    /**
     * 上拉加载更早的会话记录
     */
    fun loadMoreRecords() {
        if (isLoadingMore) return
        loadedSessionCount += LOAD_MORE_SESSION_COUNT
        querySessionRecords()
    }

    /**
     * 更新对话记录的反馈 (点赞/差评)
     *
     * 数据更新后由 [dbChangeListener] 触发列表刷新, 从而更新界面上的反馈状态。
     *
     * @param record 对话记录
     * @param feedback 反馈值: [ChatRecord.FEEDBACK_NONE] / [ChatRecord.FEEDBACK_LIKE] / [ChatRecord.FEEDBACK_DISLIKE]
     */
    fun updateFeedback(record: ChatRecord, feedback: Int) {
        if (record.id <= 0 || record.feedback == feedback) return
        ChatRepository.getInstance().updateChatRecordFeedback(record.id, feedback)
    }

    /**
     * 删除对话记录结果: true为全部删除成功
     */
    private val _deleteRecordsMLD = MutableLiveData<Boolean>()
    val deleteRecordsMLD: LiveData<Boolean> = _deleteRecordsMLD

    /**
     * 删除对话记录 (编辑模式)
     *
     * 删除后由 [dbChangeListener] 触发列表刷新; 会话内记录被删空时会话信息一并删除。
     * 结果通过 [deleteRecordsMLD] 回调 (主线程) —— 存储器回调在串行线程中执行, 不能直接刷新界面。
     *
     * @param records 待删除的对话记录
     */
    fun deleteRecords(records: List<ChatRecord>) {
        if (records.isEmpty()) return
        ChatRepository.getInstance().removeChatRecords(records.map { it.id }) { result ->
            _deleteRecordsMLD.postValue(result.isNotEmpty() && result.values.all { it })
        }
    }

    /**
     * 查询会话记录 (查询在存储器串行线程中执行, 结果回调到主线程刷新列表)
     */
    private fun querySessionRecords() {
        isLoadingMore = true
        val mac = DeviceUtil.getDeviceMac() ?: ""
        ChatRepository.getInstance().queryChatSessionRecordPage(
            mac, loadedSessionCount
        ) { records, hasMore ->
            isLoadingMore = false
            _sessionRecordPageMLD.postValue(SessionRecordPage(records, hasMore))
        }
    }

    override fun destroy() {
        ChatRepository.getInstance().removeDbChangeListener(dbChangeListener)
    }
}
