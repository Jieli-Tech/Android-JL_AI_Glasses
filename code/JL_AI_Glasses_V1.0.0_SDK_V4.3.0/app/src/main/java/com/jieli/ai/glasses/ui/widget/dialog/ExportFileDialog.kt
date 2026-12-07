package com.jieli.ai.glasses.ui.widget.dialog

import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.jieli.ai.glasses.databinding.DialogExportFileBinding

/**
 *
 * @ClassName:      ExportFileDialog
 * @Description:     导出文件弹窗
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/8/17 9:32
 */
class ExportFileDialog private constructor(builder: Builder) : CommonDialog(builder) {

    /** 导出类型 */
    enum class ExportType {
        /** 音频文件 */
        AUDIO,

        /** 文档 */
        DOCUMENT,

        /** 音频文件和文档（zip） */
        ZIP
    }

    private lateinit var binding: DialogExportFileBinding

    override fun createView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        DialogExportFileBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = builder as Builder

        binding.btnClose.setOnClickListener {
            b.cancel?.invoke()
            dismissAllowingStateLoss()
        }

        bindExportOption(binding.llExportAudio, ExportType.AUDIO, b)
        bindExportOption(binding.llExportDocument, ExportType.DOCUMENT, b)
        bindExportOption(binding.llExportZip, ExportType.ZIP, b)
    }

    /**
     * 绑定一个导出选项：调用方没给的类型直接隐藏，不留可点但导不出东西的入口
     */
    private fun bindExportOption(itemView: View, type: ExportType, builder: Builder) {
        itemView.visibility = if (builder.exportTypes.contains(type)) View.VISIBLE else View.GONE
        itemView.setOnClickListener {
            builder.onExport?.invoke(type)
            dismissAllowingStateLoss()
        }
    }

    // ═══════════════════════════════════════
    // Builder
    // ═══════════════════════════════════════
    class Builder(
        /**
         * 本次可导出的类型，不在集合里的选项不显示。
         * 刻意不给默认值：录音没有文档时把「文档」「音频+文档」摆出来，用户点下去只会拿到
         * 空文档或只含音频的 zip，调用方必须按文件实际情况算一遍。
         */
        val exportTypes: Set<ExportType>,
        val onExport: ((ExportType) -> Unit)? = null,
        val cancel: (() -> Unit)? = null
    ) : CommonDialog.Builder() {
        init {
            cancelable = true
            widthRate = 1.0f
            gravity = Gravity.BOTTOM
        }

        override fun build(): ExportFileDialog = ExportFileDialog(this)
    }
}
