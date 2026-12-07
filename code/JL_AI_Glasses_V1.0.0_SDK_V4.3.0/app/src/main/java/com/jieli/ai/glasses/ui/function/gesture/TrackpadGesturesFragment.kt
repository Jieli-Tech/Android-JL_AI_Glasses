package com.jieli.ai.glasses.ui.function.gesture

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.constraintlayout.widget.ConstraintSet
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.FragmentTrackpadGestureBinding
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.function.gesture.adapter.GestureAdapter
import com.jieli.ai.glasses.ui.function.gesture.adapter.GestureItem
import com.jieli.ai.glasses.ui.widget.dialog.select.SelectParam
import com.jieli.ai.glasses.ui.widget.dialog.select.SelectParamDialog

/**
 *
 * @ClassName:      TrackpadGesturesFragment
 * @Description:     触摸板手势
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/8/19 14:27
 */
class TrackpadGesturesFragment : BaseFragment() {
    private lateinit var binding: FragmentTrackpadGestureBinding
    private val adapter = GestureAdapter { gesture ->
        // TODO 跳转对应手势的功能选择页
        if (gesture.showArrow) {
            showSelectDialog(gesture)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentTrackpadGestureBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.apply {
            btnBack.setOnClickListener {
                finish()
            }
            rvSetting.layoutManager = LinearLayoutManager(requireContext())
            rvSetting.adapter = adapter
            rvSetting.isNestedScrollingEnabled = false

            tvTabMedia.setOnClickListener { selectTab(true) }
            tvTabCall.setOnClickListener { selectTab(false) }
        }
        selectTab(true)
    }

    private fun selectTab(isMedia: Boolean) {
        val selectedColor = ContextCompat.getColor(requireContext(), R.color.blue_3D9AFF)
        val unselectedColor = ContextCompat.getColor(requireContext(), R.color.black_80000000)
        binding.tvTabMedia.setTextColor(if (isMedia) selectedColor else unselectedColor)
        binding.tvTabCall.setTextColor(if (isMedia) unselectedColor else selectedColor)

        // 移动指示条到选中 Tab 下方
        val targetTab = if (isMedia) binding.tvTabMedia.id else binding.tvTabCall.id
        val constraintSet = ConstraintSet()
        constraintSet.clone(binding.tabBar)
        constraintSet.clear(binding.viewIndicator.id, ConstraintSet.START)
        constraintSet.clear(binding.viewIndicator.id, ConstraintSet.END)

        constraintSet.connect(
            binding.viewIndicator.id, ConstraintSet.START,
            targetTab, ConstraintSet.START
        )
        constraintSet.connect(
            binding.viewIndicator.id, ConstraintSet.END,
            targetTab, ConstraintSet.END
        )

        constraintSet.applyTo(binding.tabBar)

        adapter.submitItems(buildItems(isMedia))
    }

    private fun buildItems(isMedia: Boolean): List<GestureItem> {
        // TODO 手势选项（名称/功能/说明）后续从服务器获取，当前为本地占位数据
        if (isMedia) {
            return listOf(
                GestureItem.Gesture("单指-双击", "播放/暂停"),
                GestureItem.Gesture("单指-三击", "下一首"),
                GestureItem.Gesture("单指-长按", "唤起语音助手", showArrow = true),
                GestureItem.Gesture(
                    "双指-长按",
                    "播放“推荐歌单”",
                    hint = "在线音乐播放时，双指长按可以退出音乐",
                    showArrow = true
                ),
                GestureItem.Gesture(
                    "单指-前后滑动",
                    "调整音量",
                    hint = "往前滑动增加音量，往后滑动减小音量",
                    showArrow = true
                ),
            )
        }
        return listOf(
            GestureItem.Tip("电话呼入"),
            GestureItem.Gesture("单指-双击", "接听/挂断"),
            GestureItem.Gesture("单指-长按", "拒接来电"),
            GestureItem.Tip("通话状态"),
            GestureItem.Gesture("单指-双击", "静音")
        )
    }

    private fun showSelectDialog(gesture: GestureItem.Gesture) {
        val itemList = mutableListOf<SelectParam>()
        itemList.add(SelectParam(0, "开始录像/结束录像", 0))
        itemList.add(SelectParam(1, "拍照", 1))
        itemList.add(SelectParam(2, "连拍", 2))
        itemList.add(SelectParam(3, "开始录音/结束录音", 3))
        var selectedItem: SelectParam? = itemList.get(1)
        SelectParamDialog.Builder(
            gesture.title,
            itemList, selectedItem
        ) { _, item ->
        }.build().show(childFragmentManager, SelectParamDialog::class.simpleName)
    }
}
