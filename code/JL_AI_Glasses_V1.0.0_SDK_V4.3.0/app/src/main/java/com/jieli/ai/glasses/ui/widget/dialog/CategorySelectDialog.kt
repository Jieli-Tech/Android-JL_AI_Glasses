package com.jieli.ai.glasses.ui.widget.dialog

import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.jieli.ai.glasses.databinding.DialogCategorySelectBinding
import com.jieli.ai.glasses.databinding.ItemFeedbackCategoryBinding

/**
 * 问题分类选择弹窗：底部弹出列表，单选
 *
 * @ClassName:      CategorySelectDialog
 * @Description:     意见反馈问题分类选择弹窗
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/23 15:30
 */
class CategorySelectDialog : DialogFragment() {
    private lateinit var binding: DialogCategorySelectBinding
    private var categories: List<String> = emptyList()
    private var preSelected: String? = null
    private var onConfirm: ((String) -> Unit)? = null

    /** 当前弹窗内选中的分类（用于刷新 UI） */
    private var currentSelected: String? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        dialog?.requestWindowFeature(Window.FEATURE_NO_TITLE)
        binding = DialogCategorySelectBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        isCancelable = false

        dialog?.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            val params = attributes
            params.width = WindowManager.LayoutParams.MATCH_PARENT
            params.height = WindowManager.LayoutParams.MATCH_PARENT
            attributes = params
        }

        currentSelected = preSelected

        binding.ivClose.setOnClickListener {
            dismissAllowingStateLoss()
        }

        binding.rvCategories.layoutManager = LinearLayoutManager(requireContext())
        binding.rvCategories.adapter = CategoryAdapter(categories, preSelected) { selected ->
            currentSelected = selected
            // 刷新列表高亮
            binding.rvCategories.adapter?.notifyDataSetChanged()
            onConfirm?.invoke(selected)
            dismissAllowingStateLoss()
        }

        // 点击底部遮罩关闭
        binding.root.setOnClickListener {
            dismissAllowingStateLoss()
        }
    }

    /**
     * 分类列表适配器
     */
    private inner class CategoryAdapter(
        private val items: List<String>,
        private val selected: String?,
        private val onClick: (String) -> Unit
    ) : androidx.recyclerview.widget.RecyclerView.Adapter<CategoryAdapter.ViewHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemFeedbackCategoryBinding.inflate(
                LayoutInflater.from(parent.context), parent, false
            )
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(items[position])
        }

        override fun getItemCount(): Int = items.size

        inner class ViewHolder(private val binding: ItemFeedbackCategoryBinding) :
            androidx.recyclerview.widget.RecyclerView.ViewHolder(binding.root) {

            fun bind(category: String) {
                binding.tvCategoryName.text = category
                val isSelected = category == currentSelected
                // 选中项：蓝色文字 + 蓝色勾号
                if (isSelected) {
                    binding.tvCategoryName.setTextColor(Color.parseColor("#3D9AFF"))
                    binding.ivCheck.visibility = View.VISIBLE
                } else {
                    binding.tvCategoryName.setTextColor(Color.parseColor("#E6000000"))
                    binding.ivCheck.visibility = View.GONE
                }
                binding.root.setOnClickListener { onClick(category) }
            }
        }
    }

    companion object {
        private const val TAG = "CategorySelectDialog"

        fun show(
            fragmentManager: FragmentManager,
            categories: List<String>,
            preSelected: String? = null,
            onConfirm: ((String) -> Unit)? = null
        ) {
            if (fragmentManager.findFragmentByTag(TAG) != null) return
            CategorySelectDialog().apply {
                this.categories = categories
                this.preSelected = preSelected
                this.onConfirm = onConfirm
            }.show(fragmentManager, TAG)
        }
    }
}
