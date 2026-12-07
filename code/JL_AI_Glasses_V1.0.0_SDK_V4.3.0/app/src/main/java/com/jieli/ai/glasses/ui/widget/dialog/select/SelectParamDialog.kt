package com.jieli.ai.glasses.ui.widget.dialog.select

import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import com.jieli.ai.glasses.databinding.DialogSelectParamBinding
import com.jieli.ai.glasses.ui.widget.dialog.CommonDialog

/**
 * SelectParamDialog
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/5 14:57
 * note: 选择参数对话框
 */
class SelectParamDialog private constructor(builder: Builder) : CommonDialog(builder) {

    private lateinit var binding: DialogSelectParamBinding
    private lateinit var adapter: SelectParamAdapter

    override fun createView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        DialogSelectParamBinding.inflate(inflater, container, false).also {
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
        binding.tvTitle.text = builder.title
        binding.btnClose.setOnClickListener {
            dismissAllowingStateLoss()
        }
        adapter = SelectParamAdapter()
        adapter.setOnItemClickListener { _, _, position ->
            val item = adapter.getItem(position) ?: return@setOnItemClickListener
            if (adapter.isSelectedItem(item)) return@setOnItemClickListener
            adapter.selectedItem = item
            builder.onSelected.invoke(position, item)
            dismissAllowingStateLoss()
        }
        binding.rvParam.layoutManager = LinearLayoutManager(requireContext())
        binding.rvParam.adapter = adapter

        adapter.submitList(builder.paramList)
        builder.selectedItem?.let {
            adapter.selectedItem = it
        }
    }

    class Builder(
        val title: String,
        val paramList: MutableList<SelectParam>,
        val selectedItem: SelectParam? = null,
        val onSelected: (position: Int, selectedItem: SelectParam) -> Unit
    ) : CommonDialog.Builder() {

        init {
            widthRate = 1.0f
            gravity = Gravity.BOTTOM
            cancelable = false
        }

        override fun build(): SelectParamDialog = SelectParamDialog(this)

    }
}