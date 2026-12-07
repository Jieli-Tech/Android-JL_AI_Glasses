package com.jieli.ai.glasses.ui.eq

import android.bluetooth.BluetoothDevice
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.bluetooth.bean.device.eq.EqInfo
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.interfaces.rcsp.callback.BTRcspEventCallback
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.JL_Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import java.util.Arrays

/**
 * EqModeViewModel
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/6/3 18:47
 * note: EQ调节功能实现
 */
class EqModeViewModel(val device: BluetoothDevice) : BluetoothViewModel() {

    private val _eqInfoRaw = MutableStateFlow<EqInfo?>(null)

    /**
     * EQ 信息流（唯一数据出口）。
     *
     * 这里**不做去重、也不做防抖**：设备回传是刷新界面的唯一依据，任何一次回传都要落到
     * 界面上；一旦被「内容与上次放行值相同」判掉，界面就会停在旧状态再也不动
     * （例如重置成全 0，而全 0 是出现过的值）。
     *
     * 需要去重的是「拖动进度条导致的频繁下发」，那在发送侧做 —— 见 [EqGainAdapter]
     * 连续拖动只在停手后发一次。
     */
    val eqInfo: StateFlow<EqInfo?> = _eqInfoRaw.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        getEqInfo()
    )

    private val btCallback = object : BTRcspEventCallback() {

        override fun onEqChange(device: BluetoothDevice?, eqInfo: EqInfo?) {
            if (BluetoothUtil.deviceEquals(this@EqModeViewModel.device, device)) {
                eqInfo?.let { info ->
                    _eqInfoRaw.value = info
                }
            }
        }
    }

    init {
        rcspController.addBTRcspEventCallback(btCallback)
    }

    override fun destroy() {
        rcspController.removeBTRcspEventCallback(btCallback)
        super.destroy()
    }

    fun isBanEqFunction(): Boolean = getDeviceInfo(device)?.isBanEq ?: false

    fun getEqInfo(): EqInfo? = getDeviceInfo(device)?.eqInfo

    /**
     * 刷新 EQ 信息：把本地缓存也推给界面。
     *
     * 必须推 [EqInfo.copy]：[_eqInfoRaw] 里存的就是 SDK 缓存的那个对象引用（SDK 把
     * 同一个对象先塞进 DeviceInfo 再回调 onEqChange），而 StateFlow 按引用去重，
     * 直接推原对象会被当成「值没变」静默丢弃，刷新就成了空操作。
     */
    fun refreshEqInfo() {
        getEqInfo()?.let { _eqInfoRaw.value = it.copy() } ?: syncEqMode()
    }

    fun syncEqMode() {
        rcspController.getEqInfo(device, BooleanResult(OP_SYNC_EQ_INFO))
    }

    fun setEqMode(mode: Int) {
        getEqInfo()?.let {
            val eqInfo = it.copy()
            eqInfo.mode = mode
            if (mode == EqInfo.MODE_CUSTOM) {
                //如果增益是0x7f时认为时切换到自定义模式
                val value = ByteArray(eqInfo.count)
                Arrays.fill(value, 0x7f.toByte())
                eqInfo.value = value
            }
            setEqMode(eqInfo)
        }
    }

    fun setEqMode(eqInfo: EqInfo) {
        if (eqInfo.mode != EqInfo.MODE_CUSTOM && eqInfo.mode == getEqInfo()?.mode) {
            _opResultMLD.value = OpResult(OP_SET_EQ_MODE, ErrorCode.ERR_NONE, "Success", eqInfo)
            return
        }
        JL_Log.d(tag, "setEqMode", "" + eqInfo)
        rcspController.configEqInfo(device, eqInfo, BooleanResult(OP_SET_EQ_MODE))
    }

    fun resetEqMode() {
        getEqInfo()?.let {
            if(it.mode != EqInfo.MODE_CUSTOM) return
            val eqInfo = it.copy()
            val value = ByteArray(eqInfo.count)
            Arrays.fill(value, 0.toByte())
            eqInfo.value = value
            setEqMode(eqInfo)
        }
    }

    @Suppress("UNCHECKED_CAST")
    class Factory(private val device: BluetoothDevice) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return EqModeViewModel(device) as T
        }
    }
}
