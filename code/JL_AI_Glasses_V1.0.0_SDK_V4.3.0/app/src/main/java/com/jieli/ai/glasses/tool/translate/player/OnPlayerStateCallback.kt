package com.jieli.ai.glasses.tool.translate.player

import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.ai.glasses.data.model.translation.TranslationSessionRecord

/**
 * OnPlayerStateCallback
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译记录播放器状态回调
 */
interface OnPlayerStateCallback {
    /** 会话记录变更 */
    fun onSessionRecordChange(record: TranslationSessionRecord)
    /**
     * 播放开始
     */
    fun onStart()
    /** 播放状态变更 */
    fun onStateChange(state: Int)
    /** 播放进度 */
    fun onProgress(progress: Int)
    /** 当前播放记录切换 */
    fun onTranslationRecord(index: Int, record: TranslationRecord)
    /** 播放错误 */
    fun onError(index: Int, type: Int, code: Int, message: String)
    /** 播放结束 */
    fun onStop(result: Int)
}
