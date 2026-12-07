package com.jieli.ai.glasses.ui.eq

import android.content.Context
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import com.chad.library.adapter.base.BaseDifferAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.eq.EqGain
import com.jieli.ai.glasses.ui.widget.VerticalSeekBar
import com.jieli.bluetooth.bean.device.eq.EqInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * EqGainAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/6/3 18:47
 * note: EQ增益适配器
 */
class EqGainAdapter(
    private val scope: CoroutineScope,
    private var onGainCallback: ((eqInfo: EqInfo) -> Unit)? = null
) :
    BaseDifferAdapter<EqGain, QuickViewHolder>(DIFF_CALLBACK) {

    companion object {
        /**
         * 用 DiffUtil 做差异刷新：只有真正变化的频段才会触发 onBindViewHolder，
         * 未变化的 item 不会重绘，避免频繁 updateEqInfo 导致的 UI 闪烁。
         */
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<EqGain>() {
            override fun areItemsTheSame(oldItem: EqGain, newItem: EqGain): Boolean =
                oldItem.frequency == newItem.frequency

            override fun areContentsTheSame(oldItem: EqGain, newItem: EqGain): Boolean =
                oldItem == newItem
        }
    }

    /**
     * 是否正有滑块被拖动：拖动期间不响应设备回传的自动刷新，否则会把手指的位置顶回去。
     */
    var isDragging = false
        private set

    /**
     * 用户拖动后尚未被设备确认的增益（key = 频率）。
     *
     * 拖动结果只落在这里，不回写 [EqGain.gain]：item 始终代表设备下发的真值，
     * 这样 DiffUtil 比较的永远是"设备上一条 vs 新一条"，不会因为本地改写了同一批
     * 对象而把该刷新的回传判成"内容没变"，导致增益条再也不刷新。
     */
    private val draggedGains = HashMap<Int, Int>()

    private var callbackJob: Job? = null

    override fun onBindViewHolder(
        holder: QuickViewHolder,
        position: Int,
        item: EqGain?
    ) {
        if (null == item) return
        holder.setText(R.id.tvFrequency, formatFrequency(item.frequency))
        holder.getView<VerticalSeekBar>(R.id.vsbFrequency).apply {
            setMax(item.maxGain - item.minGain)
            progress = (draggedGains[item.frequency] ?: item.gain) - item.minGain
            isEnabled = item.mode == EqInfo.MODE_CUSTOM

            setOnSeekBarChangeListener(onStartTrackingTouch = {
                isDragging = true
            }, onStopTrackingTouch = {
                isDragging = false
                val gain = progress + item.minGain
                // 拖动导致的频繁下发在这里去重：值没变不发；连续调同一根由 checkGainChange
                // 的计时兜底，停手后只发最后一次。设备回传侧不去重（见 EqModeViewModel）。
                if ((draggedGains[item.frequency] ?: item.gain) != gain) {
                    draggedGains[item.frequency] = gain
                    checkGainChange()
                }
            })
        }
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_eq_frequency, parent)

    /**
     * 设备回传的值与待确认值一致，说明这次拖动已被设备接受，不必再本地保留。
     *
     * 注意别写成 [onCurrentListChanged]：基类 init 里就会 submitList 并同步回调它，
     * 那一刻本类的属性还没初始化（draggedGains 还是 null）会直接 NPE；
     * 而基类构造走的是 mDiffer.submitList，不会经过这里。
     */
    override fun submitList(list: List<EqGain>?) {
        super.submitList(list)
        list?.forEach { item ->
            if (draggedGains[item.frequency] == item.gain) {
                draggedGains.remove(item.frequency)
            }
        }
    }


    private fun formatFrequency(frequency: Int): String {
        if (frequency >= 1000) {
            return "${frequency / 1000}K"
        }
        return "$frequency"
    }

    private fun buildEqInfo(): EqInfo {
        val itemCount = itemCount
        val frequencyList = IntArray(itemCount)
        val gainData = ByteArray(itemCount)
        var mode: Int = EqInfo.MODE_STANDARD
        var isDynamicEq = false
        for (i in 0 until itemCount) {
            val item = getItem(i) ?: continue
            if (i == 0) {
                mode = item.mode
                isDynamicEq = item.isDynamicEq
            }
            frequencyList[i] = item.frequency
            gainData[i] = (draggedGains[item.frequency] ?: item.gain).toByte()
        }
        return EqInfo(mode, gainData, frequencyList).apply {
            isDynamic = isDynamicEq
        }
    }

    /**
     * 把连续拖动收敛成一次下发：每次松手都重置计时，停手 300ms 后才真正下发。
     */
    private fun checkGainChange() {
        callbackJob?.cancel()
        callbackJob = scope.launch(Dispatchers.Main) {
            delay(300)
            onGainCallback?.invoke(buildEqInfo())
            callbackJob = null
        }
    }

}