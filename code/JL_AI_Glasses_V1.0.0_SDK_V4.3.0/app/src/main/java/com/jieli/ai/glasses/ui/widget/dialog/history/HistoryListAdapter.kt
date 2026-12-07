package com.jieli.ai.glasses.ui.widget.dialog.history

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.history.HistoryDevice
import com.jieli.ai.glasses.util.DeviceUtil
import com.jieli.ai.glasses.util.show
import com.jieli.bluetooth.annotation.ConnectionState
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.utils.BluetoothUtil

/**
 * HistoryListAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/21
 * note: 历史列表适配器
 */
class HistoryListAdapter : BaseQuickAdapter<HistoryDevice, QuickViewHolder>() {

    override fun onBindViewHolder(
        holder: QuickViewHolder,
        position: Int,
        item: HistoryDevice?
    ) {
        if (null == item) return
        val history = item.history
        val device = BluetoothUtil.getRemoteDevice(history.address)
        val state = item.state
        val isUsing = item.isUsing
        holder.setText(R.id.tvDeviceName, DeviceUtil.getDeviceName(context, device))
        holder.setGone(R.id.btnRemove, true)
        holder.setVisible(R.id.tvState, true)
        when (state) {
            StateCode.CONNECTION_CONNECTING -> {
                holder.setBackgroundResource(R.id.main, R.drawable.bg_c6_white_shape)
                holder.setImageResource(R.id.ivProductDesign, R.drawable.ic_glasses_small_gray)
                holder.getView<TextView>(R.id.tvState).apply {
                    text = context.getString(R.string.connection_connecting)
                    setTextColor(ContextCompat.getColor(context, R.color.blue_3D9AFF))
                }
            }

            StateCode.CONNECTION_FAILED,
            StateCode.CONNECTION_DISCONNECT -> {
                holder.setBackgroundResource(R.id.main, R.drawable.bg_c6_white_shape)
                holder.setImageResource(R.id.ivProductDesign, R.drawable.ic_glasses_small_gray)
                holder.getView<TextView>(R.id.tvState).apply {
                    text = context.getString(R.string.connection_disconnected)
                    setTextColor(ContextCompat.getColor(context, R.color.gray_4D000000))
                }
            }

            StateCode.CONNECTION_OK -> {
                holder.setBackgroundResource(
                    R.id.main,
                    if (isUsing) R.drawable.bg_c6_white_l1_blue_shape else R.drawable.bg_c6_white_shape
                )
                holder.setImageResource(R.id.ivProductDesign, R.drawable.ic_glasses_small_black_1)
                holder.getView<TextView>(R.id.tvState).apply {
                    text = context.getString(R.string.connection_connected)
                    setTextColor(ContextCompat.getColor(context, R.color.green_E61BC017))
                }
            }
        }
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_history, parent)

    fun updateHistoryByState(
        device: BluetoothDevice,
        @ConnectionState state: Int,
        isUsing: Boolean = false
    ) {
        val history = findHistoryByDevice(device) ?: return
        history.apply {
            this.state = state
            this.isUsing = isUsing
        }
        notifyItemChanged(itemIndexOfFirst(history))
    }

    fun findHistoryByDevice(device: BluetoothDevice): HistoryDevice? {
        return items.firstOrNull { it.history.address == device.address || it.history.mappedAddress == device.address }
    }
}