package com.jieli.ai.glasses.ui.glasses

import android.content.Context
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.device.SoundEffectMode
import com.jieli.bluetooth.utils.JL_Log

/**
 * SoundEffectModeAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/20
 * note: 音效模式适配器
 */
class SoundEffectModeAdapter : BaseQuickAdapter<SoundEffectMode, QuickViewHolder>() {

    /**
     * 选中Item
     */
    var selectedItem: SoundEffectMode? = null
        private set

    override fun onBindViewHolder(
        holder: QuickViewHolder,
        position: Int,
        item: SoundEffectMode?
    ) {
        if (null == item) return
        val isSelectedItem = isSelectedItem(item)
        holder.getView<TextView>(R.id.tvMode).also {
            it.text = item.name
            it.setTextColor(
                ContextCompat.getColor(
                    context,
                    if (isSelectedItem) R.color.blue_3D9AFF else R.color.text_color
                )
            )
        }
        holder.getView<ImageView>(R.id.ivMode).also {
            it.setImageResource(if (isSelectedItem) item.selectRes else item.norRes)
            it.setBackgroundResource(if (isSelectedItem) R.drawable.bg_blue_oval_shape else R.drawable.bg_gray_oval_shape)
        }
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_sound_effect_mode, parent)

    fun isSelectedItem(item: SoundEffectMode): Boolean = selectedItem == item


    fun updateSelectedItem(item: SoundEffectMode) {
        if (selectedItem != item) {
            selectedItem = item
            notifyDataSetChanged()
        }
    }

    fun findItemByMode(mode: Int): SoundEffectMode? = items.firstOrNull { it.mode == mode }

    fun updateSelectedItemByMode(mode: Int) {
        val item = findItemByMode(mode) ?: return
        updateSelectedItem(item)
    }
}