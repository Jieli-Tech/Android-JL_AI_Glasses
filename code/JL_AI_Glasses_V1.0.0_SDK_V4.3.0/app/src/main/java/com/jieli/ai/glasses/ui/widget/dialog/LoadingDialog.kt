package com.jieli.ai.glasses.ui.widget.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.jieli.ai.glasses.databinding.DialogLoadingBinding

/**
 * @author zqjasonZhong
 * @since 2023/7/4
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 等待框
 */
class LoadingDialog private constructor(builder: Builder) : CommonDialog(builder) {
    private lateinit var binding: DialogLoadingBinding

    class Builder : CommonDialog.Builder() {
        var loadingColor: Int = 0
        var textStyle: TextStyle? = null

        fun text(text: String?): Builder {
            text?.let {
                if (textStyle == null) {
                    textStyle = TextStyle(it)
                } else {
                    textStyle?.text = it
                }
            }
            return this
        }

        init {
            widthRate = 0f
            cancelable = false
        }

        override fun build(): LoadingDialog = LoadingDialog(this)
    }

    override fun createView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        DialogLoadingBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        updateUI()
    }

    fun updateUI() {
        if (!isAdded || isDetached) return
        if (builder !is Builder) return
        if (builder.loadingColor != 0) {
            binding.aivLoading.setIndicatorColor(builder.loadingColor)
        }
        binding.aivLoading.show()
        updateTextStyle(binding.tvText, builder.textStyle, this@LoadingDialog)
    }
}