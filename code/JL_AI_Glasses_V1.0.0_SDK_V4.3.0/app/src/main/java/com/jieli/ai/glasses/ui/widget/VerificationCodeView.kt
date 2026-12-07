package com.jieli.ai.glasses.ui.widget

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.AttributeSet
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.content.withStyledAttributes
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.util.ViewUtil

/**
 * VerificationCodeView
 *
 * 高性能验证码/短信码输入控件，支持：
 * - 自定义位数、字号、颜色、背景
 * - 密码掩码模式（显示 ● 而非明文）
 * - 粘贴多位验证码（长按输入法粘贴或剪贴板粘贴）
 * - 自动跳转、退格回退
 * - 程序化设置/清空验证码
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/30 10:01
 * update: 2026/7/6 — comprehensive refactor
 */
@SuppressLint("UseCompatLoadingForDrawables")
class VerificationCodeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    companion object {
        const val DEFAULT_CODE_LENGTH = 6
        const val DEFAULT_TEXT_SIZE_DP = 20

        private const val TAG = "VerificationCodeView"
    }


    /** 输入框位数 */
    private var codeLength: Int = DEFAULT_CODE_LENGTH

    /** 密码掩码模式：true 时显示 ●，不显示明文 */
    var passwordMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                for (et in codeEditTexts) {
                    et.filters = arrayOf(InputFilter.LengthFilter(1))
                    et.inputType = if (value) {
                        InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                    } else {
                        InputType.TYPE_CLASS_NUMBER
                    }
                }
            }
        }


    private val codeEditTexts = mutableListOf<EditText>()
    private var onCodeInputListener: ((isFull: Boolean, code: String) -> Unit)? = null
    private val textWatcher = CodeTextWatcher()
    private var isHandlingChange = false

    private var codeBackground: Drawable? = null
    private var selectedBackground: Drawable? = null

    init {
        orientation = HORIZONTAL
        // 确保子 EditText 可以获得焦点，不被父布局拦截
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        context.withStyledAttributes(attrs, R.styleable.VerificationCodeView) {
            codeLength = getInt(R.styleable.VerificationCodeView_codeLength, DEFAULT_CODE_LENGTH)
            val codeTextSize = getDimensionPixelSize(
                R.styleable.VerificationCodeView_codeTextSize,
                ViewUtil.dp2px(context, DEFAULT_TEXT_SIZE_DP)
            )
            val codeTextColor = getColor(
                R.styleable.VerificationCodeView_codeTextColor,
                ContextCompat.getColor(context, R.color.text_color)
            )
            codeBackground =
                getDrawable(R.styleable.VerificationCodeView_codeBackground)
                    ?: context.getDrawable(R.drawable.bg_c6_white_shape)
            selectedBackground =
                getDrawable(R.styleable.VerificationCodeView_codeSelectedBackground)
                    ?: context.getDrawable(R.drawable.bg_c6_white_l1_blue_shape)
            passwordMode = getBoolean(
                R.styleable.VerificationCodeView_passwordMode,
                false
            )

            buildViews(codeTextSize, codeTextColor, codeBackground, selectedBackground)
        }
    }

    private fun buildViews(
        codeTextSize: Int,
        codeTextColor: Int,
        codeBackground: Drawable?,
        selectedBackground: Drawable?
    ) {
        if (codeLength <= 0) return
        removeAllViews()
        codeEditTexts.clear()


        for (i in 0 until codeLength) {

            val et = createEditText(
                index = i,
                textSize = codeTextSize,
                textColor = codeTextColor,
                background = codeBackground
            )
            addView(et)
            codeEditTexts.add(et)
        }

        // 首次加载自动聚焦第一个
        if (codeEditTexts.isNotEmpty()) {
            codeEditTexts[0].let {
                selectedBackground?.let { drawable ->
                    it.background = drawable
                }
                it.requestFocus()
            }
        }
    }

    private fun createEditText(
        index: Int,
        textSize: Int,
        textColor: Int,
        background: Drawable?
    ): EditText {
        return EditText(context).apply {
            val lp = LayoutParams(
                0,
                LayoutParams.MATCH_PARENT,
                1f
            ).apply {
                rightMargin = ViewUtil.dp2px(context, 8)
            }
            layoutParams = lp

            gravity = Gravity.CENTER
            setTextColor(textColor)
            setTextSize(textSize / resources.displayMetrics.scaledDensity)
            setTypeface(Typeface.DEFAULT_BOLD)
            background?.let { this.background = it }

            val dp20 = ViewUtil.dp2px(context, 0)
            val dp10 = ViewUtil.dp2px(context, 10)
            setPadding(dp10, dp10, dp10, dp10)

            addOnAttachStateChangeListener(object : OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    if (index == 0) {
                        v.requestFocus()
                    }
                    v.onFocusChangeListener = OnFocusChangeListener { v, hasFocus ->
                        if (hasFocus) {
                            selectedBackground?.let { drawable ->
                                v.background = drawable
                            }
                        } else {
                            codeBackground?.let { drawable ->
                                v.background = drawable
                            }
                        }
                    }
                }

                override fun onViewDetachedFromWindow(v: View) {

                }

            })

            isCursorVisible = false

            // 限制每格最多 1 个字符
            filters = arrayOf(InputFilter.LengthFilter(1))
            inputType = if (passwordMode) {
                InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            } else {
                InputType.TYPE_CLASS_NUMBER
            }

            // 拦截退格键：如果当前为空且非首位，回退到前一个
            setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_DEL && event.action == KeyEvent.ACTION_UP) {
                    handleBackspace(index)
                }
                false
            }

            // 注册全局 TextWatcher（单例，避免每次创建匿名类）
            addTextChangedListener(textWatcher)
        }
    }

    // ── Backspace handling ──────────────────────────────────

    /**
     * 处理退格逻辑：
     * - 当前框有文字 → 清空当前
     * - 当前框无文字且非首位 → 清空前一位并跳转焦点
     */
    private fun handleBackspace(currentIndex: Int) {
        val et = codeEditTexts[currentIndex]
        if (et.text.isNotEmpty()) {
            // 当前框有内容，清空当前
            isHandlingChange = true
            try {
                et.setText("")
            } finally {
                isHandlingChange = false
            }
            updateCode()
        } else if (currentIndex > 0) {
            // 当前框为空，回退到前一个
            val prev = codeEditTexts[currentIndex - 1]
            isHandlingChange = true
            try {
                codeBackground?.let {
                    et.background = it
                }
                prev.setText("")
                selectedBackground?.let {
                    prev.background = it
                }
                prev.requestFocus()
            } finally {
                isHandlingChange = false
            }
            updateCode()
        }
    }

    private inner class CodeTextWatcher : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

        override fun afterTextChanged(s: Editable?) {
            // 重入保护：setText 触发的回调直接跳过
            if (isHandlingChange) return

            val editable = s ?: return
            val text = editable.toString()

            if (text.isEmpty()) return

            // 单字符输入：定位到当前框
            val currentIndex = getCurrentIndex(editable)
            if (currentIndex == -1) return

            isHandlingChange = true
            try {
                codeEditTexts[currentIndex].setText(text)

                // 自动跳到下一个
                if (currentIndex < codeLength - 1) {
                    val nextEt = codeEditTexts[currentIndex + 1]
                    nextEt.setText("")
                    selectedBackground?.let {
                        nextEt.background = it
                    }
                    nextEt.requestFocus()
                }

                updateCode()
            } finally {
                isHandlingChange = false
            }
        }
    }

    /**
     * 处理粘贴的多位验证码。
     * 从第一个非空框或第一个框开始填充。
     */
    private fun pasteCode(pasted: String) {
        // 提取纯数字
        val digits = pasted.replace(Regex("[^0-9]"), "")
        if (digits.isEmpty()) return

        // 找到起始索引：优先从第一个空框开始
        var startIndex = 0
        for ((i, et) in codeEditTexts.withIndex()) {
            if (et.text.isEmpty()) {
                startIndex = i
                break
            }
        }

        var pos = startIndex
        for (ch in digits) {
            if (pos >= codeLength) break
            codeEditTexts[pos].setText(ch.toString())
            pos++
        }

        // 聚焦最后一个被填充的框，或下一个空框
        val focusIndex = (pos - 1).coerceIn(0, codeLength - 1)
        codeEditTexts[focusIndex].requestFocus()

        updateCode()
    }

    /**
     * 查找 Editable 所属的 EditText 在列表中的索引。
     */
    private fun getCurrentIndex(editable: Editable): Int {
        for ((i, et) in codeEditTexts.withIndex()) {
            if (et.text == editable) return i
        }
        return -1
    }


    fun setOnCodeInputListener(listener: ((isFull: Boolean, code: String) -> Unit)?) {
        onCodeInputListener = listener
    }

    /**
     * 获取已输入的完整验证码（忽略空白格）。
     */
    fun getFullCode(): String {
        return codeEditTexts.joinToString("") {
            it.text.toString().trim()
        }.replace(Regex("\\s+"), "")
    }

    /**
     * 程序化设置验证码（逐位填充）。
     */
    fun setCode(code: String) {
        clear()
        val digits = code.replace(Regex("[^0-9]"), "")
        for (i in digits.indices) {
            if (i < codeLength) {
                codeEditTexts[i].let {
                    selectedBackground?.let { drawable ->
                        it.background = drawable
                    }
                    it.setText(digits[i].toString())
                }
            }
        }
        updateCode()
    }

    /** 删除最后一位有内容的输入框 */
    fun deleteLast() {
        for (i in codeLength - 1 downTo 0) {
            val et = codeEditTexts[i]
            if (et.text.isNotEmpty()) {
                et.setText("")
                et.requestFocus()
                updateCode()
                return
            } else {
                if (codeBackground != null && et.background != codeBackground) {
                    et.background = codeBackground
                }
            }
        }
    }

    /** 清空所有输入框，聚焦第一个 */
    fun clear() {
        codeEditTexts.forEach {
            it.setText("")
            codeBackground?.let { drawable ->
                it.background = drawable
            }
        }
        if (codeEditTexts.isNotEmpty()) {
            codeEditTexts[0].requestFocus()
        }
        updateCode()
    }

    /** 重置为初始空状态 */
    fun reset() {
        clear()
    }


    private fun updateCode() {
        val code = getFullCode()
        val isFull = code.length == codeLength
        onCodeInputListener?.invoke(isFull, code)
    }
}
