package com.jieli.ai.glasses.tool.record.manager

import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.local.repository.RecordRepository
import com.jieli.ai.glasses.data.model.record.RecordInfoEntity
import com.jieli.ai.glasses.data.model.record.RecordType
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.tool.record.bean.RecordInfo
import com.jieli.ai.glasses.tool.record.uitl.RecordFileNameUtil
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.JL_Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 录音文件管理器
 *
 * @author ZhangHuanMing
 * @create 2026/8/12
 * @note 元数据的唯一事实来源是数据库（[RecordRepository] / `RecordInfo` 表）。
 *       磁盘上**每条录音一个目录**，目录名带类型与时间戳，内容按展示名命名：
 *
 * ```
 * {appRoot}/{userUUID}/{deviceAddress}/ai_record/
 *     note_live_20261015-154142/       ← note_{live|call}_{yyyyMMdd-HHmmss}
 *         现场录音-1.wav                ← 音频（文件名 = 展示名）
 *         现场录音-1.srt                ← 转写产物（转写成功后才存在）
 *     note_call_20261015-160308/
 *         通话录音-1.wav
 * ```
 *
 * 目录隔离带来两件事：
 * 1. **打包 zip 时整个目录就是一条完整记录**（音频 + 字幕 + 后续可能加的其它产物），不用按名字逐个挑；
 * 2. 不同录音的文件**物理隔离**，改名的重名风险只在同一目录内 —— 跨记录重名不再会覆盖文件。
 *
 * 三个约定：
 * 1. **本地文件名 = 展示名**（`L0IHBAA1.ops` 下载后变成 `现场录音-1.wav`）。
 *    展示名到文件名的映射只有 [RecordFileNameUtil.sanitizeFileName] 一处 —— 用户可能输入非法字符，
 *    路径推导必须走它，否则「文件名 = f(展示名)」这条不变式就断了。
 * 2. **重命名就是改本地文件名**（音频与字幕一起改，目录名不动），同时更新库里的展示名。
 * 3. **设备文件名 [RecordInfo.deviceFileName] 是身份**，落库后不再变 —— 与设备对账、去重都靠它。
 *
 * **线程约束**：读写都会落到 Room，调用方仍应放在 IO 线程 —— 数据层（[RecordRepository]）会把访问
 * 统一投到它自己的 DB 线程，但调用方要阻塞等结果，主线程调用就是一次 UI 卡顿。界面上的
 * 重命名 / 删除走 [updateRecordDisplayNameAsync] / [deleteRecordAsync]。
 */
class RecordFileManager private constructor() {

    companion object {

        private const val TAG = "RecordFileManager"

        /** 单条录音的目录名前缀 */
        private const val RECORD_FOLDER_PREFIX = "note_"

        /** 目录名里的时间格式：24 小时制、不带冒号（冒号在导出解压到 Windows 时是非法字符） */
        private const val FOLDER_TIME_PATTERN = "yyyyMMdd-HHmmss"

        /** 现场录音的目录名片段，对应 [RecordType.LIVE_RECORDING] */
        private const val FOLDER_TYPE_LIVE = "live"

        /** 通话录音的目录名片段，对应 [RecordType.CALL_RECORDING] */
        private const val FOLDER_TYPE_CALL = "call"

        private const val AUDIO_SUFFIX = ".wav"
        private const val SUBTITLE_SUFFIX = ".srt"

        /**
         * 目录名里的时间格式化器
         *
         * SimpleDateFormat 非线程安全，而 [recordFolderOf] 在列表加载路径上每条记录都要算一次
         * （[audioFileOf] / [subtitleFileOf] 也都由它推导），所以按线程挂一份，别每次新建。
         */
        private val folderTimeFormat = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue(): SimpleDateFormat =
                SimpleDateFormat(FOLDER_TIME_PATTERN, Locale.US)
        }

        @Volatile
        private var instance: RecordFileManager? = null

        fun getInstance(): RecordFileManager {
            return instance ?: synchronized(this) {
                instance ?: RecordFileManager().also { instance = it }
            }
        }
    }

    private val repository = RecordRepository.getInstance()

    /** 用户根目录：{appRoot}/{userUUID}；未登录时为空目录，[getAllRecords] 返回空列表 */
    @Volatile
    var userDir: File = File("")
        private set

    /** 录音列表变化监听器列表 */
    private val listeners = mutableListOf<RecordFileManagerListener>()
    private val lock = Any()

    /**
     * 界面发起的写操作走这里（见 [updateRecordDisplayNameAsync] / [deleteRecordAsync]）
     */
    private val ioExecutor: ExecutorService =
        Executors.newSingleThreadExecutor { r -> Thread(r, "RecordFileManager-IO") }

    /**
     * 「文件名」与「库里的展示名」的一致性锁
     *
     * 只保护两段：**重命名**（改文件名 → 改库）与 **[getAllRecords] 的有效性清理**。
     *
     * 不互斥的话有个会丢数据的竞态：重命名刚把音频改成新名、还没改库时，并发一次查询会按
     * **旧展示名**算出路径 → 文件不存在 → 误判「无效」把这条记录删掉；随后重命名发现改库失败
     * 又回滚文件名，最终变成「文件在盘上、库里没记录」。
     *
     * 新建 / 删除**不需要**进这把锁：新建是「先落文件再插行」（读到行时文件已就绪），
     * 删除是「先删行再删文件」（读到行时一定还有文件）—— 都不会产生假阳性，
     * 而且 `createRecord` 里可能有几百 MB 的复制，不该占着锁。
     */
    private val consistencyLock = Any()

    /**
     * 刷新用户根目录
     *
     * **根为 null 时必须清空、不能沿用旧值**：业务根可能从外部切到内部（或临时不可用），
     * 旧根会让 [getAllRecords] 把全部记录按「文件不存在」清理掉（库行是全局表，误删无法恢复）。
     *
     * @param appRoot 当前业务数据根；null 表示当前不可用
     */
    fun refreshUserDirectory(appRoot: File?) {
        val userUUid = ConfigKit.getInstance().getUserUUID()
        if (appRoot == null || userUUid.isEmpty()) {
            //没登录/根不可用时不能退化成 appRoot——那会把所有用户的目录都当成当前用户的录音目录扫出来。
            //留空目录，[getAllRecords] 会返回空列表且不做有效性清理。
            JL_Log.e(
                TAG, "refreshUserDirectory",
                "root=${appRoot?.absolutePath}, user uuid=$userUUid, clear user dir."
            )
            this.userDir = File("")
            return
        }
        this.userDir = File(appRoot, userUUid)
    }

    /* ---------------------------------------- *
     * 查询
     * ---------------------------------------- */

    /**
     * 获取所有录音记录（按录音时间倒序）
     *
     * 顺带**清理失效记录**：音频文件已经不在的（外部删了目录、下载中途异常中断）直接从库里删掉，
     * 不留「有记录、点进去播不出来」的幽灵。判据是**音频**，不是字幕 —— 字幕要转写成功才有，
     * 未转写的记录本来就该没有字幕。
     *
     * **阻塞读库，调用方应在非主线程**（数据层会兜底到 DB 线程，但调用方要阻塞等结果，
     * 主线程调用就是一次 UI 卡顿）。
     */
    fun getAllRecords(): List<RecordInfo> {
        if (userDir.path.isEmpty()) return emptyList()
        synchronized(consistencyLock) {
            val records = repository.getAll().map { it.toRecordInfo() }
            val (valid, invalid) = records.partition { it.audioFile != null }
            if (invalid.isNotEmpty()) {
                cleanupInvalidRecords(invalid)
            }
            return valid
        }
    }

    /**
     * 删掉音频已失效的记录：库行 + 残留目录
     */
    private fun cleanupInvalidRecords(invalid: List<RecordInfo>) {
        JL_Log.w(
            TAG, "cleanupInvalidRecords",
            "清理 ${invalid.size} 条音频已失效的记录: " +
                    invalid.joinToString { "${it.displayName}(${it.deviceFileName})" }
        )
        for (record in invalid) {
            repository.delete(record.deviceAddress, record.deviceFileName)
            // 目录里可能还留着字幕等残件，一并清掉；目录本来就不在时 deleteRecursively 返回 false，无害
            recordFolderOf(record).deleteRecursively()
        }
    }

    /**
     * 按身份取单条记录
     *
     * **不做有效性清理**（与 [getAllRecords] 不同）：这里是定向取一条，调用方是转写流程，
     * 而转写开工前已经校验过音频存在 —— 在这里删记录只会在转写收尾时凭空抹掉一条正在处理的记录。
     */
    fun getRecord(deviceAddress: String, deviceFileName: String): RecordInfo? =
        repository.get(deviceAddress, deviceFileName)?.toRecordInfo()

    /** 获取待识别的记录 */
    fun getUnprocessedRecords(): List<RecordInfo> =
        getAllRecords().filter { !it.hasTranscription }

    /** 获取已识别的记录 */
    fun getProcessedRecords(): List<RecordInfo> =
        getAllRecords().filter { it.hasTranscription }

    /* ---------------------------------------- *
     * 创建 / 更新 / 删除
     * ---------------------------------------- */

    /**
     * 新建一条录音记录
     *
     * 展示名由本类算（[nextDisplayName]），目录按 `note_{live|call}_{yyyyMMdd-HHmmss}` 建，音频搬进去。
     * 先把音频落盘、再写库 —— 库里的是「文件已就绪」的记录。
     *
     * @param deviceAddress      设备地址（归一化形态：MAC 去冒号，同时用作目录名）
     * @param deviceFileName     设备端文件名（如 `L0IHBAA1.ops`），身份标识
     * @param type               现场录音 / 通话录音（[RecordType]）
     * @param sourceLanguageCode 源语言码，新建时给自动
     * @param audioSourceFile    下载下来的 WAV（同分区会直接改名搬进来）
     */
    fun createRecord(
        deviceAddress: String,
        deviceFileName: String,
        timestamp: Long,
        duration: Long,
        type: RecordType,
        sourceLanguageCode: Int,
        cluster: Int,
        audioSourceFile: File? = null
    ): RecordInfo? {
        if (userDir.path.isEmpty()) {
            //空 userDir 会让 File("", ...) 变成相对路径，在进程工作目录里建目录；
            //更严重的是这条记录随后无法按同一根回读。直接拒绝，由调用方按导入失败处理
            JL_Log.e(TAG, "createRecord", "user dir is empty, refuse to create record.")
            return null
        }
        val folder = recordFolderOf(deviceAddress, type, timestamp)
        if (!folder.exists() && !folder.mkdirs()) {
            JL_Log.e(TAG, "createRecord", "创建录音目录失败: ${folder.absolutePath}")
            return null
        }

        val displayName = nextDisplayName(deviceAddress, type)

        // 落盘音频：源是下载目录下的临时文件（调用方随后会删），同分区优先改名，
        // 改不动（跨分区等）再退回复制 —— 一次复制对几百 MB 的录音是实打实的额外写入
        if (audioSourceFile != null && audioSourceFile.exists()) {
            val target = File(folder, "${RecordFileNameUtil.sanitizeFileName(displayName)}$AUDIO_SUFFIX")
            if (!audioSourceFile.renameTo(target)) {
                try {
                    audioSourceFile.copyTo(target, overwrite = true)
                } catch (e: Exception) {
                    JL_Log.e(TAG, "createRecord", "复制音频失败: ${e.message}")
                }
            }
        }

        val entity = RecordInfoEntity(
            deviceAddress = deviceAddress,
            deviceFileName = deviceFileName,
            displayName = displayName,
            timestamp = timestamp,
            duration = duration,
            type = type.code,
            transcribeResultCode = ErrorCode.ERR_UNKNOWN,
            translateResultCode = ErrorCode.ERR_UNKNOWN,
            sourceLanguageCode = sourceLanguageCode,
            translateEnable = 0,
            targetLanguageCode = -1,
            taskId = UUID.randomUUID().toString().replace("-", ""),
            cluster = cluster,
        )
        if (!repository.insert(entity)) {
            // 库没写进去 = 这条录音在列表里不可见（文件还在磁盘上）。上面已打 e 级日志。
            JL_Log.e(TAG, "createRecord", "写入失败: $displayName, ${folder.absolutePath}")
            // 音频上面已经搬进目录了，不回滚就是一条「盘上有、库里没有」的孤儿：列表永远不显示，
            // 用户在文件管理器里才能看到，重导还会按同一个展示名再写一遍（序号取自库，永远是 -1）。
            // 目录是这条记录独占的，整目录删掉即可。
            if (!folder.deleteRecursively()) {
                JL_Log.w(TAG, "createRecord", "清理失败记录目录失败: ${folder.absolutePath}")
            }
            return null
        }

        JL_Log.i(TAG, "createRecord", "创建录音成功: $displayName <- $deviceFileName")
        notifyRecordInfoListChange()
        return entity.toRecordInfo()
    }

    /**
     * 重命名（改本地文件名 + 改库里的展示名）
     *
     * **目录名不动**（`note_{live|call}_{yyyyMMdd-HHmmss}` 是结构化的，不承载用户称呼），
     * 只改目录里的音频与字幕文件名。任一环节失败都会回滚，不留「音频改了、字幕没改」的半成品。
     *
     * 整段必须与 [getAllRecords] 的有效性清理互斥（见 [consistencyLock]）—— 否则「文件名已改、
     * 库里还是旧名」的中间态会被并发查询误判成记录失效。
     *
     * @return 改名后的记录；名称为空 / 与目录内已有文件重名 / IO 失败返回 null
     */
    fun updateRecordDisplayName(record: RecordInfo, newDisplayName: String): RecordInfo? {
        val name = newDisplayName.trim()
        if (name.isEmpty()) {
            JL_Log.w(TAG, "updateRecordDisplayName", "新的名称不能为空")
            return null
        }
        if (name == record.displayName) return record

        synchronized(consistencyLock) {
            val folder = recordFolderOf(record)
            val newAudio = File(folder, "${RecordFileNameUtil.sanitizeFileName(name)}$AUDIO_SUFFIX")
            val newSubtitle = File(folder, "${RecordFileNameUtil.sanitizeFileName(name)}$SUBTITLE_SUFFIX")
            // 同目录内已有同名文件就拒掉（正常不会发生：一个目录只属于一条录音）
            if (newAudio.exists() || newSubtitle.exists()) {
                JL_Log.w(TAG, "updateRecordDisplayName", "名称已存在: $name")
                return null
            }

            val oldAudio = audioFileOf(record)
            val oldSubtitle = subtitleFileOf(record)
            if (oldAudio.exists() && !oldAudio.renameTo(newAudio)) {
                JL_Log.e(TAG, "updateRecordDisplayName", "音频改名失败: ${oldAudio.name}")
                return null
            }
            if (oldSubtitle.exists() && !oldSubtitle.renameTo(newSubtitle)) {
                JL_Log.e(TAG, "updateRecordDisplayName", "字幕改名失败: ${oldSubtitle.name}")
                // 音频已经改完了，回滚它，别留半改状态
                newAudio.renameTo(oldAudio)
                return null
            }

            if (!repository.updateDisplayName(record.deviceAddress, record.deviceFileName, name)) {
                // 库没改成 → 文件也回滚，否则文件名叫新、列表显示旧
                newAudio.renameTo(oldAudio)
                newSubtitle.renameTo(oldSubtitle)
                return null
            }

            JL_Log.i(TAG, "updateRecordDisplayName", "重命名成功: ${record.displayName} -> $name")
            notifyRecordInfoListChange()
            return record.copy(
                displayName = name,
                audioFile = newAudio.takeIf { it.exists() },
                subtitleFile = newSubtitle.takeIf { it.exists() },
            )
        }
    }

    /**
     * 更新识别状态与语言配置（转写收尾）
     */
    fun updateTranscribeResult(
        deviceAddress: String,
        deviceFileName: String,
        transcribeResultCode: Int,
        sourceLanguageCode: Int,
        targetLanguageCode: Int,
        translateEnable: Int,
        translateResultCode: Int
    ): Boolean {
        val success = repository.updateTranscribeResult(
            deviceAddress, deviceFileName,
            transcribeResultCode, sourceLanguageCode, targetLanguageCode,
            translateEnable, translateResultCode
        )
        if (success) {
            notifyRecordInfoListChange()
        }
        return success
    }

    /**
     * 把记录还原成「没转写过」
     *
     * 用于「未识别到说话人」的收尾：那次 ASR 没产出任何有效字幕，就不该在库里留下转写痕迹 ——
     * 否则记录看着是「未转写」（字幕文件已删），结果码却还是上次的成功码，下次排查会被带偏。
     *
     * 各字段回落到 [createRecord] 的初值：转写/翻译结果码 [ErrorCode.ERR_UNKNOWN]、翻译目标语种
     * `-1`、翻译开关 0。源语言码原样写回 —— 它记的是「上次用的语种」，不参与「有没有转写过」的判定
     * （见 [RecordInfo.transcribeSourceLanguage]）。
     */
    fun resetTranscribeResult(record: RecordInfo): Boolean {
        val success = repository.updateTranscribeResult(
            record.deviceAddress, record.deviceFileName,
            ErrorCode.ERR_UNKNOWN, record.sourceLanguageCode, -1, 0, ErrorCode.ERR_UNKNOWN
        )
        if (success) {
            notifyRecordInfoListChange()
        }
        return success
    }

    /**
     * 删除指定录音记录（先删库行，再删整个录音目录）
     *
     * 顺序是刻意的：库行先没只会在磁盘上留下垃圾目录；反过来则是「有记录、没文件」的幽灵记录。
     */
    fun deleteRecord(record: RecordInfo): Boolean {
        val removed = repository.delete(record.deviceAddress, record.deviceFileName)
        val folderDeleted = recordFolderOf(record).deleteRecursively()
        JL_Log.i(
            TAG, "deleteRecord",
            "row=$removed, folder=$folderDeleted, ${recordFolderOf(record).absolutePath}"
        )
        if (removed) {
            notifyRecordInfoListChange()
        }
        return removed
    }

    /**
     * 异步重命名（供界面调用）
     *
     * 界面的调用点在主线程，且往往紧接着就退出页面 —— 文件改名 + 写库不能挂在页面的生命周期上
     * （退出时会被取消掉一半，留下改了一半的文件），所以走管理器自己的单线程 executor。
     *
     * @param onResult 回调在 **executor 线程**触发，界面自行切主线程；参数为改名后的记录，失败为 null
     */
    fun updateRecordDisplayNameAsync(
        record: RecordInfo,
        newDisplayName: String,
        onResult: ((RecordInfo?) -> Unit)? = null
    ) = executeIo { onResult?.invoke(updateRecordDisplayName(record, newDisplayName)) }

    /**
     * 异步删除（供界面调用），理由同 [updateRecordDisplayNameAsync]
     */
    fun deleteRecordAsync(record: RecordInfo) = executeIo { deleteRecord(record) }

    private fun executeIo(task: () -> Unit) {
        if (ioExecutor.isShutdown) {
            JL_Log.i(TAG, "executeIo", "executor is shutdown.")
            return
        }
        ioExecutor.execute {
            try {
                task()
            } catch (e: Exception) {
                JL_Log.e(TAG, "executeIo", "failed: $e")
            }
        }
    }

    /* ---------------------------------------- *
     * 路径与命名
     * ---------------------------------------- */

    /**
     * 某条录音的目录：`{userUUID}/{deviceAddress}/ai_record/note_{live|call}_{yyyyMMdd-HHmmss}/`
     *
     * 打包 zip 时整个目录就是一条完整记录。
     */
    fun recordFolderOf(record: RecordInfo): File =
        recordFolderOf(record.deviceAddress, record.type, record.timestamp)

    /**
     * 某条录音的音频文件（不管当前存不存在）
     */
    fun audioFileOf(record: RecordInfo): File =
        File(recordFolderOf(record), "${RecordFileNameUtil.sanitizeFileName(record.displayName)}$AUDIO_SUFFIX")

    /**
     * 某条录音的字幕文件（不管当前存不存在）
     *
     * 转写落盘与读取都走它 —— 文件名口径只有这一处。
     */
    fun subtitleFileOf(record: RecordInfo): File =
        File(recordFolderOf(record), "${RecordFileNameUtil.sanitizeFileName(record.displayName)}$SUBTITLE_SUFFIX")

    private fun recordFolderOf(deviceAddress: String, type: RecordType, timestamp: Long): File =
        File(
            deviceRecordDir(deviceAddress),
            "$RECORD_FOLDER_PREFIX${folderTypeOf(type)}_${formatFolderTime(timestamp)}"
        )

    private fun deviceRecordDir(deviceAddress: String): File =
        File(userDir, "$deviceAddress${File.separator}${Constants.DIR_AI_RECORD}")

    /**
     * 目录名里的类型片段
     *
     * 未知类型归到 live —— 与 [nextDisplayName] 的展示名前缀口径一致（非通话即现场录音）。
     */
    private fun folderTypeOf(type: RecordType): String =
        if (type == RecordType.CALL_RECORDING) FOLDER_TYPE_CALL else FOLDER_TYPE_LIVE

    /**
     * 目录名里的时间片段，如 `20261015-154142`
     *
     * 用设备录音时间戳（本地时间语义）。`-1`（文件名解析失败）会格式化成 1969 年，但这是**确定性**的 ——
     * [recordFolderOf] 靠同一份 timestamp 反推路径，落库与读取必然算出同一个目录。
     */
    private fun formatFolderTime(timestamp: Long): String =
        folderTimeFormat.get().format(Date(timestamp))

    /**
     * 计算下一个展示名（现场录音-N / 通话录音-N）
     *
     * 序号按类型**分开管理**，取**本设备已有记录里同类型的最大序号 + 1**。
     *
     * 从库里的展示名反推而不是扫目录：每条录音现在有自己的目录，没有"共享目录"可扫了；
     * 而库是事实来源，比扫盘可靠（残留目录不会被误计入）。
     * 用户改过名的记录不参与计数（前缀不匹配），序号可能回退复用 —— 这是可接受的：
     * 目录已按记录隔离，**展示名重了也不会覆盖任何文件**。
     */
    private fun nextDisplayName(deviceAddress: String, type: RecordType): String {
        val prefix = RecordFileNameUtil.displayPrefixOf(type)
        val maxIndex = repository.getByDevice(deviceAddress)
            .asSequence()
            .filter { it.type == type.code }
            .mapNotNull { RecordFileNameUtil.parseDisplayIndex(it.displayName, prefix) }
            .maxOrNull() ?: 0
        return "$prefix-${maxIndex + 1}"
    }

    /**
     * 索引行 → 领域对象（路径全部由 deviceAddress + 类型 + 时间戳 + 展示名推导，库里不存路径）
     */
    private fun RecordInfoEntity.toRecordInfo(): RecordInfo {
        val recordType = RecordType.fromCode(type)
        val folder = recordFolderOf(deviceAddress, recordType, timestamp)
        val fileName = RecordFileNameUtil.sanitizeFileName(displayName)
        val audioFile = File(folder, "$fileName$AUDIO_SUFFIX")
        val subtitleFile = File(folder, "$fileName$SUBTITLE_SUFFIX")
        return RecordInfo(
            deviceAddress = deviceAddress,
            deviceFileName = deviceFileName,
            timestamp = timestamp,
            displayName = displayName,
            duration = duration,
            type = recordType,
            transcribeResultCode = transcribeResultCode,
            translateResultCode = translateResultCode,
            sourceLanguageCode = sourceLanguageCode,
            translateEnable = translateEnable,
            targetLanguageCode = targetLanguageCode,
            taskId = taskId,
            folder = folder,
            audioFile = audioFile.takeIf { it.exists() },
            subtitleFile = subtitleFile.takeIf { it.exists() },
            cluster = cluster,
        )
    }

    /* ---------------------------------------- *
     * 回调接口
     * ---------------------------------------- */

    interface RecordFileManagerListener {
        fun onRecordInfoListChange()
    }

    /**
     * 添加录音列表变化监听器
     *
     * @param listener 监听器
     */
    fun addRecordFileManagerListener(listener: RecordFileManagerListener) {
        synchronized(lock) {
            if (!listeners.contains(listener)) {
                listeners.add(listener)
            }
        }
    }

    /**
     * 移除录音列表变化监听器
     *
     * @param listener 监听器
     */
    fun removeRecordFileManagerListener(listener: RecordFileManagerListener) {
        synchronized(lock) {
            listeners.remove(listener)
        }
    }

    /**
     * 清除所有监听器
     */
    fun clearRecordFileManagerListeners() {
        synchronized(lock) {
            listeners.clear()
        }
    }

    /**
     * 通知录音列表变化（新增、删除、重命名、转写收尾后调用）
     */
    fun notifyRecordInfoListChange() {
        val copy: List<RecordFileManagerListener>
        synchronized(lock) {
            copy = listeners.toList()
        }
        for (listener in copy) {
            listener.onRecordInfoListChange()
        }
    }
}
