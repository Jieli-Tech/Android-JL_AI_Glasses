package com.jieli.ai.glasses.ui.ai.adapter

import android.content.Context
import android.graphics.Color
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.ai.AIFunctionItem

/**
 * AI功能列表适配器
 *
 * @author zhanghuanming
 * @create 2026/8/5
 * @note 使用 BaseQuickAdapter 适配 AI 功能卡片列表
 */
class AIFunctionAdapter(
    private val onItemClick: (AIFunctionItem) -> Unit = {}
) : BaseQuickAdapter<AIFunctionItem, QuickViewHolder>() {

    override fun onBindViewHolder(
        holder: QuickViewHolder,
        position: Int,
        item: AIFunctionItem?
    ) {
        if (item == null) return

        val rootView = holder.getView<ConstraintLayout>(R.id.root)
        val tvTitle = holder.getView<TextView>(R.id.tvTitle)
        val tvDesc = holder.getView<TextView>(R.id.tvDesc)
        val ivIllustration = holder.getView<ImageView>(R.id.ivIllustration)

        // 设置背景颜色（mutate 避免状态共享）
        rootView.background?.mutate()?.setTint(
            Color.parseColor(item.bgColor)
        )

        // 设置文字颜色
        val textColor = Color.parseColor(item.textColor)
        tvTitle.setTextColor(textColor)
        tvDesc.setTextColor(textColor)

        // 设置文字内容
        tvTitle.text = item.title
        tvDesc.text = item.desc

        // 设置插图
        ivIllustration.setImageResource(item.illustrationRes)

        // 设置点击事件
        rootView.setOnClickListener {
            onItemClick(item)
        }
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_ai_function, parent)
}