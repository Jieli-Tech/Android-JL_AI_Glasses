package com.jieli.ai.glasses.tool.device

import android.bluetooth.BluetoothDevice
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.jieli.ai.glasses.tool.ota.OTAManager
import com.jieli.ai.glasses.tool.usb.UsbManager
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.base.CommandBase
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspCallback
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.JL_Log

/**
 * RcspLinkGuard
 *
 * RCSP 链路健康兜底（静默链路看门狗）。
 *
 * 现场问题：手机蓝牙开关一次后，SPP socket 重连“成功”，但设备一个字节都不回 —— App 发出的命令
 * 全部以 `SUB_ERR_SEND_TIMEOUT(0x3007)` 结束，AI 翻译、U 盘导入等所有功能一起失效。根因已在 SDK
 * 的 [com.jieli.bluetooth.impl.BluetoothSpp] 修复（蓝牙关闭时补发 DISCONNECT，重连重新走鉴权），
 * 本类是不依赖 SDK 版本的第二道防线：连续多次“等设备回复超时”说明链路已经名存实亡，主动断开再
 * 重连一次，让 RCSP 重新握手。
 *
 * 判定刻意保守：只有**连续** [TIMEOUT_THRESHOLD] 次超时（中间收到任何设备数据/其它错误都会清零）
 * 才动手；OTA 与 U 盘同步期间让路；每次重连有冷却与次数上限，避免设备真坏了之后无限断开重连。
 */
object RcspLinkGuard {

    private const val TAG = "RcspLinkGuard"

    /**
     * 连续多少次「等设备回复超时」才认为链路已死
     *
     * 单条命令 SDK 内部会重发 3 次（约 3s），8 次连续超时意味着至少几十秒没有任何回包，正常业务
     * （包括设备忙）不会到这一步。
     */
    private const val TIMEOUT_THRESHOLD = 8

    /**
     * 相邻两次超时的最大间隔
     *
     * 超过就重新计数：零散超时（弱信号、设备偶发卡顿）不能累计成一次误判。
     */
    private const val TIMEOUT_WINDOW_MS = 20_000L

    /**
     * 两次自动重连之间的冷却时间
     */
    private const val RECOVER_COOLDOWN_MS = 60_000L

    /**
     * 冷却窗口内允许自动重连的次数上限
     *
     * 超过说明断开重连也救不回来（通常是设备死机），不再打扰用户，等其手动处理。
     */
    private const val MAX_RECOVER_COUNT = 2

    /**
     * 重连次数的统计窗口
     */
    private const val RECOVER_RESET_WINDOW_MS = 10 * 60_000L

    /**
     * 主动断开后等多久再回连
     *
     * 必须等 SDK 把 socket、设备状态与待回复命令收拾干净，立刻连会被旧状态挡住。
     */
    private const val RECONNECT_DELAY_MS = 1_500L

    private val mainHandler = Handler(Looper.getMainLooper())

    private var rcspController: RCSPController? = null

    /**
     * 连续超时计数（收到任何设备数据或连接状态变化都会清零）
     */
    private var consecutiveTimeout = 0

    private var lastTimeoutAt = 0L

    private var lastRecoverAt = 0L

    private var recoverCount = 0

    private var isRecovering = false

    /**
     * 初始化并注册回调
     *
     * 必须在 `RCSPController.init` 之后调用（构造期取实例会抛），由 `GlassesApplication.initSDK()`
     * 统一调用。重复调用无副作用。
     */
    fun init() {
        if (rcspController != null) return
        rcspController = RCSPController.getInstance()
        rcspController?.registerOnRcspCallback(rcspCallback)
        JL_Log.d(TAG, "init", "rcsp link guard installed.")
    }

    private fun onSendTimeout(device: BluetoothDevice?) {
        val usedDevice = rcspController?.usingDevice ?: return
        if (device != null && !BluetoothUtil.deviceEquals(device, usedDevice)) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastTimeoutAt > TIMEOUT_WINDOW_MS) {
            consecutiveTimeout = 0
        }
        lastTimeoutAt = now
        consecutiveTimeout++
        if (consecutiveTimeout < TIMEOUT_THRESHOLD) return
        recover(usedDevice)
    }

    private fun recover(device: BluetoothDevice) {
        if (isRecovering) return
        val controller = rcspController ?: return
        if (!BluetoothUtil.isBluetoothEnable()) {
            resetCounters()
            return
        }
        if (OTAManager.isRunning || UsbManager.isSyncing()) {
            JL_Log.i(
                TAG, "recover",
                "busy(ota=${OTAManager.isRunning}, usbSync=${UsbManager.isSyncing()}), skip."
            )
            resetCounters()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastRecoverAt > RECOVER_RESET_WINDOW_MS) {
            recoverCount = 0
        }
        if (now - lastRecoverAt < RECOVER_COOLDOWN_MS) {
            JL_Log.i(TAG, "recover", "cooling down, skip. elapsed=${now - lastRecoverAt}ms")
            resetCounters()
            return
        }
        if (recoverCount >= MAX_RECOVER_COUNT) {
            JL_Log.w(
                TAG, "recover",
                "already recovered $recoverCount times, give up. device may be hung, need restart."
            )
            resetCounters()
            return
        }
        recoverCount++
        lastRecoverAt = now
        isRecovering = true
        resetCounters()
        JL_Log.w(
            TAG, "recover",
            "rcsp link is silent($TIMEOUT_THRESHOLD consecutive timeouts), force reconnect. " +
                    "device=${device.address}"
        )
        controller.btOperation.disconnectBtDevice(device)
        mainHandler.postDelayed({ reconnect(device) }, RECONNECT_DELAY_MS)
    }

    private fun reconnect(device: BluetoothDevice) {
        isRecovering = false
        val controller = rcspController ?: return
        if (!BluetoothUtil.isBluetoothEnable()) return
        if (controller.btOperation.isConnectedDevice(device)) {
            JL_Log.i(TAG, "reconnect", "device is already connected, skip.")
            return
        }
        val ret = controller.btOperation.connectBtDevice(device)
        JL_Log.i(TAG, "reconnect", "ret=$ret, device=${device.address}")
    }

    private fun resetCounters() {
        consecutiveTimeout = 0
        lastTimeoutAt = 0L
    }

    private val rcspCallback = object : OnRcspCallback() {

        override fun onRcspInit(device: BluetoothDevice?, code: Int) {
            super.onRcspInit(device, code)
            if (code == ErrorCode.ERR_NONE) resetCounters()
        }

        override fun onConnectStateChange(device: BluetoothDevice?, status: Int) {
            super.onConnectStateChange(device, status)
            if (status == StateCode.CONNECTION_OK ||
                status == StateCode.CONNECTION_DISCONNECT ||
                status == StateCode.CONNECTION_FAILED
            ) {
                resetCounters()
            }
        }

        override fun onRcspCommand(device: BluetoothDevice?, command: CommandBase<*, *>?) {
            super.onRcspCommand(device, command)
            //设备主动发命令＝链路活着
            resetCounters()
        }

        override fun onRcspDataCmd(device: BluetoothDevice?, dataCmd: CommandBase<*, *>?) {
            super.onRcspDataCmd(device, dataCmd)
            resetCounters()
        }

        override fun onRcspError(device: BluetoothDevice?, error: BaseError?) {
            super.onRcspError(device, error)
            if (error != null && error.subCode == ErrorCode.SUB_ERR_SEND_TIMEOUT) {
                onSendTimeout(device)
            } else {
                //设备回了错误包也算活着；其它错误交给业务处理
                resetCounters()
            }
        }
    }
}
