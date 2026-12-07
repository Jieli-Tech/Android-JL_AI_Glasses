package com.jieli.ai.glasses.ui.mine

import android.os.Bundle
import android.text.Spannable
import android.text.SpannableString
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.addCallback
import androidx.core.content.ContextCompat
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.FragmentExperienceImprovementPlanBinding
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.base.WebFragment

/**
 *
 * @ClassName:      ExperienceImprovementPlanFragment
 * @Description:     体验改进计划
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/20 16:23
 */
class ExperienceImprovementPlanFragment : BaseFragment() {
    companion object {
        fun newInstance() = ExperienceImprovementPlanFragment()
    }

    private lateinit var binding: FragmentExperienceImprovementPlanBinding

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentExperienceImprovementPlanBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.btnBack.setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner) {
            requireActivity().finish()
        }
        initUI()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        val configKit = ConfigKit.getInstance()
        configKit.setAgreeUserExperience(binding.sBtnUserExperience.isChecked)
        configKit.setAgreeAIPlan(binding.sBtnAIImprovements.isChecked)
    }

    private fun initUI() {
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
                WebFragment.start(
                    requireActivity(), getString(R.string.user_experience_plan),
                    "https://cam.jieliapp.com/app/app.user.service.protocol.html" //FIXME: 测试UI使用的假链接，后续修正
                )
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
                WebFragment.start(
                    requireActivity(), getString(R.string.ai_plan),
                    "https://cam.jieliapp.com/app/healthaide_app_privacy_policy.html" //FIXME: 测试UI使用的假链接，后续修正
                )
            }
        }, startPos2, endPos2, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        span2.setSpan(
            ForegroundColorSpan(ContextCompat.getColor(requireContext(), R.color.blue_3D9AFF)),
            startPos2, endPos2, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        binding.tvAIImprovementsDesc.text = span2
        binding.tvAIImprovementsDesc.movementMethod = LinkMovementMethod.getInstance()
        binding.tvAIImprovementsDesc.isLongClickable = false

        val configKit = ConfigKit.getInstance()
        val isAgreeUserExperience: Boolean = configKit.isAgreeUserExperience()
        val isAgreeAIPlan: Boolean = configKit.isAgreeAIPlan()
        binding.sBtnUserExperience.setCheckedNoEvent(isAgreeUserExperience)
        binding.sBtnAIImprovements.setCheckedNoEvent(isAgreeAIPlan)
    }

}