package com.jieli.ai.glasses.ui.function.translation.face_to_face

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.translation.RoleInfo
import com.jieli.ai.glasses.data.model.translation.TranslationRecord

/**
 * TranslationRecordAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/12
 * note: 翻译记录适配器
 */
class TranslationRecordAdapter : BaseQuickAdapter<TranslationRecord, QuickViewHolder>() {

    companion object {

        private val DEFAULT_SRC_COLOR = R.color.black_E6000000

        private val DEFAULT_DEST_COLOR = R.color.black_80000000
    }

    /**
     * 选中的翻译记录
     */
    var selectedItem: TranslationRecord? = null
        @SuppressLint("NotifyDataSetChanged")
        set(value) {
            if (value != field) {
                field = value
                notifyDataSetChanged()
            }
        }

    /** 选中的原文颜色 */
    private var srcSelectedColor: Int = 0

    /** 选中的译文颜色 */
    private var destSelectedColor: Int = 0

    fun isSelectedItem(item: TranslationRecord?): Boolean =
        selectedItem != null && selectedItem == item

    @SuppressLint("NotifyDataSetChanged")
    fun setItemSelectedColor(srcColor: Int, destColor: Int) {
        this.srcSelectedColor = srcColor
        this.destSelectedColor = destColor
        if (null != selectedItem) {
            notifyDataSetChanged()
        }
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_translation_record, parent)

    override fun onBindViewHolder(
        holder: QuickViewHolder,
        position: Int,
        item: TranslationRecord?
    ) {
        if (item == null) return
        val tvRole = holder.getView<TextView>(R.id.tvRole)
        tvRole.text = item.nikeName.ifEmpty {
            if (item.role == RoleInfo.ROLE_DEVICE) {
                context.getString(R.string.glasses_side)
            } else {
                context.getString(R.string.mobile_side)
            }
        }
        val dotRes = if (item.role == RoleInfo.ROLE_DEVICE) {
            R.drawable.dot_red_r6_oval_shape
        } else {
            R.drawable.dot_green_r6_oval_shape
        }
        tvRole.setCompoundDrawablesRelativeWithIntrinsicBounds(dotRes, 0, 0, 0)

        val tvSrcContent = holder.getView<TextView>(R.id.tvSrcContent)
        val tvDestContent = holder.getView<TextView>(R.id.tvDestContent)
        tvSrcContent.text = item.srcText
        tvDestContent.text = item.destText
        if (isSelectedItem(item)) { //选中的记录
            val srcColor = if (srcSelectedColor == 0) DEFAULT_SRC_COLOR else srcSelectedColor
            tvSrcContent.setTextColor(ContextCompat.getColor(context, srcColor))
            val destColor =
                if (destSelectedColor == 0) DEFAULT_DEST_COLOR else destSelectedColor
            tvDestContent.setTextColor(ContextCompat.getColor(context, destColor))
        } else {
            tvSrcContent.setTextColor(ContextCompat.getColor(context, DEFAULT_SRC_COLOR))
            tvDestContent.setTextColor(ContextCompat.getColor(context, DEFAULT_DEST_COLOR))
        }
    }
}
