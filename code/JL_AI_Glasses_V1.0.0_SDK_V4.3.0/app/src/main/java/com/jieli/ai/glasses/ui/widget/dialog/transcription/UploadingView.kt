package com.jieli.ai.glasses.ui.widget.dialog.transcription

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import androidx.constraintlayout.widget.ConstraintLayout
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.ViewAiRecordUploadingBinding

/**
 * 转写弹窗 · 页面3：提交后的上传/识别中状态
 *
 * 这一页没有状态可改，只有两种文案口径（见 [render]）和一个取消出口。
 *
 * @author zhongzhuocheng
 * @create 2026/10/15
 */
class UploadingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ConstraintLayout(context, attrs, defStyleAttr) {

    private val binding = ViewAiRecordUploadingBinding.inflate(
        LayoutInflater.from(context), this
    )

    /** 取消这次转写（右上角「×」与底部「取消」是同一个语义） */
    var onCancelClick: (() -> Unit)? = null

    init {
        binding.btnClose.setOnClickListener { onCancelClick?.invoke() }
        binding.btnCancelUpload.setOnClickListener { onCancelClick?.invoke() }
    }

    /**
     * 按传输模式换文案
     *
     * 流式是边传边识别（出字快、吃网络），整包上传是传完再识别，两者的耗时预期不同 ——
     * 提示语不跟着变，用户会按另一种模式的时长去等。
     */
    fun render(streaming: Boolean) {
        if (!streaming) return
        binding.tvTitle.text = context.getString(R.string.streaming_transcribe_title)
        binding.tvUploadingTips.text = context.getString(R.string.streaming_transcribe_tips)
        binding.tvUploadingEstimate.text = context.getString(R.string.streaming_transcribe_estimate)
    }
}
