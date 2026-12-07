package com.jieli.ai.glasses.ui.widget.dialog

import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.text.Spanned
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import androidx.core.widget.addTextChangedListener
import androidx.fragment.app.FragmentManager
import com.jieli.ai.glasses.databinding.DialogInputTextBinding
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.show
import com.jieli.bluetooth.utils.CommonUtil

/**
 * 输入文本弹窗
 *
 * @ClassName:      InputTextDialog
 * @Description:    居中弹窗，包含标题、输入框（带字数统计/清除按钮）、确定按钮
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/23
 */
class InputTextDialog private constructor(builder: Builder) : CommonDialog(builder) {
    private lateinit var binding: DialogInputTextBinding
    private var isTruncating = false
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        dialog?.requestWindowFeature(Window.FEATURE_NO_TITLE)
        binding = DialogInputTextBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun createView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        DialogInputTextBinding.inflate(inflater, container, false).also {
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

        // 字数统计 & 超限截断
        binding.etContent.addTextChangedListener {
            if (isTruncating) return@addTextChangedListener
            binding.ivClear.apply {
                if (it.isNullOrEmpty()) gone() else show()
            }
            binding.btnConfirm.apply {
                val enable = !it.isNullOrEmpty()
                alpha = if (enable) 1.0f else 0.5f
                isEnabled = enable
                isClickable = enable
            }

            // 如果字节数超过maxLength，从尾部逐字符截断，避免切断中文
            val maxLength = builder.maxLength
            if (maxLength > 0) {
                val text = it?.toString() ?: ""
                if (builder.mode == TruncateMode.CHAR_LENGTH) {
                    // 按字符长度截断
                    if (text.length > maxLength) {
                        isTruncating = true
                        val truncated = text.substring(0, maxLength)
                        binding.etContent.setText(truncated)
                        binding.etContent.setSelection(truncated.length)
                        isTruncating = false
                    }
                } else {
                    // 按字节长度截断（避免切断中文）
                    if (text.toByteArray().size > maxLength) {
                        isTruncating = true
                        var truncated = text
                        while (truncated.toByteArray().size > maxLength && truncated.isNotEmpty()) {
                            truncated = truncated.dropLast(1)
                        }
                        binding.etContent.setText(truncated)
                        binding.etContent.setSelection(truncated.length)
                        isTruncating = false
                    }
                }
            }
            updateCount()
        }

        // 清除按钮
        binding.ivClear.setOnClickListener {
            binding.etContent.text?.clear()
        }

        // 确定
        binding.btnConfirm.setOnClickListener {
            val text = getInputText()
            if (text.isEmpty()) {
                showTips(builder.hint)
                return@setOnClickListener
            }
            builder.onConfirm?.invoke(builder.inputType, text)
            dismiss()
        }

        binding.tvTitle.text = builder.title
        binding.etContent.apply {
            hint = builder.hint
            inputType = builder.inputType
            // 禁止输入非法符号（中文标点、emoji、特殊符号等），仅允许字母/数字/中文/空格/常用符号
            filters = arrayOf(object : InputFilter {
                override fun filter(
                    source: CharSequence?,
                    start: Int,
                    end: Int,
                    dest: Spanned?,
                    dstart: Int,
                    dend: Int
                ): CharSequence? {
                    if (source.isNullOrEmpty()) return null
                    val regex = Regex(ALLOWED_CHARS)
                    return source.toString().replace(regex, "")
                }
            })
            if (builder.prefillText.isNotEmpty()) {
                setText(builder.prefillText)
            }
        }
        updateCount()
    }

    private fun getInputText(): String = binding.etContent.text?.toString() ?: ""

    private fun updateCount() {
        if (builder !is Builder) return
        val maxLength = builder.maxLength
        if (maxLength <= 0) {
            binding.tvCount.gone()
            return
        }
        binding.tvCount.apply {
            show()
            val current: Int = if (builder.mode == TruncateMode.CHAR_LENGTH) {
                getInputText().length
            } else {
                getInputText().toByteArray().size
            }
            text = CommonUtil.formatString("%d/%d", current, maxLength)
        }
    }

    class Builder(
        val title: String,
        val hint: String,
        val prefillText: String,
        val maxLength: Int = 20,
        val inputType: Int = InputType.TYPE_CLASS_TEXT,
        val mode: TruncateMode = TruncateMode.BYTE_LENGTH,
        val onConfirm: ((inputType: Int, String) -> Unit)? = null
    ) : CommonDialog.Builder() {

        init {
            cancelable = true
        }

        override fun build() = InputTextDialog(this)

    }

    companion object {
        private const val TAG = "InputTextDialog"

        /** 允许输入的字符：中文、字母、数字、空格、@ . _ - # + */
        private const val ALLOWED_CHARS = "[^\\u4e00-\\u9fa5a-zA-Z0-9\\s@._\\-#+]"

        /**
         * 截断模式
         */
        enum class TruncateMode {
            /**
             * 按字符长度截断（简单快速）
             * 适用于：UI显示限制、字数统计等
             */
            CHAR_LENGTH,

            /**
             * 按字节长度截断（避免切断中文）
             * 适用于：数据库存储、网络传输等
             */
            BYTE_LENGTH
        }

        fun show(
            fragmentManager: FragmentManager,
            title: String,
            hint: String = "",
            prefillText: String = "",
            maxLength: Int = 20,
            inputType: Int = InputType.TYPE_CLASS_TEXT,
            mode: TruncateMode = TruncateMode.BYTE_LENGTH,
            onConfirm: ((Int, String) -> Unit)? = null
        ) {
            if (fragmentManager.findFragmentByTag(TAG) == null) {
                Builder(title, hint, prefillText, maxLength, inputType, mode, onConfirm)
                    .build().show(fragmentManager, TAG)
            }
        }
    }
}
