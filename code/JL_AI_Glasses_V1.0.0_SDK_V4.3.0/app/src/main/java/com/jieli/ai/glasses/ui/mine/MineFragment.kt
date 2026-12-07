/**
 * Des:
 * author: Bob
 * date: 2026/05/30
 * Copyright: Jieli Technology
 * Modify date:
 * Modified by:
 */

package com.jieli.ai.glasses.ui.mine

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.bumptech.glide.Glide
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Config
import com.jieli.ai.glasses.databinding.FragmentMineBinding
import com.jieli.ai.glasses.databinding.ItemSettingTextBinding
import com.jieli.ai.glasses.tool.http.UserConfigKit
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.mine.account_security.AccountAndSecurityFragment
import com.jieli.ai.glasses.ui.mine.user_info.UserInfoFragment
import com.jieli.ai.glasses.util.ViewUtil

class MineFragment : BaseFragment() {
    companion object {
        fun newInstance() = MineFragment()
    }

    private lateinit var binding: FragmentMineBinding
    private lateinit var mainView: View

    //    private lateinit var settingInfoAdapter: SettingInfoAdapter
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        mainView = requireActivity().findViewById(R.id.main)
        binding = FragmentMineBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        updateUserInfo()
        initView()
    }

    private fun initView() {
        val items = listOf(
            SettingItem(
                title = getString(R.string.account_and_security),
                iconRes = R.drawable.ic_account_blue,
                onClick = {
                    CommonActivity.startActivity(
                        requireContext(),
                        AccountAndSecurityFragment::class.java.canonicalName
                    )
                }
            ),
            SettingItem(
                title = getString(R.string.experience_improvement_plan),
                iconRes = R.drawable.ic_settings_blue,
                onClick = {
                    CommonActivity.startActivity(
                        requireContext(),
                        ExperienceImprovementPlanFragment::class.java.canonicalName
                    )
                }
            ),
            SettingItem(
                title = getString(R.string.feedback),
                iconRes = R.drawable.ic_feedback_blue,
                onClick = {
                    CommonActivity.startActivity(
                        requireContext(),
                        FeedBackFragment::class.java.canonicalName
                    )
                }
            ),
            SettingItem(
                title = getString(R.string.about),
                iconRes = R.drawable.ic_about_blue,
                onClick = {
                    CommonActivity.startActivity(
                        requireContext(),
                        AboutFragment::class.java.canonicalName
                    )
                }
            ),
        ).toMutableList()
        if (!Config.SHOW_AI_PLAN) {
            items.removeAt(1)
        }

        val inflater = LayoutInflater.from(requireContext())
        for (item in items) {
            val view = ItemSettingTextBinding.inflate(inflater, binding.llSetting, false)
            ViewUtil.updateSettingsText(
                view,
                item.title,
                iconId = item.iconRes,
                isShowArrow = true,
                onClickListener = object : View.OnClickListener {
                    override fun onClick(v: View?) {
                        item.onClick()
                    }
                })
            binding.llSetting.addView(view.root)
        }
    }

    /**
     * 设置列表项数据
     */
    private data class SettingItem(
        val title: String,
        val iconRes: Int,
        val onClick: () -> Unit
    )

    private fun updateUserInfo() {
        val cfg = UserConfigKit.getInstance()
        // 设置头像
        val avatar = cfg.getAvatar()
        if (avatar.isNotBlank()) {
            Glide.with(this).load(avatar)
                .placeholder(R.drawable.ic_avatar_deafult)
                .error(R.drawable.ic_avatar_deafult)
                .circleCrop()
                .into(binding.ivAvatar)
        }
        // 设置昵称
        val userName = cfg.getUserName()
        binding.tvNickName.text = userName.ifBlank { getString(R.string.app_name) }
        // 设置手机号
        val mobile = cfg.getMobile()
        binding.tvPhone.text = mobile
        binding.clUserInfo.setOnClickListener {
            CommonActivity.startActivity(
                requireContext(), UserInfoFragment::class.java.canonicalName,
            )
        }
    }

    override fun onResume() {
        super.onResume()
        updateUserInfo()
        mainView.setBackgroundResource(R.drawable.bg_mine)
    }

    override fun onPause() {
        super.onPause()
        mainView.setBackgroundResource(R.drawable.bg_home)
    }

}