package com.jieli.ai.glasses.ui.ai.adapter

import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.ai.TranscriptItem

/**
 * 录音转写列表适配器
 *
 * @author zhanghuanming
 * @create 2026/8/7
 */
class AIRecordTranscriptAdapter :
    BaseQuickAdapter<TranscriptItem, QuickViewHolder>() {

    /** 当前播放的字幕索引，-1 表示未播放 */
    private var playIndex: Int = -1

    /** 播放中高亮色 */
    private val playHighlightColor = Color.parseColor("#F89514")

    /** 原文默认色 */
    private val originalDefaultColor = Color.parseColor("#E6000000")

    /** 译文默认色 */
    private val translatedDefaultColor = Color.parseColor("#80000000")

    override fun onBindViewHolder(
        holder: QuickViewHolder,
        position: Int,
        item: TranscriptItem?
    ) {
        if (item == null) return

        // 说话人标签
        holder.setText(R.id.tvSpeaker, item.speakerName)
        holder.setTextColor(R.id.tvSpeaker, Color.parseColor(item.speakerColor))
        holder.getView<View>(R.id.vDot).background?.mutate()?.setTint(
            Color.parseColor(item.speakerColor)
        )

        // 对话内容
        val isPlaying = position == playIndex
        holder.setText(R.id.tvOriginalText, item.originalText)
        holder.setTextColor(
            R.id.tvOriginalText,
            if (isPlaying) playHighlightColor else originalDefaultColor
        )
        holder.getView<TextView>(R.id.tvTranslatedText).visibility =
            if (item.translatedText.isEmpty()) View.GONE else View.VISIBLE
        holder.setText(R.id.tvTranslatedText, item.translatedText)
        holder.setTextColor(
            R.id.tvTranslatedText,
            if (isPlaying) playHighlightColor else translatedDefaultColor
        )
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_ai_record_transcript, parent)

    /** 设置当前播放的字幕索引，-1 表示未播放，触发刷新 */
    fun setPlayIndex(index: Int) {
        if (playIndex != index) {
            playIndex = index
            notifyDataSetChanged()
        }
    }
}
