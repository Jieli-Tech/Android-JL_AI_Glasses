package com.jieli.ai.glasses.ui.widget.dialog.pair

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import androidx.constraintlayout.widget.ConstraintLayout
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.device.ScanDevice
import com.jieli.ai.glasses.util.DeviceUtil

/**
 * ScanDeviceAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/24 10:12
 * note: 搜索设备适配器
 */
class ScanDeviceAdapter : BaseQuickAdapter<ScanDevice, QuickViewHolder>() {

    /**
     * 已选中的配对设备
     */
    var selectedItem: ScanDevice? = null
        @SuppressLint("NotifyDataSetChanged")
        set(value) {
            if (field != value) {
                field = value
                notifyDataSetChanged()
            }
        }

    override fun onBindViewHolder(
        holder: QuickViewHolder,
        position: Int,
        item: ScanDevice?
    ) {
        if (item == null) return
        val rootView = holder.getView<ConstraintLayout>(R.id.root)
        holder.setText(R.id.tvName, DeviceUtil.getDeviceName(context, item.device))
        //后续可以通过VID, UID, PID来加载不同的产品设计图
        val isShowSelectedUI = isSelectedItem(item) && items.size > 1
        rootView.setBackgroundResource(if (isShowSelectedUI) R.drawable.bg_c10_gray_l1_blue_shape else R.drawable.bg_c10_gray_shape)
        holder.setVisible(R.id.ivStatus, isShowSelectedUI)
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_pairing_device, parent)


    fun isSelectedItem(item: ScanDevice?): Boolean = item != null && item == selectedItem
}