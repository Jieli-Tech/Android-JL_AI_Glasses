package com.jieli.ai.glasses.ui.function.gesture

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.jieli.ai.glasses.databinding.FragmentGestureSetingsBinding
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.base.CommonActivity

/**
 *
 * @ClassName:      GestureSettingsFragment
 * @Description:     手势设置
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/8/19 14:05
 */
class GestureSettingsFragment : BaseFragment() {
    private lateinit var binding: FragmentGestureSetingsBinding

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentGestureSetingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.apply {
            btnBack.setOnClickListener {
                finish()
            }
            clButtonGestures.setOnClickListener {
                CommonActivity.startActivity(
                    requireContext(), ButtonGesturesFragment::class.java.canonicalName,
                )
            }
            clTrackpadGestures.setOnClickListener {
                CommonActivity.startActivity(
                    requireContext(), TrackpadGesturesFragment::class.java.canonicalName,
                )
            }
        }
    }
}