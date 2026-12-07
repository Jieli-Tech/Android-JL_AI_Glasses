package com.jieli.ai.glasses.tool.usb

import com.jieli.ai.glasses.tool.usb.bean.UsbFileInfo
import com.jieli.bluetooth.bean.base.BaseError
import java.io.File

/**
 * UsbSyncState
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/9/28
 * note: 设备文件同步状态
 *
 * 做成粘性状态而非一次性事件：它描述的是 UsbManager 的真实处境（尤其是
 * [AwaitingSelection] 表示「正在等用户选文件」），相册页重建后据此恢复现场，
 * 不需要额外的事件重放机制。
 */
sealed interface UsbSyncState {

    /** 空闲：没在查询也没在同步 */
    object Idle : UsbSyncState

    /** 正在枚举设备文件并计算未同步列表 */
    object Querying : UsbSyncState

    /**
     * 等待用户勾选要同步的文件
     *
     * 不会出现空列表：没有未同步文件时直接走 [Completed]（空列表），避免弹出一个空弹窗。
     */
    data class AwaitingSelection(val files: List<UsbFileInfo>) : UsbSyncState

    /** 同步中 */
    data class Syncing(val done: Int, val total: Int) : UsbSyncState

    /**
     * 同步结束
     *
     * [copied] 为空表示「没有需要同步的新文件」—— 手动点 Import 时全部已同步走这里，
     * 相册页据此提示用户而不是静默无反应。
     */
    data class Completed(val copied: List<File>) : UsbSyncState

    /**
     * 失败
     *
     * 错误统一用 SDK 的 [BaseError]（`ErrorCode` 的子码 + `code2Msg` 生成的描述），不再自建错误码。
     * 界面按 `error.subCode` 映射本地化文案，取不到时回退到 `error.message`。
     */
    data class Failed(val error: BaseError) : UsbSyncState
}
