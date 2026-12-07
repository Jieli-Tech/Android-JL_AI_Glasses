package com.jieli.ai.glasses.ui.ai.record

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.jieli.ai.glasses.data.model.ai.TranscriptItem
import com.jieli.ai.glasses.tool.record.bean.SubtitleInfo
import com.jieli.ai.glasses.tool.record.uitl.SubtitleUtil
import com.jieli.ai.glasses.ui.base.BaseViewModel
import com.jieli.bluetooth.utils.JL_Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * AI录音详情 ViewModel
 *
 * @author zhanghuanming
 * @create 2026/8/7 16:32
 * @note 字幕加载、播放状态管理
 */
class AIRecordDetailViewModel : BaseViewModel() {

    companion object {

        /** 说话人颜色映射 */
        private val SPEAKER_COLOR_MAP = mapOf(
            "1" to "#28CE41",
            "2" to "#3D9AFF",
            "3" to "#E07228",
            "4" to "#7B70DA"
        )
        private const val DEFAULT_SPEAKER_COLOR = "#3D9AFF"
    }

    // ── 当前播放的字幕索引 ──
    private val _currentSubtitleIndexMLD = MutableLiveData(-1)
    val currentSubtitleIndexMLD: LiveData<Int> get() = _currentSubtitleIndexMLD

    // ── 字幕列表（已转换为 TranscriptItem） ──
    private val _subtitleListMLD = MutableLiveData<List<TranscriptItem>>()
    val subtitleListMLD: LiveData<List<TranscriptItem>> get() = _subtitleListMLD

    // ── 原始字幕列表（供播放进度同步使用） ──
    private val rawSubtitleList = mutableListOf<SubtitleInfo>()

    /**
     * 加载字幕文件
     */
    fun loadSubtitleFile(subtitleFile: File?) {
        if (subtitleFile == null || !subtitleFile.exists()) {
            JL_Log.w(tag, "loadSubtitleFile", "字幕文件不存在，跳过加载")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val subtitleInfoList = SubtitleUtil.parse(subtitleFile)
            val list = subtitleInfoList.subtitleList
            if (list.isEmpty()) {
                JL_Log.w(tag, "loadSubtitleFile", "字幕列表为空")
                return@launch
            }
            rawSubtitleList.clear()
            rawSubtitleList.addAll(list)

            val transcriptItems = list.map { it.toTranscriptItem() }

            withContext(Dispatchers.Main) {
                _subtitleListMLD.value = transcriptItems
                JL_Log.i(tag, "loadSubtitleFile", "字幕加载完成: ${transcriptItems.size} 条")
            }
        }
    }

    /**
     * 清空字幕列表
     *
     * 用于「未识别到说话人」的收尾：字幕文件已被删掉，页面上若还挂着上一次转写的字幕，用户看到的
     * 就是一份已经不存在的转写内容。
     */
    fun clearSubtitleList() {
        rawSubtitleList.clear()
        _currentSubtitleIndexMLD.value = -1
        _subtitleListMLD.value = emptyList()
    }

    /**
     * 设置当前播放的字幕索引
     */
    fun setCurrentSubtitleIndex(index: Int) {
        _currentSubtitleIndexMLD.value = index
    }

    /**
     * 根据播放进度（毫秒）定位当前字幕
     */
    fun syncToPosition(positionMs: Long) {
        val index =
            rawSubtitleList.indexOfLast { it.startTime <= positionMs && positionMs <= it.endTime }
        if ( index != _currentSubtitleIndexMLD.value) {
            _currentSubtitleIndexMLD.value = index
        }
    }

    // ── 转换 ──

    /**
     * SubtitleInfo → TranscriptItem
     */
    private fun SubtitleInfo.toTranscriptItem(): TranscriptItem {
        return TranscriptItem(
            speakerName = "说话人${personNum}",
            speakerColor = SPEAKER_COLOR_MAP[personNum] ?: DEFAULT_SPEAKER_COLOR,
            originalText = content,
            translatedText = translatedContent ?: ""
        )
    }
}
