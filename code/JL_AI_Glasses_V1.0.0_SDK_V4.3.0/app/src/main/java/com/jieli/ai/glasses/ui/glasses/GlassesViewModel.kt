package com.jieli.ai.glasses.ui.glasses

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.media.AudioManager
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.jieli.ai.glasses.data.model.device.FunctionData
import com.jieli.ai.glasses.data.model.device.PowerInfo
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.tool.ai.AIFeatureCoordinator
import com.jieli.ai.glasses.tool.bluetooth.BluetoothHelper
import com.jieli.ai.glasses.tool.chat.AIChatManager
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.tool.device.DeviceDataCleaner
import com.jieli.ai.glasses.tool.usb.UsbManager
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.util.PermissionUtil
import com.jieli.ai.glasses.util.PhoneNumberUtil
import com.jieli.bluetooth.bean.av.RecordAudioSettings
import com.jieli.bluetooth.bean.av.RecordVideoSettings
import com.jieli.bluetooth.bean.av.RecordingAudioState
import com.jieli.bluetooth.bean.av.RecordingVideoState
import com.jieli.bluetooth.bean.av.ResourceMessage
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.command.av.AudioVideoCtrlCmd
import com.jieli.bluetooth.bean.configuration.BaseDeviceCfg
import com.jieli.bluetooth.bean.configuration.TwsHeadsetConfiguration
import com.jieli.bluetooth.bean.device.DevBroadcastMsg
import com.jieli.bluetooth.bean.device.eq.EqInfo
import com.jieli.bluetooth.bean.device.status.BatteryInfo
import com.jieli.bluetooth.bean.device.voice.VolumeInfo
import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice
import com.jieli.bluetooth.bean.response.ADVInfoResponse
import com.jieli.bluetooth.constant.AttrAndFunCode
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.impl.rcsp.av.AudioVideoCtrlImpl
import com.jieli.bluetooth.interfaces.IActionCallback
import com.jieli.bluetooth.interfaces.OnReconnectHistoryRecordListener
import com.jieli.bluetooth.interfaces.rcsp.av.OnAudioVideoEventCallback
import com.jieli.bluetooth.interfaces.rcsp.av.OnRecordingStateCallback
import com.jieli.bluetooth.interfaces.rcsp.callback.BTRcspEventCallback
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.CHexConver
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bluetooth.utils.TwsUtil
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Arrays

/**
 * GlassesViewModel
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/18
 * note: 眼镜功能逻辑实现
 */
class GlassesViewModel : BluetoothViewModel() {

    companion object {

        /**
         * 停止状态
         */
        const val STATE_STOP = 0

        /**
         * 开始状态
         */
        const val STATE_START = 1

        /**
         * 录制状态
         */
        const val STATE_RECORDING = 2

        /**
         * 暂停状态
         */
        const val STATE_PAUSE = 3

        /**
         * 录音中途被连接中断打断（非"开启录音失败"，见 [startAIRecording]）
         */
        const val STATE_INTERRUPTED = 4

        private const val DEVICE_MAX_VOL = 16

        /**
         * EQ 模式命令的 ack 超时：设备迟迟不回应时放行排队中的点击，避免后续操作被堵死
         */
        private const val EQ_MODE_ACK_TIMEOUT = 1_500L
    }


    private val configKit = ConfigKit.getInstance()

    /**
     * USB 单例懒取：它在 `GlassesApplication.initSDK()` 里初始化，VM 构造时不一定已经就绪
     */
    private val usbManager by lazy { UsbManager.getInstance(getContext()) }

    private var avCtrlImpl: AudioVideoCtrlImpl? = null

    /**
     * 设备AI对话管理器（随设备连接创建/销毁，响应设备侧 AI对话触发）
     */
    private var aiChatManager: AIChatManager? = null

    private val _historyCtrlMLD = MutableLiveData<StateResult<HistoryBluetoothDevice>>()
    private val _functionDataMLD = MutableLiveData<FunctionData>()

    private val _aiRecordingSMLD = MutableLiveData<StateResult<Any>>()

    private var isStopAdvStream = false

    @Volatile
    private var sessionId = 0

    /**
     * 本轮录音是否由本页发起（[startAIRecording]）
     *
     * 设备每秒都会广播一次录制状态（见 [onRecordingAudioStateChange]），其中只有一路能拿到 SDK
     * 的 1s 时长心跳 —— 就是发起方注册的那份回调。本页发起的走自己的回调，别的发起方（AI 对话的
     * `start_audio_record` 工具）占着流程时只能吃设备广播，用本标记区分，免得同一秒的事件重放两遍。
     */
    private var isSelfRecordingFlow = false

    /**
     * 本轮录音是否已经收到设备的「已在录」确认（[OnRecordingStateCallback.onStart] / `onProgress`）
     *
     * 用来把「开启录音失败」和「录到一半连接断了」分开。SDK 的 `AudioVideoCtrlImpl` 在整个录制
     * 会话期间都留着 `recordingStateWrapper`，连接一断就无条件拿它投一次
     * `postRecordingError("onConnectStateChange", SUB_ERR_REMOTE_DEVICE_DISCONNECT)`，
     * 而回调里带的 op 仍是 `OP_START_AUDIO_RECORDING` —— 照单全收就会把「录了 7 秒后设备掉线」
     * 报成「开启AI录音失败」。设备端录音是离线能力，断开只是本机看不见了，不是没录成。
     */
    private var recordStartConfirmed = false

    /**
     * 设备广播路径上「上一拍是否在录」
     *
     * 设备**没在录的时候也会回状态**：最典型的是每次 `syncRecordingAudioState` 的应答
     * （实测 `sessionID=0, state=STATE_STOP, duration=0`）。那不是"录完了"，是"本来就没在录" ——
     * 照收尾上报会让眼镜页弹一句"录音已保存至眼镜"（一进页面就看到，见 [consumeRecordStopNotice]）。
     * 只有「上一拍在录、这一拍不在录」才算真的收尾。
     */
    private var deviceBroadcastRecording = false

    /**
     * 已经提示过的那次录音收尾（按实例比对，见 [consumeRecordStopNotice]）
     */
    private var notifiedRecordStop: StateResult<Any>? = null

    /**
     * 最近一次已知的录制时长（秒）
     *
     * 眼镜页每次回到前台都会重新同步录制状态（[GlassesCtrlViewManager.updateAIRecordUI]），没有它
     * 就只能拿 0 去铺，标题会先闪一下 00:00 再跳到真实值。
     */
    var recordingDuration = 0
        private set

    /**
     * EQ 模式下发的"在飞"目标（已下发、等 ack 确认）
     */
    private var inFlightEqMode: Int? = null

    /**
     * 在飞期间用户的最新一次点击目标：ack 回来后补发，实现连点"最后一击为准"
     */
    private var queuedEqMode: Int? = null

    private var eqModeTimeoutJob: Job? = null

    private val btCallback = object : BTRcspEventCallback() {

        override fun onConnection(device: BluetoothDevice?, status: Int) {
            if (status != StateCode.CONNECTION_CONNECTING) {
                isStopAdvStream = false
                if (status != StateCode.CONNECTION_OK) {
                    // 断连后清掉 EQ 在飞/排队状态，否则下次连接后点击会被旧的 in-flight 一直挡掉
                    resetEqModeQueue()
                }
                device?.let {
                    if (status == StateCode.CONNECTION_OK) {
                        initAVCtrlImpl(it)
                        initAIChatManager(it)
                        // 切换历史记录时，目标设备的 A2DP 往往还保持着连接，不会再有 A2DP 连接事件
                        switchA2dpActivityDevice(it)
                    } else {
                        releaseAVCtrlImpl(it)
                        releaseAIChatManager(it)
                    }
                }
            }
        }

        override fun onA2dpStatus(device: BluetoothDevice?, status: Int) {
            // 首次连接时 A2DP 晚于 RCSP 连接成功，CONNECTION_OK 那一刻切换会因"目标不在已连接列表"失败，这里补一次
            if (status == BluetoothProfile.STATE_CONNECTED) {
                switchA2dpActivityDevice(device)
            }
        }

        override fun onHistoryBluetoothDeviceChange(op: Int, historyDevice: HistoryBluetoothDevice?) {
            // 只有"从配对历史中删除"才清数据: 新增/更新不影响已有记录
            if (op != HistoryBluetoothDevice.OP_DELETE) return
            historyDevice?.let {
                DeviceDataCleaner.clearDeviceData(getContext(), it)
                _historyCtrlMLD.value = StateResult(
                    OP_REMOVE_HISTORY,
                    StateResult.STATE_STOP,
                    ErrorCode.ERR_NONE,
                    data = it
                )
            }
        }

        override fun onEqChange(device: BluetoothDevice?, eqInfo: EqInfo?) {
            device?.let {
                if (isUsingDevice(it)) { //只处理正在操作的设备
                    eqInfo?.let { info ->
                        _functionDataMLD.value = FunctionData(it, OP_SYNC_EQ_INFO, info)
                    }
                }
            }
        }

        override fun onVolumeChange(device: BluetoothDevice?, volume: VolumeInfo?) {
            device?.let {
                if (isUsingDevice(it)) { //只处理正在操作的设备
                    volume?.let { info ->
                        JL_Log.d(tag, "onVolumeChange", "volume : $info")
                        _functionDataMLD.value = FunctionData(it, OP_SYNC_VOLUME_INFO, info)
                    }
                }
            }
        }

        override fun onBatteryChange(device: BluetoothDevice?, batteryInfo: BatteryInfo?) {
            device?.let {
                if (isUsingDevice(it)) { //只处理正在操作的设备
                    batteryInfo?.let { info ->
                        _functionDataMLD.value =
                            FunctionData(it, OP_SYNC_BATTERY_INFO, PowerInfo(info.battery))
                    }
                }
            }
        }

        override fun onDeviceBroadcast(device: BluetoothDevice?, broadcast: DevBroadcastMsg?) {
            device?.let {
                if (isUsingDevice(it)) { //只处理正在操作的设备
                    if (!isStopAdvStream) {
                        isStopAdvStream = true
                        broadcast?.let { advInfo ->
                            val power =
                                if (advInfo.leftDeviceQuantity > 0 && advInfo.rightDeviceQuantity > 0) {
                                    advInfo.leftDeviceQuantity.coerceAtMost(advInfo.rightDeviceQuantity)
                                } else if (advInfo.leftDeviceQuantity > 0) {
                                    advInfo.rightDeviceQuantity
                                } else {
                                    advInfo.leftDeviceQuantity
                                }
                            val isCharging = advInfo.isLeftCharging || advInfo.isRightCharging
                            _functionDataMLD.value = FunctionData(
                                it, OP_SYNC_BATTERY_INFO,
                                PowerInfo(power, isCharging)
                            )
                        }
                        rcspController.controlAdvBroadcast(it, false, null)
                    }
                }
            }
        }

        override fun onDeviceSettingsInfo(
            device: BluetoothDevice?,
            mask: Int,
            dataInfo: ADVInfoResponse?
        ) {
            device?.let {
                if (isUsingDevice(it)) { //只处理正在操作的设备
                    if (CHexConver.readBitValue(mask, AttrAndFunCode.ADV_TYPE_BATTERY_QUANTITY)) {
                        dataInfo?.let { advInfo ->
                            val power =
                                if (advInfo.leftDeviceQuantity > 0 && advInfo.rightDeviceQuantity > 0) {
                                    advInfo.leftDeviceQuantity.coerceAtMost(advInfo.rightDeviceQuantity)
                                } else if (advInfo.leftDeviceQuantity > 0) {
                                    advInfo.rightDeviceQuantity
                                } else {
                                    advInfo.leftDeviceQuantity
                                }
                            val isCharging = advInfo.isLeftCharging || advInfo.isRightCharging
                            _functionDataMLD.value = FunctionData(
                                it, OP_SYNC_BATTERY_INFO,
                                PowerInfo(power, isCharging)
                            )
                        }
                    }
                }
            }
        }
    }

    val historyCtrlMLD: LiveData<StateResult<HistoryBluetoothDevice>>
        get() = _historyCtrlMLD

    val functionDataMLD: LiveData<FunctionData>
        get() = _functionDataMLD

    val aiRecordingSMLD: LiveData<StateResult<Any>>
        get() = _aiRecordingSMLD

    /**
     * 这次收到的录音收尾状态是否**还没提示过**（true = 该弹一次提示，并就地记为已提示）
     *
     * LiveData 会把最后一个值**重放**给新注册的观察者，而眼镜页每次重建视图（切 Tab 回来）都会重新
     * `observe` 一次 —— 直接用状态驱动「录音已保存至眼镜」这类提示，就会每次回到本页都重弹一遍。
     * ViewModel 每次真收尾都发**新实例**，所以按实例去重即可；标记放在 ViewModel 而不是 Fragment，
     * 才能跨视图重建生效。
     *
     * 注意只拦「提示」：UI 复位（收起录制态）仍然每次都做，否则重放时界面会停在录制中。
     *
     * @param state [aiRecordingSMLD] 回调收到的收尾状态
     */
    fun consumeRecordStopNotice(state: StateResult<Any>): Boolean {
        if (notifiedRecordStop === state) return false
        notifiedRecordStop = state
        return true
    }

    /**
     * **眼镜页口径**：USB 在线（固件报 USB 主机在位 + 本机认到过那个盘）
     *
     * 转发 [UsbManager.usbOnlineMLD]，**不含设备模式**：切出相册页会把设备切回蓝牙模式，但线还插着，
     * 这盏灯不该跟着灭——它表达的是「可以用 U 盘导文件」。曾经转发的是相册页那套「能不能读盘」的口径
     * （要求 PC 从机模式），结果一离开相册页灯就再也不亮。
     *
     * 但**要叠上「本机认到过那个盘」**：固件那个值只说明 USB 口有连接，眼镜作 host 插 U 盘、或用
     * USB 线连别的手机，它同样报在线，而那时本机根本读不到盘。**与相册页的
     * [UsbManager.galleryUsbReadableMLD] 是两套独立口径，别混用。**
     */
    val usbOnlineMLD: LiveData<Boolean>
        get() = usbManager.usbOnlineMLD

    /**
     * USB 在线状态（取 [usbOnlineMLD] 的当前值）
     *
     * 视图重建时用它补一次初值：粘性 LiveData 的首次回调发生在视图建好之前，那会儿还没有视图可点。
     */
    fun isUsbOnline(): Boolean = usbManager.usbOnlineMLD.value == true

    init {
        rcspController.addBTRcspEventCallback(btCallback)
    }

    override fun destroy() {
        releaseAVCtrlImpl(null)
        releaseAIChatManager(null)
        rcspController.removeBTRcspEventCallback(btCallback)
        super.destroy()
    }

    fun isNeedAIRecordingGuide(): Boolean {
        return configKit.isNeedFunctionGuide(ConfigKit.FUNC_AI_RECORDING)
    }

    fun setNeedAIRecordingGuide(need: Boolean) {
        configKit.setNeedFunctionGuide(ConfigKit.FUNC_AI_RECORDING, need)
    }


    /* ---------------------------------------------------- *
     * 蓝牙管理功能
     * ---------------------------------------------------- */

    fun fastConnect() {
        //Android 12+ 扫描只依赖 BLUETOOTH_SCAN，定位权限缺失不该阻断快速回连
        if (PermissionUtil.isConnectBtPermissionGrant(getContext())
            && PermissionUtil.isScanBtPermissionGrant(getContext())
            && (!PermissionUtil.isBtScanNeedsLocation()
                    || PermissionUtil.isLocationPermissionGrant(getContext()))
        ) {
            rcspController.fastConnect()
        }
    }

    fun getHistoryList(): List<HistoryBluetoothDevice> =
        rcspController.historyBluetoothDeviceList ?: emptyList()

    fun getCurrentHistory(): HistoryBluetoothDevice? {
        return getUsingDevice()?.let {
            rcspController.findHistoryBluetoothDevice(it.address)
        } ?: run {
            getHistoryList().let { list ->
                if (list.isEmpty()) {
                    null
                } else {
                    list.first()
                }
            }
        }
    }

    fun reconnectHistory(history: HistoryBluetoothDevice) {
        if (_historyCtrlMLD.value?.state == StateResult.STATE_WORKING) {
            return
        }
        //先停旧任务再置 WORKING：stopReconnect() 会同步回调旧任务的 onFailed，
        //放在置 WORKING 之后会把刚写入的状态覆盖成 STOP
        if (rcspController.bluetoothManager.isReconnecting) {
            rcspController.bluetoothManager.stopReconnect()
        }
        _historyCtrlMLD.value = StateResult(
            OP_RECONNECT_HISTORY, StateResult.STATE_WORKING,
            ErrorCode.ERR_NONE, data = history
        )
        rcspController.connectHistoryBtDevice(
            history, 45 * 1000,
            object : OnReconnectHistoryRecordListener {
                override fun onSuccess(history: HistoryBluetoothDevice?) {
                    _historyCtrlMLD.value = StateResult(
                        OP_RECONNECT_HISTORY, StateResult.STATE_STOP,
                        ErrorCode.ERR_NONE, data = history
                    )
                }

                override fun onFailed(history: HistoryBluetoothDevice?, error: BaseError?) {
                    //stopReconnect() 是用 ERR_NONE 回调 onFailed 的：SDK 只表示「任务被主动停止」，
                    //并不代表连接成功。原样存成成功码会让 GlassesFragment 跳过 UI 复位，
                    //界面就永远停在「连接中」（打开配对框抢占回连时必现）。
                    val isCanceled = error == null || error.subCode == ErrorCode.ERR_NONE
                    _historyCtrlMLD.value = StateResult(
                        OP_RECONNECT_HISTORY, StateResult.STATE_STOP,
                        if (isCanceled) ErrorCode.SUB_ERR_OPERATION_CANCEL
                        else (error?.subCode ?: ErrorCode.ERR_UNKNOWN),
                        error?.message, data = history
                    )
                    //主动取消不能再触发 TWS 重连，否则刚停掉的任务会被重新拉起
                    if (isCanceled) return
                    history?.let {
                        BluetoothUtil.getRemoteDevice(it.address)?.let { device ->
                            if (TwsUtil.isTwsProduct(it.chipType)) { //TWS耳机类型增加重试连接
                                BluetoothHelper.connectDevice(rcspController, device, it.type)
                            }
                        }
                    }
                }
            })
    }


    fun removeHistory(history: HistoryBluetoothDevice) {
        if (_historyCtrlMLD.value?.state == StateResult.STATE_WORKING) {
            return
        }
        _historyCtrlMLD.value = StateResult(
            OP_REMOVE_HISTORY,
            StateResult.STATE_WORKING,
            ErrorCode.ERR_NONE,
            data = history
        )
        rcspController.removeHistoryBtDevice(history, object :
            IActionCallback<HistoryBluetoothDevice> {
            override fun onSuccess(message: HistoryBluetoothDevice?) {
                _historyCtrlMLD.value = StateResult(
                    OP_REMOVE_HISTORY,
                    StateResult.STATE_STOP,
                    ErrorCode.ERR_NONE,
                    data = message
                )
            }

            override fun onError(error: BaseError?) {
                _historyCtrlMLD.value = StateResult(
                    OP_REMOVE_HISTORY,
                    StateResult.STATE_STOP,
                    error?.subCode ?: ErrorCode.ERR_UNKNOWN,
                    error?.message,
                    data = history
                )
            }
        })
    }

    fun switchConnectedDevice(device: BluetoothDevice?) {
        if (isConnected(device)) {
            rcspController.switchConnectedDevice(device)
            return
        }
        notifyDeviceIsDisconnected(OP_SWITCH_DEVICE)
    }

    /* ---------------------------------------------------- *
     * RCSP功能 - EQ调整
     * ---------------------------------------------------- */

    fun syncEqMode(device: BluetoothDevice? = getUsingDevice()) {
        device?.let {
            rcspController.getEqInfo(it, BooleanResult(OP_SYNC_EQ_INFO))
        } ?: run {
            notifyDeviceIsDisconnected(OP_SYNC_EQ_INFO)
        }
    }

    /**
     * 设置音效模式。
     *
     * 同一时刻只允许一条 EQ 命令在飞，连点只保留"最后一击"：设备对"预设模式 + 增益"只认
     * 模式（增益会被自己的预设表覆盖），极快连点会在几毫秒内连发多条不同模式，而设备
     * 只上报最后一条的状态，用户看到的就是"点的模式和亮的模式不一致"。确认（命令 ack）
     * 或超时后，再把最后一次点击的目标补发出去。
     */
    fun setEqMode(device: BluetoothDevice? = getUsingDevice(), mode: Int) {
        if (null == device) {
            notifyDeviceIsDisconnected(OP_SET_EQ_MODE)
            return
        }
        if (mode == inFlightEqMode) {
            // 目标已经在飞，不重发；同时作废队列里更早的意图（用户最后一击就是当前在飞的这个）
            queuedEqMode = null
            return
        }
        if (mode != EqInfo.MODE_CUSTOM && mode == getDeviceInfo(device)?.eqInfo?.mode) {
            // 设备已在该模式：不必下发，直接回成功（与详情页 EqModeViewModel 语义一致）
            _opResultMLD.value = OpResult(OP_SET_EQ_MODE, ErrorCode.ERR_NONE, "Success", null)
            return
        }
        if (inFlightEqMode != null) { // 有命令在飞：只留最后一击，等它 ack 后补发
            queuedEqMode = mode
            JL_Log.d(tag, "setEqMode", "queue mode=$mode, inFlight=$inFlightEqMode")
            return
        }
        sendEqMode(device, mode)
    }

    /* ---------------------------------------------------- *
     * RCSP功能 - 音量调节
     * ---------------------------------------------------- */

    fun isSupportSyncVolume(device: BluetoothDevice? = getUsingDevice()): Boolean {
        getDeviceInfo(device)?.let { deviceInfo ->
            return deviceInfo.isSupportVolumeSync
        }
        return false
    }

    fun isSupportMultiVolume(device: BluetoothDevice? = getUsingDevice()): Boolean {
        return rcspController.isSupportMultiVolume(device)
    }

    fun syncVolumeInfo(device: BluetoothDevice? = getUsingDevice()) {
        device?.let {
            getDeviceInfo(it)?.let { deviceInfo ->
                if (!isSupportMultiVolume(it) && deviceInfo.isSupportVolumeSync) { //支持音量同步，获取手机音量信息
                    val am = getContext().getSystemService(Context.AUDIO_SERVICE) as AudioManager?
                    am?.let { audioManager ->
                        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        val volumeInfo = VolumeInfo(max, current, deviceInfo.isSupportVolumeSync)
                        if (deviceInfo.maxVol != max) {
                            deviceInfo.maxVol = max
                        }
                        JL_Log.d(tag, "syncVolumeInfo", "volume : $volumeInfo")
                        _functionDataMLD.value =
                            FunctionData(it, OP_SYNC_VOLUME_INFO, volumeInfo)
                        return
                    }
                }
                rcspController.getCurrentVolume(it, BooleanResult(OP_SYNC_VOLUME_INFO))
                return
            }
        }
        notifyDeviceIsDisconnected(OP_SYNC_VOLUME_INFO)
    }

    fun adjustVolume(device: BluetoothDevice? = getUsingDevice(), volume: Int) {
        device?.let {
            getDeviceInfo(it)?.let { deviceInfo ->
                if (!isSupportMultiVolume(it) && deviceInfo.isSupportVolumeSync) { //支持音量同步，获取手机音量信息
                    val am = getContext().getSystemService(Context.AUDIO_SERVICE) as AudioManager?
                    am?.let { audioManager ->
                        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        val devVolMax =
                            if (deviceInfo.maxVol == 0) DEVICE_MAX_VOL else deviceInfo.maxVol
                        val targetMax = max.coerceAtLeast(devVolMax)
                        val setVole = volume.coerceAtMost(targetMax)
                        audioManager.setStreamVolume(
                            AudioManager.STREAM_MUSIC,
                            setVole,
                            AudioManager.FLAG_REMOVE_SOUND_AND_VIBRATE
                        )
                        JL_Log.d(
                            tag,
                            "adjustVolume",
                            "sync vol, set volume : $setVole, max : $max, devVolMax : $devVolMax"
                        )
                        rcspController.adjustVolume(it, setVole, BooleanResult(OP_SET_VOLUME))
                        _functionDataMLD.value =
                            FunctionData(
                                it,
                                OP_SYNC_VOLUME_INFO,
                                VolumeInfo(targetMax, setVole, deviceInfo.isSupportVolumeSync)
                            )
                        return
                    }
                }
                val maxVol = if (deviceInfo.maxVol == 0) DEVICE_MAX_VOL else deviceInfo.maxVol
                val setVole = volume.coerceAtMost(maxVol)
                JL_Log.d(tag, "adjustVolume", "set volume : $setVole, maxVol : $maxVol")
                rcspController.adjustVolume(it, setVole, BooleanResult(OP_SET_VOLUME))
                return
            }
        }
        notifyDeviceIsDisconnected(OP_SET_VOLUME)
    }

    /* ---------------------------------------------------- *
     * RCSP功能 - 同步电量
     * ---------------------------------------------------- */

    fun syncBatteryInfo(device: BluetoothDevice? = getUsingDevice()) {
        device?.let {
            getDeviceInfo(it)?.let { deviceInfo ->
                if (TwsUtil.isTwsProduct(deviceInfo.sdkType)) {
                    rcspController.getDeviceSettingsInfo(
                        it, 0x01 shl AttrAndFunCode.ADV_TYPE_BATTERY_QUANTITY,
                        RcspOpResult<ADVInfoResponse>(OP_SYNC_BATTERY_INFO)
                    )
                    return
                }
            }
            rcspController.getDevSysInfo(
                it,
                AttrAndFunCode.SYS_INFO_FUNCTION_PUBLIC.toInt(),
                0x01 shl AttrAndFunCode.SYS_INFO_ATTR_BATTERY.toInt(),
                BooleanResult(OP_SYNC_BATTERY_INFO)
            )
            return
        }
        notifyDeviceIsDisconnected(OP_SYNC_BATTERY_INFO)
    }

    /* ---------------------------------------------------- *
     * RCSP功能 - AI录音功能
     * ---------------------------------------------------- */

    fun isInCalling(device: BluetoothDevice? = getUsingDevice()): Boolean {
        val deviceInfo = getDeviceInfo(device) ?: return false
        return deviceInfo.phoneStatus == 1 || PhoneNumberUtil.isPhoneInCall(getContext())
    }

    fun isSupportAIRecording(device: BluetoothDevice? = getUsingDevice()): Boolean {
        if (device == null || !BluetoothUtil.deviceEquals(
                device,
                avCtrlImpl?.targetDevice
            )
        ) return false
        return avCtrlImpl?.isSupportRecordingAudio() ?: false
    }

    fun isAIRecording(device: BluetoothDevice? = getUsingDevice()): Boolean {
        if (device == null || !BluetoothUtil.deviceEquals(
                device,
                avCtrlImpl?.targetDevice
            )
        ) return false
        return avCtrlImpl?.isAudioRecording ?: return false
    }

    fun startAIRecording(
        device: BluetoothDevice? = getUsingDevice(),
        sessionID: Int = autoIncSessionID()
    ) {
        val requestOp = OP_START_AI_RECORD
        if (device == null || !BluetoothUtil.deviceEquals(
                device,
                avCtrlImpl?.targetDevice
            )
        ) {
            _aiRecordingSMLD.value = StateResult(
                requestOp, STATE_STOP,
                ErrorCode.SUB_ERR_PARAMETER, "Device is invalid. " +
                        "target Device : ${avCtrlImpl?.targetDevice}, device : $device"
            )
            return
        }

        avCtrlImpl?.let { avCtrl ->
            isSelfRecordingFlow = true
            recordStartConfirmed = false
            recordingDuration = 0
            avCtrl.startRecordingAudio(
                sessionID,
                null,
                object : OnRecordingStateCallback {
                    override fun onStart(op: Int, sessionID: Int, deviceNumber: Int?) {
                        recordStartConfirmed = true
                        recordingDuration = 0
                        _aiRecordingSMLD.value = StateResult(
                            requestOp, STATE_START,
                            ErrorCode.ERR_NONE, data = sessionID
                        )
                    }

                    override fun onProgress(op: Int, sessionID: Int, duration: Int) {
                        recordStartConfirmed = true
                        recordingDuration = duration
                        _aiRecordingSMLD.value = StateResult(
                            requestOp, STATE_RECORDING,
                            ErrorCode.ERR_NONE, data = duration
                        )
                    }

                    override fun onPause(op: Int, sessionID: Int, duration: Int) {
                        recordingDuration = duration
                        _aiRecordingSMLD.value = StateResult(
                            requestOp, STATE_PAUSE,
                            ErrorCode.ERR_NONE, data = duration
                        )
                    }

                    override fun onStop(op: Int, sessionID: Int, reason: Int) {
                        isSelfRecordingFlow = false
                        recordStartConfirmed = false
                        recordingDuration = 0
                        _aiRecordingSMLD.value = StateResult(
                            requestOp, STATE_STOP,
                            AudioVideoCtrlCmd.reason2ErrorCode(reason), data = reason
                        )
                    }

                    override fun onError(
                        op: Int,
                        sessionID: Int,
                        code: Int,
                        message: String?
                    ) {
                        // SDK 在连接断开时会用本流程的 op(OP_START_AUDIO_RECORDING) 投一次 onError，
                        // 所以不能照单全收成「开启录音失败」：只要已经确认在录了，这是「被连接中断」。
                        // 设备侧录音是离线能力，断开只意味着本机看不见了，设备那边往往还在录。
                        val interrupted = recordStartConfirmed &&
                                code == ErrorCode.SUB_ERR_REMOTE_DEVICE_DISCONNECT
                        isSelfRecordingFlow = false
                        recordStartConfirmed = false
                        recordingDuration = 0
                        _aiRecordingSMLD.value = StateResult(
                            requestOp,
                            if (interrupted) STATE_INTERRUPTED else STATE_STOP,
                            code, message, data = sessionID
                        )
                    }
                })
        }
    }

    fun stopAIRecording(device: BluetoothDevice? = getUsingDevice()) {
        if (device == null || !BluetoothUtil.deviceEquals(
                device,
                avCtrlImpl?.targetDevice
            )
        ) {
            _aiRecordingSMLD.value = StateResult(
                OP_STOP_AI_RECORD, STATE_STOP,
                ErrorCode.SUB_ERR_PARAMETER, "Device is invalid. " +
                        "target Device : ${avCtrlImpl?.targetDevice}, device : $device"
            )
            return
        }
        // 会话号取设备「正在录」的那一个：录音可能是 AI 对话的 start_audio_record 工具发起的
        // （本页没走过 startAIRecording），此时本页的 sessionId 还是旧值，照它下发设备只会回
        // RESULT_INVALID_PARAM（日志里表现为「[停止AI录音] 操作失败，Parameter error」）
        val recordingSessionID = avCtrlImpl?.recordingState?.sessionID ?: sessionId
        avCtrlImpl?.stopRecordingAudio(
            recordingSessionID, AudioVideoCtrlCmd.REASON_STOP,
            RcspOpResult(OP_STOP_AI_RECORD)
        )
    }

    /* ---------------------------------------------------- *
     * RCSP功能 - 录像功能
     * ---------------------------------------------------- */

    fun isSupportRecordingVideo(device: BluetoothDevice? = getUsingDevice()): Boolean {
        if (device == null || !BluetoothUtil.deviceEquals(
                device,
                avCtrlImpl?.targetDevice
            )
        ) return false
        return avCtrlImpl?.isSupportRecordingVideo() ?: false
    }

    /* ---------------------------------------------------- *
     * RCSP功能 - AI翻译功能
     * ---------------------------------------------------- */
    fun isSupportAITranslation(device: BluetoothDevice? = getUsingDevice()): Boolean {
        rcspController.getDeviceConfiguration(device)?.let { configuration ->
            if (configuration is TwsHeadsetConfiguration) {
                return configuration.isSupportTranslation
            } else if (configuration is BaseDeviceCfg) {
                return configuration.isSupportTranslation
            }
        }
        return false
    }

    /**
     * 用户确认进入 AI 翻译
     *
     * 翻译优先级高于 AI 对话：确认翻译模式后立即请求结束仍在进行的 AI 会话，
     * 避免翻译页真正下发 setMode 时撞上设备的「设备忙」（result=5）。
     * 真正的进入门禁在 TranslateViewModel.enterMode，这里只负责提前打断、少等一秒。
     */
    fun onTranslationModeConfirmed() {
        AIFeatureCoordinator.requestExitAIChat()
    }

    fun isBanIgnoringBatteryOptimizations(): Boolean =
        !configKit.isFunctionEnabled(ConfigKit.FUNC_IGNORING_BATTERY_OPTIMIZATIONS)

    fun setBanIgnoringBatteryOptimizations(enable: Boolean) {
        configKit.setFunctionEnabled(ConfigKit.FUNC_IGNORING_BATTERY_OPTIMIZATIONS, !enable)
    }

    /* ---------------------------------------------------- *
     * RCSP功能 - 手势设置功能
     * ---------------------------------------------------- */
    fun isSupportGestureSettings(device: BluetoothDevice? = getUsingDevice()): Boolean {
        /*rcspController.getDeviceConfiguration(device)?.let { configuration ->
            if (configuration is TwsHeadsetConfiguration) {
                return configuration.isSupportTws
            } else if (configuration is BaseDeviceCfg) {
                return configuration.isSupportTws
            }
        }*/
        // TODO: 暂时不支持手势设置功能；后续支持后，放开注释
        return false
    }

    /* ---------------------------------------------------- *
     * RCSP功能 - 日程提醒功能
     * ---------------------------------------------------- */

    fun isSupportScheduleReminders(device: BluetoothDevice? = getUsingDevice()): Boolean {
        val isSupportAIChat =
            (rcspController.getDeviceConfiguration(device) as? BaseDeviceCfg)?.isSupportAiChat
                ?: false
//        val isSupportRTC = getDeviceInfo(device)?.isRTCEnable ?: false
        //暂时认为支持AI对话，就支持日程提醒功能
        return isSupportAIChat
    }

    private fun sendEqMode(device: BluetoothDevice, mode: Int) {
        val deviceInfo = getDeviceInfo(device)
        if (null == deviceInfo) {
            notifyDeviceIsDisconnected(OP_SET_EQ_MODE)
            return
        }
        val eqInfo = deviceInfo.eqInfo?.copy() ?: EqInfo()
        eqInfo.mode = mode
        if (mode == EqInfo.MODE_CUSTOM) {
            //如果增益是0x7f时认为时切换到自定义模式
            val value = ByteArray(eqInfo.count)
            Arrays.fill(value, 0x7f.toByte())
            eqInfo.value = value
        }
        inFlightEqMode = mode
        startEqModeAckTimeout(device, mode)
        JL_Log.d(tag, "setEqMode", "send mode=$mode, queued=$queuedEqMode")
        rcspController.configEqInfo(
            device, eqInfo,
            BooleanResult(OP_SET_EQ_MODE, success = { d, _ -> onEqModeFinish(d ?: device, mode) })
        )
    }

    /**
     * 一条 EQ 命令结束（ack 或超时）：清在飞标记，并补发连点期间攒下的最后一个目标
     */
    private fun onEqModeFinish(device: BluetoothDevice, mode: Int) {
        if (inFlightEqMode != mode) return // 不是当前这条命令的确认（如超时后才回来的 ack），忽略
        eqModeTimeoutJob?.cancel()
        eqModeTimeoutJob = null
        inFlightEqMode = null
        val pending = queuedEqMode ?: return
        queuedEqMode = null
        if (pending == getDeviceInfo(device)?.eqInfo?.mode) return // 回传已经到达目标模式
        sendEqMode(device, pending)
    }

    /**
     * ack 兜底：设备迟迟不回应时别让后续点击永久堵在队列里
     */
    private fun startEqModeAckTimeout(device: BluetoothDevice, mode: Int) {
        eqModeTimeoutJob?.cancel()
        eqModeTimeoutJob = viewModelScope.launch {
            delay(EQ_MODE_ACK_TIMEOUT)
            JL_Log.w(tag, "setEqMode", "ack timeout, mode=$mode")
            onEqModeFinish(device, mode)
        }
    }

    /**
     * 清空 EQ 在飞/排队状态（断连时调用）
     */
    private fun resetEqModeQueue() {
        eqModeTimeoutJob?.cancel()
        eqModeTimeoutJob = null
        inFlightEqMode = null
        queuedEqMode = null
    }

    private fun notifyDeviceIsDisconnected(op: Int) {
        _opResultMLD.value = OpResult(op, ErrorCode.SUB_ERR_REMOTE_DEVICE_DISCONNECT)
    }

    /**
     * 把 A2DP 活动设备切到当前正在使用的设备
     *
     * SDK 里的自动切换（tryToChangeActivityDevice）被 BluetoothConstant.IS_CHANGE_ACTIVITY_DEVICE
     * 门控且默认关闭；多台设备同时保持 A2DP 连接时，仅重连 RCSP 不会改变出声设备，所以由业务侧显式切。
     * 注意 setActivityBluetoothDevice 内部只校验"目标设备在 A2DP 已连接列表里"，不校验它是否已经是
     * 活动设备；重复下发会让部分机型重新路由一次，因此这里先读当前活动设备做去重。
     */
    private fun switchA2dpActivityDevice(device: BluetoothDevice?) {
        if (device == null) return
        val btOp = rcspController.btOperation ?: return
        // 连接回调给的是 BLE 地址，A2DP 认的是经典地址，需先转换成设备缓存的 EDR 设备
        val edrDevice = btOp.getCacheEdrDevice(device) ?: device
        val usingDevice = getUsingDevice() ?: return
        val usingEdr = btOp.getCacheEdrDevice(usingDevice) ?: usingDevice
        if (!BluetoothUtil.deviceEquals(edrDevice, usingEdr)) return
        // 无权限/服务未就绪时读回 null，此时继续下发，失败会由 onA2dpStatus 再补一次
        if (BluetoothUtil.deviceEquals(btOp.getActivityBluetoothDevice(), edrDevice)) {
            JL_Log.d(tag, "switchA2dpActivityDevice", "already active, device : $edrDevice")
            return
        }
        val ret = btOp.setActivityBluetoothDevice(edrDevice)
        JL_Log.d(tag, "switchA2dpActivityDevice", "device : $edrDevice, ret : $ret")
    }

    private fun initAVCtrlImpl(device: BluetoothDevice) {
        releaseAVCtrlImpl(null)
        // 新连接：上一次连接里"在录"的判断不能带过来，否则重连后的第一拍空闲状态会被当成收尾
        deviceBroadcastRecording = false
        AudioVideoCtrlImpl.getInstance(rcspController.rcspOp, device).let {
            it.addOnAudioVideoEventCallback(avEventCallback)
            avCtrlImpl = it
            if (it.isSupportRecordingAudio) { //同步录音状态
                it.syncRecordingAudioState(null)
            }
        }
    }

    private fun releaseAVCtrlImpl(device: BluetoothDevice?) {
        avCtrlImpl?.let {
            if (device == null || BluetoothUtil.deviceEquals(it.targetDevice, device)) {
                it.removeOnAudioVideoEventCallback(avEventCallback)
                it.destroy()
                avCtrlImpl = null
            }
        }
    }

    private fun initAIChatManager(device: BluetoothDevice) {
        releaseAIChatManager(null)
        AIChatManager.getInstance(device).also {
            if (it.isSupportAIChat()) {
                JL_Log.d(tag, "initAIChatManager", "create for $device")
                aiChatManager = it
            } else {
                JL_Log.d(
                    tag,
                    "initAIChatManager",
                    "Device($device) does not support AI conversation functionality."
                )
                it.destroy()
            }
        }
    }

    private fun releaseAIChatManager(device: BluetoothDevice?) {
        aiChatManager?.let {
            if (device == null || BluetoothUtil.deviceEquals(it.device, device)) {
                JL_Log.d(tag, "releaseAIChatManager", "destroy")
                it.destroy()
                aiChatManager = null
            }
        }
    }

    private fun autoIncSessionID(): Int {
        var id = sessionId
        id = (id + 1) % 256
        sessionId = id.also {
            JL_Log.d(tag, "autoIncSessionID", "sessionId = ${CommonUtil.formatInt(it)}")
        }
        return id
    }

    private val avEventCallback = object : OnAudioVideoEventCallback {

        override fun onResourceMessageChange(
            device: BluetoothDevice,
            resource: ResourceMessage
        ) {
            _functionDataMLD.value =
                FunctionData(device, OP_NOTIFY_RESOURCE_MESSAGE, resource)
        }

        override fun onRecordVideoSettingsChange(
            device: BluetoothDevice,
            settings: RecordVideoSettings
        ) {
            _functionDataMLD.value =
                FunctionData(device, OP_READ_VIDEO_RECORDING_SETTINGS, settings)
        }

        override fun onRecordingVideoStateChange(
            device: BluetoothDevice,
            state: RecordingVideoState
        ) {

        }

        override fun onRecordAudioSettingsChange(
            device: BluetoothDevice,
            settings: RecordAudioSettings
        ) {

        }

        override fun onRecordingAudioStateChange(
            device: BluetoothDevice,
            state: RecordingAudioState
        ) {
            // 本页发起的流程：时长与收尾都由 startAIRecording 的回调负责，别重放一遍
            if (isSelfRecordingFlow) return
            avCtrlImpl?.let {
                if (!it.isAudioRecording && state.isRecording) {
                    // 设备自主开录（设备按键）：接管流程，之后由 SDK 的 1s 心跳喂时长
                    sessionId = state.sessionID
                    startAIRecording(getUsingDevice(), state.sessionID)
                    return@let
                }
                val recording = state.isRecording
                // 「本来就没在录」不是收尾：设备空闲时也会回状态（最典型的是 syncRecordingAudioState
                // 的应答），照 STOP 上报会让眼镜页一进页面就弹"录音已保存至眼镜"（见 deviceBroadcastRecording）
                if (!recording && !deviceBroadcastRecording) return@let
                deviceBroadcastRecording = recording
                // 流程被别的发起方占着（AI 对话的 start_audio_record 工具）：设备每秒都在推新时长，
                // 直接转给眼镜页 —— 否则本页只会停在进入时的那一帧
                recordingDuration = if (recording) state.duration else 0
                _aiRecordingSMLD.value = StateResult(
                    OP_START_AI_RECORD,
                    if (recording) STATE_RECORDING else STATE_STOP,
                    ErrorCode.ERR_NONE,
                    data = if (recording) state.duration else state.sessionID
                )
            }
        }
    }

}