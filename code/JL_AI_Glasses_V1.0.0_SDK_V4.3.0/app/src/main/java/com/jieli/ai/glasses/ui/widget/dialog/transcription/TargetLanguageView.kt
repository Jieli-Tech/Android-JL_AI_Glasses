package com.jieli.ai.glasses.ui.widget.dialog.transcription

import android.content.Context
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.ViewAiRecordTranslateTargetBinding

/**
 * 转写弹窗 · 页面2：翻译目标语种选择
 *
 * 列表项是「源语种 → 目标语种」，**源语种由调用方传进来**：列表本身要排除源语种（翻成同一门语言
 * 没有意义），而源语种是页面1 选的，这一页不持有它。
 *
 * @author zhongzhuocheng
 * @create 2026/10/15
 */
class TargetLanguageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ConstraintLayout(context, attrs, defStyleAttr) {

    private val binding = ViewAiRecordTranslateTargetBinding.inflate(
        LayoutInflater.from(context), this
    )

    /** 语种 code → 列表项：选中态只改这几项的样式，不重建列表 */
    private val optionViews = mutableMapOf<String, TextView>()

    /** 返回（与「确定」同义：回页面1） */
    var onBackClick: (() -> Unit)? = null

    /** 确定 */
    var onConfirmClick: (() -> Unit)? = null

    /** 选了某个目标语种 */
    var onTargetLanguageClick: ((code: String) -> Unit)? = null

    init {
        binding.btnBack.setOnClickListener { onBackClick?.invoke() }
        binding.btnConfirm.setOnClickListener { onConfirmClick?.invoke() }
    }

    /**
     * 按源语种重建列表并画出选中态
     *
     * 每次都整表重建：列表内容（源语种之外的全部目标语种）随源语种变，而一屏最多 7 项，
     * 重建比维护 diff 划算。
     */
    fun render(sourceLanguage: String, targetLanguage: String) {
        val sourceName = context.getString(sourceLanguageNameResId(sourceLanguage))
        binding.llTargetLanguageOptions.removeAllViews()
        optionViews.clear()
        TARGET_LANGUAGES
            .filter { it.language != sourceLanguage }
            .forEach { lang ->
                val item = TextView(context).apply {
                    text = "$sourceName → ${context.getString(lang.nameResId)}"
                    textSize = 15f
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, dp(34))
                    setOnClickListener { onTargetLanguageClick?.invoke(lang.language) }
                }
                optionViews[lang.language] = item
                binding.llTargetLanguageOptions.addView(item)
            }
        renderSelection(targetLanguage)
    }

    private fun renderSelection(targetLanguage: String) {
        optionViews.forEach { (code, item) ->
            val isSelected = code == targetLanguage
            item.setTextColor(
                ContextCompat.getColor(
                    context, if (isSelected) R.color.blue_3D9AFF else R.color.black_E6000000
                )
            )
            item.setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
            item.setCompoundDrawablesRelativeWithIntrinsicBounds(
                0, 0, if (isSelected) R.drawable.ic_check_blue else 0, 0
            )
        }
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()
}
