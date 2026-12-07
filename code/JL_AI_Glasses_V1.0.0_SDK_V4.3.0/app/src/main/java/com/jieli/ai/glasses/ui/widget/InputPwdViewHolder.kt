package com.jieli.ai.glasses.ui.widget

import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.text.method.HideReturnsTransformationMethod
import android.text.method.PasswordTransformationMethod
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.ViewInputPasswordBinding

/**
 * InputPwdViewHolder
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/6 11:38
 * note: 输入密码框业务实现
 */
class InputPwdViewHolder(
    private val binding: ViewInputPasswordBinding,
    private val hint: String,
    private var isShowPassword: Boolean = false,
    private val callback: ((isValid: Boolean, password: String) -> Unit)? = null
) {

    /**
     * 密码长度超出上限时的回调
     */
    private var onOverLength: (() -> Unit)? = null

    companion object {

        /**
         * 密码长度上限
         */
        const val MAX_PASSWORD_LENGTH = 12

        /**
         * 密码长度下限
         */
        const val MIN_PASSWORD_LENGTH = 6

        fun isValidPassword(password: String): Boolean {
            if (password.length !in MIN_PASSWORD_LENGTH..MAX_PASSWORD_LENGTH) return false
            return password.matches(Regex("^(?=.*\\d)(?=.*[A-Za-z]).*$"))
        }
    }

    init {
        binding.etInputPassword.hint = hint
        binding.btnPwdState.setOnClickListener {
            showPassword(!isShowPassword)
        }
        binding.etInputPassword.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val password = getPassword()
                callback?.invoke(isValidPassword(password), password)
            }

            override fun beforeTextChanged(
                s: CharSequence?,
                start: Int,
                count: Int,
                after: Int
            ) {

            }

            override fun onTextChanged(
                s: CharSequence?,
                start: Int,
                before: Int,
                count: Int
            ) {

            }
        })
        setupMaxLengthTip()
        updatePasswordUI(isShowPassword)
    }

    /**
     * 注册「密码超出长度上限」的监听。
     *
     * 布局里的 android:maxLength 会把超出的输入直接丢弃且不给任何反馈，
     * 这里在过滤器链最前面插入一个过滤器来感知该行为，由调用方决定如何提示。
     */
    fun setOnOverLengthListener(listener: (() -> Unit)?) {
        onOverLength = listener
    }

    /**
     * 安装长度上限感知过滤器。
     *
     * 过滤器按数组顺序生效，必须插到最前面，才能拿到「截断前」的原始输入；
     * 自身返回 null 不改变内容，真正的截断仍由布局的 android:maxLength 负责。
     */
    private fun setupMaxLengthTip() {
        val overLengthFilter = InputFilter { _, start, end, dest, dstart, dend ->
            val resultLength = dest.length - (dend - dstart) + (end - start)
            if (resultLength > MAX_PASSWORD_LENGTH) {
                onOverLength?.invoke()
            }
            null
        }
        binding.etInputPassword.filters =
            arrayOf<InputFilter>(overLengthFilter) + binding.etInputPassword.filters
    }

    fun isShowPassword(): Boolean = isShowPassword

    fun isValidPassword(): Boolean = isValidPassword(getPassword())

    fun getPassword(): String = binding.etInputPassword.text.toString()
    fun showPassword(isShowPwd: Boolean): InputPwdViewHolder {
        isShowPassword = isShowPwd
        updatePasswordUI(isShowPassword)
        return this
    }

    private fun updatePasswordUI(isShowPwd: Boolean) {
        binding.btnPwdState.setImageResource(
            if (isShowPwd) R.drawable.ic_show_pwd_gray
            else R.drawable.ic_hide_pwd_gray
        )
        binding.etInputPassword.let {
            it.transformationMethod = if (isShowPwd) HideReturnsTransformationMethod.getInstance()
            else PasswordTransformationMethod.getInstance()
            it.setSelection(it.text.length)
        }
    }

}