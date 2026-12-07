package com.jieli.ai.glasses.data.model.chat

import android.os.Parcelable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.parcelize.Parcelize

/**
 * ChatRecord - AI 对话记录
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 单条对话记录, 含会话ID/轮次ID/角色/对话内容/FC/图片理解信息
 */
@Parcelize
@Entity
data class ChatRecord(
    /**
     * 记录ID
     */
    @PrimaryKey(autoGenerate = true)
    var id: Int = 0,
    /**
     * 设备地址
     */
    var mac: String = "",
    /**
     * 会话ID (绑定 [ChatSession.sessionID], 非 [ChatSession.id])
     */
    var sessionID: Int = ChatSession.INVALID_SESSION_ID,
    /**
     * 轮次ID: 同一次会话内第几轮问答, 从1开始递增
     */
    var roundID: Int = INVALID_ROUND_ID,
    /**
     * 角色: user / assistant / tool
     */
    var role: String = "",
    /**
     * 角色名称 (展示用), 如 "用户" / "AI助手"
     */
    var nickname: String = "",
    /**
     * 对话内容: user=提问, assistant=应答
     */
    var chatContent: String = "",
    /**
     * Function Calling 调用详情 (JSON 字符串): 模型请求的 tool call (name + arguments), 无 FC 时为空
     */
    var fcContent: String = "",
    /**
     * Function Calling 执行结果 (JSON 字符串): 工具返回结果, 无 FC 时为空
     *
     * 统一带 `success` 标明这次调用成功与否, 便于复盘;
     * 拍照识图时: {"success":true,"imagePath":"/sdcard/.../photo.jpg","imageResult":"上面写着'会议室'"}
     */
    var fcResult: String = "",
    /**
     * 反馈: 无 / 点赞 / 差评
     */
    var feedback: Int = FEEDBACK_NONE,
    /**
     * 应答结果码 (ErrorCode.ERR_NONE=0 表示成功), 仅 assistant 记录有效
     */
    var resultCode: Int = RESULT_CODE_SUCCESS,
    /**
     * 应答结果描述 (成功为空, 失败记录错误描述), 仅 assistant 记录有效
     */
    var resultMessage: String = "",
    /**
     * 应答标签: 本轮模型给出的「是否继续对话」控制标签, 取值见 [REPLY_TAG_KEEP] / [REPLY_TAG_END] /
     * [REPLY_TAG_UNKNOWN], 仅 assistant 记录有效
     *
     * 落库的 [chatContent] 是**剥掉标签之后**的正文, 所以"这一轮答完了还是在等用户补充"只能靠这一列
     * 还原 —— 跨会话回灌历史时要按它找"上一个自然收尾点"。
     *
     * 失败/兜底应答没有标签, 一律记 [REPLY_TAG_UNKNOWN]; 升级前的老记录由迁移补成 UNKNOWN。回灌历史时
     * UNKNOWN 会被过滤掉, 免得把"不好意思，我没听清"这类修复性提示语当成上下文。
     */
    @ColumnInfo(defaultValue = "'<UNKNOWN>'")
    var replyTag: String = REPLY_TAG_UNKNOWN,
    /**
     * 时间戳 (毫秒)
     */
    var time: Long = 0L
) : Parcelable {

    companion object {
        const val ROLE_USER = "user"
        const val ROLE_ASSISTANT = "assistant"
        const val ROLE_TOOL = "tool"

        /**
         * 应答标签: 需要用户继续补充
         *
         * 字面量与 [com.jieli.ai.glasses.tool.ai.doubao.chat.ChatClient.TURN_TOKEN_KEEP] **同源**
         * (那边直接引用本常量), 改一处即可。
         */
        const val REPLY_TAG_KEEP = "<KEEP>"

        /** 应答标签: 回答已完整, 无需用户继续 */
        const val REPLY_TAG_END = "<END>"

        /** 应答标签: 没有标签 (失败/兜底应答, 以及升级前的老记录) */
        const val REPLY_TAG_UNKNOWN = "<UNKNOWN>"

        /** 无效轮次ID (未设置轮次时使用) */
        const val INVALID_ROUND_ID = 0

        /** 应答成功结果码 (与 ErrorCode.ERR_NONE 一致) */
        const val RESULT_CODE_SUCCESS = 0

        /** 用户角色展示名 */
        const val NICKNAME_USER = "用户"

        /** AI 助手角色展示名 */
        const val NICKNAME_ASSISTANT = "AI助手"

        /** 无反馈 */
        const val FEEDBACK_NONE = 0
        /** 点赞 */
        const val FEEDBACK_LIKE = 1
        /** 差评 */
        const val FEEDBACK_DISLIKE = 2
    }

    fun isValidRecord(): Boolean {
        return id >= 0 && mac.isNotEmpty() && sessionID > ChatSession.INVALID_SESSION_ID
                && roundID > INVALID_ROUND_ID && role.isNotEmpty()
                && chatContent.isNotEmpty() && time > 0
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as ChatRecord

        if (id != other.id) return false
        if (sessionID != other.sessionID) return false
        if (roundID != other.roundID) return false
        if (mac != other.mac) return false

        return true
    }

    override fun hashCode(): Int {
        var result = id
        result = 31 * result + sessionID
        result = 31 * result + roundID
        result = 31 * result + mac.hashCode()
        return result
    }
}
