package com.jieli.ai.glasses.ui.glasses

import com.jieli.ai.glasses.data.model.device.FunctionID
import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice

/**
 * OnGlassesCtrlActionListener
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/5
 * note: 眼镜控制视图管理器的操作回调
 */
interface OnGlassesCtrlActionListener {

    /**
     * 显示加载对话框
     */
    fun onShowLoading(content: String?)

    /**
     * 隐藏加载对话框
     */
    fun onDismissLoading()

    /**
     * 显示历史设备列表
     */
    fun onShowHistoryList()

    /**
     * 重连设备
     */
    fun onReconnectDevice(history: HistoryBluetoothDevice)

    /**
     * 跳转到设备设置页面
     */
    fun onNavigateToDeviceSettings()

    /**
     * 跳转到EQ模式页面
     */
    fun onNavigateToEqMode()

    /**
     * 跳转到多音量页面
     */
    fun onNavigateToMultiVolume()

    /**
     * 显示搜索配对设备对话框
     */
    fun onShowPairDeviceDialog()

    /**
     * 显示AI录音引导对话框
     */
    fun onShowAIRecordingGuide()

    /**
     * 功能项点击
     */
    fun onFunctionClick(functionId: FunctionID)
}
