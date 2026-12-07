package com.jieli.ai.glasses.tool.ai.doubao.translate.model

import com.jieli.ai.glasses.data.model.translation.RoleInfo
import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import kotlin.random.Random

/**
 * TranslateParam
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译参数基类
 */
sealed class TranslateParam(
    val mac: String,
    val roleInfo: RoleInfo,
    val isIdAutoInc: Boolean,
    recordId: Int
) {
    companion object {
        /** 翻译音频流方式 */
        const val WAY_AUDIO_STREAM = 1
        /** 翻译文本方式 */
        const val WAY_TEXT = 2
        /** 同声传译 AST v2.0 音频流方式 */
        const val WAY_AST_AUDIO_STREAM = 3
    }

    var recordId: Int = if (recordId < 0) Random.nextInt(256) else recordId
        private set

    var translationRecord: TranslationRecord? = null
    @Volatile
    private var saveRecordId: Int = -1

    /**
     * 当前记录链的数据库主键
     *
     * 0 表示尚未落库; -1 表示 insert 已提交、主键还没回来; 大于 0 是真实主键。
     * 与 [saveRecordId] 不同: 后者只用来判断「当前 record 是否已保存过一次」,
     * 而合并后 record.id 会换成轮次 id, 无法再定位数据库行。合并链一旦落过库,
     * 后续合并结果必须按这里的主键 update 原行, 否则会插入一条内容重叠的新记录。
     */
    @Volatile
    var savedRecordId: Int = 0
        private set

    /**
     * insert 在途期间记录又被合并过
     *
     * 主键回来后要补一次 update, 否则合并后的内容只留在内存里, 库里仍是半截记录。
     */
    @Volatile
    private var savedRecordDirty: Boolean = false

    abstract val translationWay: Int

    fun getNextRecordId(): Int {
        var id = recordId
        if (isIdAutoInc) {
            id = (id + 1) % 65536
            recordId = id
        }
        return id
    }

    fun setSaveRecordId(id: Int) {
        saveRecordId = id
    }

    fun setSavedRecordId(id: Int) {
        savedRecordId = id
    }

    fun markSavedRecordDirty() {
        savedRecordDirty = true
    }

    fun consumeSavedRecordDirty(): Boolean {
        val dirty = savedRecordDirty
        savedRecordDirty = false
        return dirty
    }

    fun isSaveRecord(): Boolean {
        val record = translationRecord ?: return false
        return record.id == saveRecordId
    }

    override fun toString(): String {
        return "TranslationParam{" +
                "mac='$mac'" +
                ", roleInfo=$roleInfo" +
                ", translationWay=$translationWay" +
                ", isIdAutoInc=$isIdAutoInc" +
                ", recordId=$recordId" +
                ",\n translationRecord=$translationRecord" +
                ", saveRecordId=$saveRecordId" +
                '}'
    }
}
