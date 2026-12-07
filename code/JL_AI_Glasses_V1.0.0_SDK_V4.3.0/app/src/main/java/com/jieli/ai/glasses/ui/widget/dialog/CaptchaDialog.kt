package com.jieli.ai.glasses.ui.widget.dialog

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Base64
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.DialogCaptchaBinding
import com.jieli.ai.glasses.tool.http.model.ImageVerificationInfo

/**
 * CaptchaDialog
 * @author zqjasonZhong
 * @since 2026/7/14
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 图形验证码弹窗，用于发送短信验证码前的人机验证
 */
class CaptchaDialog private constructor(builder: Builder) : CommonDialog(builder) {

    private lateinit var binding: DialogCaptchaBinding

    class Builder : CommonDialog.Builder() {

        /** 图形验证码信息（含 base64 图片和 key） */
        var captchaInfo: ImageVerificationInfo? = null

        /** 确认回调，返回用户输入的验证码字符串 */
        var onConfirm: ((String) -> Unit)? = null

        var onCancel: (() -> Unit)? = null

        /** 刷新回调，用于重新获取验证码 */
        var onRefresh: (() -> Unit)? = null

        init {
            widthRate = 0.85f
            cancelable = true
        }

        fun captchaInfo(info: ImageVerificationInfo?): Builder {
            this.captchaInfo = info
            return this
        }

        fun onConfirm(listener: ((String) -> Unit)?): Builder {
            this.onConfirm = listener
            return this
        }

        fun onRefresh(listener: (() -> Unit)?): Builder {
            this.onRefresh = listener
            return this
        }
        fun onCancel(listener: (() -> Unit)?): Builder {
            this.onCancel = listener
            return this
        }
        override fun build(): CaptchaDialog = CaptchaDialog(this)
    }

    override fun createView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        DialogCaptchaBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initUI()
    }

    private fun initUI() {
        val b = builder as? Builder ?: return

        // 显示图形验证码图片
        displayCaptchaImage(b.captchaInfo?.image)

        // 确认按钮
        binding.btnConfirm.setOnClickListener {
            val input = binding.etInputCode.text.toString().trim()
            if (input.isEmpty()) {
                showTips(getString(R.string.input_image_code_hint))
                return@setOnClickListener
            }
            b.onConfirm?.invoke(input)
        }

        // 刷新按钮
        binding.tvRefreshCode.setOnClickListener {
            b.onRefresh?.invoke()
        }

        binding.btnCancel.setOnClickListener {
            b.onCancel?.invoke()
        }

        // 点击验证码图片也刷新
        binding.ivImageVerificationCode.setOnClickListener {
            b.onRefresh?.invoke()
        }
    }

    /**
     * 更新验证码图片（外部调用，用于刷新后更新图片）
     */
    fun updateCaptchaImage(imageBase64: String?) {
        displayCaptchaImage(imageBase64)
    }

    /**
     * 将 base64 字符串解码为 Bitmap 并显示在 ImageView 上。
     * 自动处理 "data:image/...;base64," 前缀。
     */
    private fun displayCaptchaImage(imageBase64: String?) {
        if (imageBase64.isNullOrEmpty()) return

        val bitmap = decodeBase64Image(imageBase64)
        if (bitmap != null) {
            binding.ivImageVerificationCode.setImageBitmap(bitmap)
        }
    }

    /**
     * 解码 base64 图片字符串为 Bitmap。
     * 支持带或不带 "data:image/png;base64," 前缀的字符串。
     */
    private fun decodeBase64Image(base64Str: String): Bitmap? {
        return try {
            // 处理可能的 data URI 前缀
            val pureBase64 = if (base64Str.contains(",")) {
                base64Str.substringAfterLast(",")
            } else {
                base64Str
            }
            val decodedBytes = Base64.decode(pureBase64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(decodedBytes, 0, decodedBytes.size)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        // 释放 ImageView 中的 Bitmap，避免内存泄漏
        binding.ivImageVerificationCode.setImageBitmap(null)
    }
}
