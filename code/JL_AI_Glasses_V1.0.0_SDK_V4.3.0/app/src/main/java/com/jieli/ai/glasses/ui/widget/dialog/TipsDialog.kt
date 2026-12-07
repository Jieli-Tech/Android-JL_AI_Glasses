package com.jieli.ai.glasses.ui.widget.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.DialogTipsBinding
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.show


/**
 * @author zqjasonZhong
 * @since 2023/7/3
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 提示对话框
 */
class TipsDialog private constructor(builder: Builder) : CommonDialog(builder) {

    private lateinit var binding: DialogTipsBinding

    class Builder : CommonDialog.Builder() {
        var titleStyle: TextStyle? = null
        var contentStyle: TextStyle? = null

        var cancelBtnStyle: ButtonStyle? = null
        var sureBtnStyle: ButtonStyle? = null

        var data: Any? = null

        init {
            widthRate = 0f
            cancelable = false
        }

        fun title(text: String?): Builder {
            text?.let {
                if (titleStyle == null) {
                    titleStyle = TextStyle(it, isBold = true)
                } else {
                    titleStyle?.text = it
                }
            }
            return this
        }

        fun content(text: String, isBold: Boolean = true, topDrawableRes: Int = 0): Builder {
            if (contentStyle == null) {
                contentStyle = TextStyle(text)
            } else {
                contentStyle!!.text = text
            }
            contentStyle!!.isBold = isBold
            contentStyle!!.topDrawableRes = topDrawableRes
            return this
        }

        fun cancelBtn(
            text: String = "",
            color: Int = 0,
            isBold: Boolean = true,
            listener: OnViewClick? = null
        ): Builder {
            if (cancelBtnStyle == null) {
                cancelBtnStyle = ButtonStyle(text)
            } else {
                cancelBtnStyle?.text = text
            }
            cancelBtnStyle?.let {
                it.color = color
                it.isBold = isBold
                it.onClick = listener
            }
            return this
        }

        fun confirmBtn(
            text: String = "",
            color: Int = 0,
            isBold: Boolean = true,
            listener: OnViewClick? = null
        ): Builder {
            if (sureBtnStyle == null) {
                sureBtnStyle = ButtonStyle(text)
            } else {
                sureBtnStyle?.text = text
            }
            sureBtnStyle?.let {
                it.color = color
                it.isBold = isBold
                it.onClick = listener
            }
            return this
        }

        fun extraData(data: Any?): Builder {
            this.data = data
            return this
        }

        override fun build(): TipsDialog = TipsDialog(this)
        override fun toString(): String {
            return "Builder(titleStyle=$titleStyle, contentStyle=$contentStyle, cancelBtnStyle=$cancelBtnStyle, sureBtnStyle=$sureBtnStyle, data=$data)" +
                    "\n${super.toString()}"
        }


    }

    override fun createView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        DialogTipsBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        refreshUI()
    }

    fun refreshUI() {
        if (builder !is Builder) return
        updateTextStyle(binding.tvTitle, builder.titleStyle, this)
        updateTextStyle(binding.tvContent, builder.contentStyle, this)
        updateButtonStyle(
            binding.btnCancel,
            builder.cancelBtnStyle,
            this,
            getString(R.string.cancel)
        )
        updateButtonStyle(binding.btnSure, builder.sureBtnStyle, this, getString(R.string.confirm))

        if (builder.cancelBtnStyle != null && builder.sureBtnStyle != null) {
            binding.viewLineHorizontal.show()
            binding.viewLine.show()
            binding.btnCancel.show()
            binding.btnSure.show()
        } else if (builder.cancelBtnStyle == null && builder.sureBtnStyle == null) {
            binding.viewLineHorizontal.gone()
            binding.viewLine.gone()
            binding.btnCancel.gone()
            binding.btnSure.gone()
        } else {
            binding.viewLineHorizontal.show()
            binding.viewLine.gone()
            if (builder.cancelBtnStyle != null) {
                binding.btnSure.gone()
                binding.btnCancel.show()
            }
            if (builder.sureBtnStyle != null) {
                binding.btnCancel.gone()
                binding.btnSure.show()
            }
        }
    }
}