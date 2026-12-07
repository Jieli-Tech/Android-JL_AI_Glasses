package com.jieli.ai.glasses.ui.widget.dialog

import android.os.Bundle
import android.text.Spannable
import android.text.SpannableString
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.DialogUserExperienceBinding

/**
 * UserExperienceDialog
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/14 10:28
 * note: 用户体验对话框
 */
class UserExperienceDialog private constructor(builder: Builder) : CommonDialog(builder) {

    private lateinit var binding: DialogUserExperienceBinding

    override fun createView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        DialogUserExperienceBinding.inflate(inflater, container, false).also {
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
        val userExperience = getString(R.string.user_experience_plan)
        val text = getString(
            R.string.user_experience_plan_desc,
            getString(R.string.app_name), userExperience
        )
        val startPos1 = text.indexOf(userExperience)
        val endPos1 = startPos1 + userExperience.length
        val span1 = SpannableString(text)
        span1.setSpan(object : ClickableSpan() {
            override fun onClick(widget: View) {
                builder.userExperienceHandler?.invoke()
            }
        }, startPos1, endPos1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        span1.setSpan(
            ForegroundColorSpan(ContextCompat.getColor(requireContext(), R.color.blue_3D9AFF)),
            startPos1, endPos1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )

        binding.tvUserExperienceDesc.text = span1
        binding.tvUserExperienceDesc.movementMethod = LinkMovementMethod.getInstance()
        binding.tvUserExperienceDesc.isLongClickable = false

        val aiPlan = getString(R.string.ai_plan)
        val text2 = getString(R.string.ai_plan_desc, aiPlan)
        val startPos2 = text2.indexOf(aiPlan)
        val endPos2 = startPos2 + aiPlan.length
        val span2 = SpannableString(text2)
        span2.setSpan(object : ClickableSpan() {
            override fun onClick(widget: View) {
                builder.aiPlanHandler?.invoke()
            }
        }, startPos2, endPos2, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        span2.setSpan(
            ForegroundColorSpan(ContextCompat.getColor(requireContext(), R.color.blue_3D9AFF)),
            startPos2, endPos2, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        binding.tvAIImprovementsDesc.text = span2
        binding.tvAIImprovementsDesc.movementMethod = LinkMovementMethod.getInstance()
        binding.tvAIImprovementsDesc.isLongClickable = false

        binding.btnEnterApp.setOnClickListener {
            builder.callback.invoke(
                this,
                binding.sBtnUserExperience.isChecked,
                binding.sBtnAIImprovements.isChecked
            )
            dismiss()
        }

        binding.sBtnUserExperience.setCheckedNoEvent(builder.isAgreeUserExperience)
        binding.sBtnAIImprovements.setCheckedNoEvent(builder.isAgreeAIPlan)
    }


    class Builder(
        var isAgreeUserExperience: Boolean = true,
        var isAgreeAIPlan: Boolean = true,
        val userExperienceHandler: (() -> Unit)? = null,
        val aiPlanHandler: (() -> Unit)? = null,
        val callback: (dialog: UserExperienceDialog, isAgreeUserExperience: Boolean, isAgreeAIPlan: Boolean) -> Unit
    ) :
        CommonDialog.Builder() {

        init {
            cancelable = false
            widthRate = 1.0f
            gravity = Gravity.BOTTOM
        }

        override fun build() = UserExperienceDialog(this)

    }
}