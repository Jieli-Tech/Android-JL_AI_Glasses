package com.jieli.ai.glasses.ui.function.gesture

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import com.jieli.ai.glasses.databinding.FragmentButtonGestureBinding
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.function.gesture.adapter.GestureAdapter
import com.jieli.ai.glasses.ui.function.gesture.adapter.GestureItem
import com.jieli.ai.glasses.ui.widget.dialog.select.SelectParam
import com.jieli.ai.glasses.ui.widget.dialog.select.SelectParamDialog

/**
 *
 * @ClassName:      ButtonGesturesFragment
 * @Description:     按键手势
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/8/19 14:26
 */
class ButtonGesturesFragment : BaseFragment() {
    private lateinit var binding: FragmentButtonGestureBinding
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
        binding = FragmentButtonGestureBinding.inflate(inflater, container, false)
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
        }
        adapter.submitItems(loadItems())
    }

    private fun loadItems(): List<GestureItem> {
        // TODO 手势选项（名称/功能/说明）后续从服务器获取，当前为本地占位数据
        return listOf(
            GestureItem.Tip("镜腿展开状态(通话状态下不支持录像)"),
            GestureItem.Gesture("单指-双击", "接听/挂断"),
            GestureItem.Gesture("单指-长按", "拒接来电", showArrow = true),
            GestureItem.Tip("镜腿折叠状态"),
            GestureItem.Gesture("单指-双击", "接听/挂断"),
            GestureItem.Gesture("单指-长按", "拒接来电", showArrow = true),
        )
    }
    private fun showSelectDialog(gesture: GestureItem.Gesture) {
        val itemList = mutableListOf<SelectParam>()
        itemList.add(SelectParam(0, "开始录像/结束录像", 0))
        itemList.add(SelectParam(1, "拍照", 1))
        itemList.add(SelectParam(2, "连拍", 2))
        itemList.add(SelectParam(3, "开始录音/结束录音", 3))
        var selectedItem: SelectParam? = itemList.get(0)
        SelectParamDialog.Builder(
            gesture.title,
            itemList, selectedItem
        ) { _, item ->
        }.build().show(childFragmentManager, SelectParamDialog::class.simpleName)
    }
}