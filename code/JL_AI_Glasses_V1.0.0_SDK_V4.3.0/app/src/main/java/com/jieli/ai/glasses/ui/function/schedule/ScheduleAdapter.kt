package com.jieli.ai.glasses.ui.function.schedule

import android.content.Context
import android.view.ViewGroup
import androidx.constraintlayout.widget.ConstraintLayout
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.schedule.ScheduleInfo
import com.jieli.ai.glasses.util.ScheduleUtil
import com.jieli.ai.glasses.util.isExpired

/**
 * ScheduleAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/24 17:24
 * note: 日程适配器
 */
class ScheduleAdapter : BaseQuickAdapter<ScheduleInfo, QuickViewHolder>() {

    override fun onBindViewHolder(
        holder: QuickViewHolder,
        position: Int,
        item: ScheduleInfo?
    ) {
        if (item == null) return
        holder.setText(R.id.tvTitle, item.name)
        // 列表项带星期几(设计稿: 4月30日 周一 09:30)
        holder.setText(
            R.id.tvDate,
            ScheduleUtil.formatScheduleTime(item.dateTime, withWeekday = true)
        )
        // 已过期与已关闭的日程整条变灰(设计稿): 这两类不会再提醒, 与还生效的日程分开看
        val isGray = item.isExpired() || !item.isEnable
        holder.setTextColorRes(
            R.id.tvTitle,
            if (isGray) R.color.black_66000000 else R.color.black_242424
        )
        holder.setTextColorRes(
            R.id.tvDate,
            if (isGray) R.color.gray_4D000000 else R.color.gray_99000000
        )
        holder.getView<ConstraintLayout>(R.id.clContent).setOnClickListener { v ->
            getOnItemClickListener()?.onClick(this@ScheduleAdapter, v, itemIndexOfFirst(item))
        }
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_schedule, parent)
}
