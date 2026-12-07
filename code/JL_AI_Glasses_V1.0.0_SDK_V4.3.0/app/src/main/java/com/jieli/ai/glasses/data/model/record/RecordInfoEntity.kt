package com.jieli.ai.glasses.data.model.record

import androidx.room.Entity
import com.jieli.bluetooth.constant.ErrorCode

/**
 * RecordInfoEntity - 录音记录（**唯一事实来源**）
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/10/14
 * note: 录音的元数据全部落在这里，磁盘上只留音频与字幕两个内容文件。
 *
 *       **主键 `(deviceAddress, deviceFileName)`**：`deviceFileName` 是设备端给的文件名
 *       （如 `L0IHBAA1.ops`），它编码了类型 + 录音时刻，是设备侧的天然唯一标识。
 *       用它当键（而不是时间戳）有两个好处：
 *       1. 不会因为两台设备在同一秒录音而互相覆盖；
 *       2. 目录名 / 文件名都由它推导，同一秒的现场录音与通话录音也不会撞目录。
 *
 *       **重命名只动「展示名」这一条线**：改 [displayName]，并把目录里的音频 / 字幕文件改成新名
 *       （本地文件名就是展示名）。**不改 [deviceFileName]、也不改目录名** —— 设备文件名是与设备对账的
 *       依据，目录名是结构化的时间戳。
 *
 *       **字段语义（取值、谁写、谁读、坑）以
 *       [com.jieli.ai.glasses.tool.record.bean.RecordInfo] 为准**，那边有一张状态/语言字段速查表；
 *       这里只写存储层的事（默认值、谁更新），同一件事别写两遍 —— 两处描述迟早漂移。
 */
@Entity(tableName = "RecordInfo", primaryKeys = ["deviceAddress", "deviceFileName"])
data class RecordInfoEntity(
    /**
     * 设备地址（MAC 去掉冒号，既是目录名也是主键之一，见 DeviceUtil.formatDeviceAddress）
     */
    var deviceAddress: String = "",
    /**
     * 设备端文件名，如 `L0IHBAA1.ops`；落库后不再变
     */
    var deviceFileName: String = "",
    /**
     * 本地显示名（即昵称）：落库时是自动生成的「现场录音-N / 通话录音-N」，用户重命名后覆盖它
     */
    var displayName: String = "",
    /**
     * 录音时间戳（毫秒），由 [deviceFileName] 解析而来
     */
    var timestamp: Long = 0,
    /**
     * 时长（毫秒）
     */
    var duration: Long = 0,
    /**
     * 类型：库里存 [RecordType.code]（现场录音 / 通话录音）
     */
    var type: Int = RecordType.LIVE_RECORDING.code,
    /**
     * 转写结果码，取值 [ErrorCode]；成功 [ErrorCode.ERR_NONE]
     *
     * 默认值必须是 [ErrorCode.ERR_UNKNOWN] 而不是 0 —— **0 就是 ERR_NONE「成功」**，
     * 谁将来插一行忘了传这个字段，那条录音会被当成「已转写」。
     */
    var transcribeResultCode: Int = ErrorCode.ERR_UNKNOWN,
    /**
     * 翻译结果码，取值 [ErrorCode]：成功 [ErrorCode.ERR_NONE]，失败写实际错误码，
     * **没开翻译写 [ErrorCode.ERR_UNKNOWN]**
     *
     * 默认值与 [transcribeResultCode] 同理：**`0` 就是 ERR_NONE「成功」**，默认给 0 的话，
     * 一条从没翻译过的记录会被当成「翻译成功」。
     */
    var translateResultCode: Int = ErrorCode.ERR_UNKNOWN,
    /**
     * 源语言代码（取值见 SubtitleTranslateLanguage 的 `code`：0=自动、1=中文 … 8=俄语）；默认 0 = 自动
     */
    var sourceLanguageCode: Int = 0,
    /**
     * 是否翻译：0/1（存的是转写时弹窗的翻译开关）
     */
    var translateEnable: Int = 0,
    /**
     * 翻译的目标语言代码，取值同 [sourceLanguageCode]；`-1` = 没开翻译
     */
    var targetLanguageCode: Int = -1,
    /**
     * 识别任务唯一标识（UUID）；落库后无人读
     */
    var taskId: String = "",
    /**
     * 设备端文件簇号，为二次下载预留；当前只写不读
     */
    var cluster: Int = -1,
)
