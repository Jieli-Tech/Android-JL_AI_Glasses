package com.jieli.ai.glasses.ui.widget.dialog.transcription

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.ViewAiRecordTranscribeFormBinding
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.show

/**
 * 转写弹窗 · 页面1：源语种 + 翻译开关 + 目标语种入口 + 提交
 *
 * 只做两件事：把 [render] 进来的状态画成界面、把用户操作原样报给弹窗。**自己不存状态** ——
 * 源语种/目标语种/翻译开关是三页共用的（页面2 的目标语种列表要按源语种过滤、选完要回显回这一页），
 * 状态归弹窗持有，页与页之间就不用互相传值。
 *
 * @author zhongzhuocheng
 * @create 2026/10/15
 */
class TranscribeFormView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ConstraintLayout(context, attrs, defStyleAttr) {

    private val binding = ViewAiRecordTranscribeFormBinding.inflate(
        LayoutInflater.from(context), this
    )

    /** 源语种药丸，索引与 [SOURCE_LANGUAGES] 一一对应 */
    private val sourcePills = mutableListOf<TextView>()

    /**
     * 正在按状态回写开关
     *
     * [com.kyleduo.switchbutton.SwitchButton] 的 setChecked 会触发 onCheckedChanged，不挡一下的话
     * 「弹窗改状态 → 回写开关 → 又当成用户操作报回去」会绕一圈（值相同才收敛，靠它兜底不如显式挡）。
     */
    private var isWritingSwitch = false

    /** 关闭 */
    var onCloseClick: (() -> Unit)? = null

    /** 选了源语种：目标语种列表是按源语种过滤的，调用方要据此重挑一个 */
    var onSourceLanguageClick: ((code: String) -> Unit)? = null

    /** 翻译开关变化（只有用户操作会触发，见 [isWritingSwitch]） */
    var onTranslateSwitchChange: ((enabled: Boolean) -> Unit)? = null

    /** 点「目标语言」那一行：进目标语种页 */
    var onTargetLanguageClick: (() -> Unit)? = null

    /** 提交 */
    var onSubmit: (() -> Unit)? = null

    init {
        setupLanguagePills()
        binding.swTranslate.setOnCheckedChangeListener { _, isChecked ->
            if (!isWritingSwitch) onTranslateSwitchChange?.invoke(isChecked)
        }
        binding.btnClose.setOnClickListener { onCloseClick?.invoke() }
        binding.llTargetLanguage.setOnClickListener { onTargetLanguageClick?.invoke() }
        binding.btnSubmit.setOnClickListener { onSubmit?.invoke() }
    }

    /**
     * 按当前状态重画
     *
     * 三个入参就是这一页要展示的全部事实，画完与入参一一对应；页面自己不存它们。
     */
    fun render(sourceLanguage: String, targetLanguage: String, translateEnabled: Boolean) {
        renderSourcePills(sourceLanguage)
        isWritingSwitch = true
        binding.swTranslate.isChecked = translateEnabled
        isWritingSwitch = false
        if (translateEnabled) binding.llTargetLanguage.show() else binding.llTargetLanguage.gone()
        //箭头是符号不是文案，不走 strings.xml（与改造前一致）
        binding.tvTargetLanguageDisplay.text =
            context.getString(sourceLanguageNameResId(sourceLanguage)) +
                    " → " + context.getString(targetLanguageNameResId(targetLanguage))
        binding.btnSubmit.text = context.getString(
            if (translateEnabled) R.string.submit_transcribe_and_translate
            else R.string.submit_transcribe
        )
    }

    /**
     * 6 个源语种药丸：前 3 个第 1 行、后 3 个第 2 行
     *
     * 只建一次：语言表是静态的，选中态靠 [renderSourcePills] 换底色，不重建视图。
     */
    private fun setupLanguagePills() {
        SOURCE_LANGUAGES.forEachIndexed { index, lang ->
            val pill = TextView(context).apply {
                text = context.getString(lang.nameResId)
                textSize = 15f
                gravity = Gravity.CENTER
                background = ContextCompat.getDrawable(context, R.drawable.bg_language_pill)
                setOnClickListener { onSourceLanguageClick?.invoke(lang.language) }
            }
            sourcePills.add(pill)
            val row = if (index < 3) binding.llLanguageRow1 else binding.llLanguageRow2
            row.addView(pill, pillLayoutParams(index % 3 != 2))
        }
    }

    private fun renderSourcePills(sourceLanguage: String) {
        sourcePills.forEachIndexed { index, pill ->
            val isSelected = SOURCE_LANGUAGES[index].language == sourceLanguage
            //mutate：药丸共用同一个 drawable 实例，不 mutate 会连背景一起染
            pill.background?.mutate()?.setTint(
                ContextCompat.getColor(
                    context, if (isSelected) R.color.blue_3D9AFF else R.color.gray_F3F4F6
                )
            )
            pill.setTextColor(
                ContextCompat.getColor(
                    context, if (isSelected) R.color.white_E6FFFFFF else R.color.black_E6000000
                )
            )
        }
    }

    /** 药丸的 LayoutParams：等宽平分父容器（weight=1），非行末时加右边距 */
    private fun pillLayoutParams(withMarginEnd: Boolean): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, dp(38), 1f).also {
            if (withMarginEnd) it.marginEnd = dp(9)
        }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()
}
