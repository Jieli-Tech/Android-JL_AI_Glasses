package com.jieli.ai.glasses.data.model.record

/**
 * 录音类型
 *
 * 库里存的是 [code]（见 `RecordInfoEntity.type`），而类型本身来自设备端文件名的首字母
 * （`L` / `C`，见 RecordFileNameUtil.getRecordType）—— 所以这个枚举既要能当类型用，也要能带码往返。
 *
 * **别再往 `RecordFileNameUtil` 里加一份 `TYPE_*` 常量**：类型是领域概念，文件名工具只是它的一个来源。
 */
enum class RecordType(val code: Int) {
    /** 现场录音 */
    LIVE_RECORDING(1),

    /** 通话录音 */
    CALL_RECORDING(2),

    /** 无法识别（文件名不像录音文件）；只为兜底存在，正常导入流程不会产生 */
    UNKNOWN(-1);

    companion object {
        /**
         * 码 → 类型；表外值一律按 [UNKNOWN] 处理
         *
         * 注意这是**有损**的：`fromCode(99)` 得到 [UNKNOWN]，再取 [code] 是 -1 而不是 99。
         * 只用在「读库 → 领域对象」方向，别拿它做透传。
         */
        fun fromCode(code: Int): RecordType = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}
