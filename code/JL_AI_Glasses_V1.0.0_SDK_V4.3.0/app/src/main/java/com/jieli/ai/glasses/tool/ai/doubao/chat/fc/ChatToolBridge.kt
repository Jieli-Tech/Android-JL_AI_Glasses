package com.jieli.ai.glasses.tool.ai.doubao.chat.fc

import com.jieli.ai.glasses.tool.ai.doubao.chat.image.model.request.ImageInput

/**
 * ChatToolBridge - FC 工具与 App 侧 AI 会话之间的桥接
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/15
 * note: [ChatToolHandler.exe] 跑在 ChatLlm 的工作线程上, 有两类信息它自己拿不到, 由注入方
 *       (会话管理层 AIChatManager) 提供:
 *       - [captureImage] 设备图片: 设备拍照后经 0x2C 上报, 由会话层落盘后交接给等图的工具线程
 *         (见 [DefaultTools.NAME_TAKE_PHOTO]);
 *       - [getSessionID] 设备会话号: 录像等音视频命令要带, 会话层从设备下发的 AI 对话配置里知道
 *         (见 [DefaultTools.NAME_START_RECORDING] / [DefaultTools.NAME_STOP_RECORDING])。
 *       未注入(未接管设备链路)时, 依赖它的工具直接失败。
 */
interface ChatToolBridge {
    /**
     * 触发设备拍照并阻塞等待图片回传
     *
     * 会阻塞调用线程, 只能在工具执行线程调用 (FC 阶段本就不可打断)。
     *
     * @param timeoutMillis 等待图片回传的最长时间 (毫秒)
     * @return 图片输入 (含本地文件路径); 设备不支持拍照/命令失败/超时/被打断返回 null
     */
    fun captureImage(timeoutMillis: Long): ImageInput?

    /**
     * 当前 AI 对话的设备会话号 (与设备下发的 [com.jieli.bluetooth.bean.ai.AIChatConfig.sessionID] 一致)
     *
     * @return 会话号; 未建立会话时返回 [com.jieli.ai.glasses.data.model.chat.ChatSession.INVALID_SESSION_ID]
     */
    fun getSessionID(): Int

    /**
     * 放宽本轮的超时预算 (毫秒)
     *
     * 工具内部要再调一次耗时服务时（如联网搜索要再跑一次大模型、拍照要等蓝牙传图），阻塞时间会
     * 超过语音轮默认的 30s 看门狗 —— 由工具先声明预算，会话层把它转成「云端处理中（还活着）」的
     * 状态同步，设备与 SDK 两侧的看门狗都会按新值重新计时。
     *
     * @param timeoutMillis 本轮的超时预算（毫秒）
     */
    fun extendTurnTimeout(timeoutMillis: Int)

    /**
     * 日程工具发现日历权限未授予时,**报信**给 App 侧去申请（见 [DefaultTools.NAME_ADD_SCHEDULE]）
     *
     * 工具自己拉不起权限弹窗: [ChatToolHandler.execute] 跑在会话线程, 而且用户戴着眼镜说话时手机
     * 可能整个在后台 —— 后台拉起系统权限弹窗会被系统拦掉。所以这里只负责报信, 由 App 侧决定什么时候
     * 弹: 有前台界面就立刻弹, 在后台就先记账、等界面回到前台再弹。
     *
     * 调用后工具**照常返回失败话术**（不阻塞等授权）: 用户授权与否是秒级也可能永远不来的事, 卡住
     * 整轮 AI 对话的代价远大于让用户再说一遍。
     */
    fun notifyCalendarPermissionNeeded()
}
