package com.jieli.ai.glasses.ui.widget.dialog

import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.DialogAiRecordingGuideBinding

/**
 * AIRecodingGuideDialog
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/23 17:29
 * note: AI录音指导对话框
 */
class AIRecodingGuideDialog private constructor(builder: Builder) : CommonDialog(builder) {

    private lateinit var binding: DialogAiRecordingGuideBinding

    override fun createView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        DialogAiRecordingGuideBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initUI()
    }

    private fun initUI() {
        if (builder !is Builder) return
        binding.btnClose.setOnClickListener {
            dismiss()
        }
        binding.btnStatus.setOnClickListener {
            builder.isNotReminderAgain = !builder.isNotReminderAgain
            updateStatusUI(builder.isNotReminderAgain)
        }
        binding.btnRecord.setOnClickListener {
            val isNotReminderAgain = builder.isNotReminderAgain
            builder.callback.invoke(isNotReminderAgain)
            dismiss()
        }
        updateStatusUI(builder.isNotReminderAgain)
    }

    private fun updateStatusUI(isNotReminderAgain: Boolean) {
        binding.btnStatus.setImageResource(if (isNotReminderAgain) R.drawable.ic_choose_sel else R.drawable.ic_choose_nor)
    }

    class Builder(
        var isNotReminderAgain: Boolean = false,
        val callback: (isNotReminderAgain: Boolean) -> Unit
    ) : CommonDialog.Builder() {

        init {
            widthRate = 1.0f
            cancelable = false
            gravity = Gravity.BOTTOM
        }

        override fun build(): AIRecodingGuideDialog = AIRecodingGuideDialog(this)

    }
}