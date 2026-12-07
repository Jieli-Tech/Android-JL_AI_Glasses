package com.jieli.ai.glasses.ui.glasses

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import androidx.core.os.bundleOf
import androidx.core.util.Consumer
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.model.device.DeviceConnection
import com.jieli.ai.glasses.data.model.device.FunctionID
import com.jieli.ai.glasses.data.model.device.PowerInfo
import com.jieli.ai.glasses.data.model.history.HistoryDevice
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.databinding.FragmentGlassesBinding
import com.jieli.ai.glasses.databinding.ViewNoneGlassesBinding
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIAuthGate
import com.jieli.ai.glasses.ui.MainActivity
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.eq.EqModeFragment
import com.jieli.ai.glasses.ui.function.camera.CameraSettingsFragment
import com.jieli.ai.glasses.ui.function.gesture.GestureSettingsFragment
import com.jieli.ai.glasses.ui.function.schedule.ScheduleRemindersFragment
import com.jieli.ai.glasses.ui.function.translation.language.SelectLanguageFragment
import com.jieli.ai.glasses.ui.settings.DeviceSettingsFragment
import com.jieli.ai.glasses.ui.volume.MultiVolumeFragment
import com.jieli.ai.glasses.ui.widget.dialog.AIRecodingGuideDialog
import com.jieli.ai.glasses.ui.widget.dialog.SelectTranslationModeDialog
import com.jieli.ai.glasses.ui.widget.dialog.TipsDialog
import com.jieli.ai.glasses.ui.widget.dialog.history.HistoryListDialog
import com.jieli.ai.glasses.ui.widget.dialog.pair.PairDeviceDialog
import com.jieli.ai.glasses.util.PermissionUtil
import com.jieli.ai.glasses.util.getView
import com.jieli.bluetooth.bean.device.eq.EqInfo
import com.jieli.bluetooth.bean.device.voice.VolumeInfo
import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import permissions.dispatcher.NeedsPermission
import permissions.dispatcher.OnPermissionDenied
import permissions.dispatcher.OnShowRationale
import permissions.dispatcher.PermissionRequest
import permissions.dispatcher.PermissionUtils
import permissions.dispatcher.RuntimePermissions

/**
 * GlassesFragment
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/16
 * note: 眼镜控制界面
 */
@RuntimePermissions
class GlassesFragment : BaseFragment() {

    companion object {
        fun newInstance(): GlassesFragment = GlassesFragment()
    }

    private lateinit var binding: FragmentGlassesBinding
    private lateinit var viewModel: GlassesViewModel

    private var viewNoneGlassesBinding: ViewNoneGlassesBinding? = null
    private var glassesCtrlViewManager: GlassesCtrlViewManager? = null

    private var pairDeviceDialog: PairDeviceDialog? = null

    private var currentHistory: HistoryDevice? = null

    private var reconnectHistory: HistoryBluetoothDevice? = null
    private var reconnectCallback: Consumer<OpResult<HistoryBluetoothDevice>>? = null

    private lateinit var openBtLauncher: ActivityResultLauncher<Intent>
    private lateinit var openGpsLauncher: ActivityResultLauncher<Intent>

    /** 忽略电量优化回调 */
    private lateinit var ignoreBatteryOptimizationsLauncher: ActivityResultLauncher<Intent>

    private lateinit var historyStateLauncher: ActivityResultLauncher<Intent>

    private val connectionObserver = Observer<DeviceConnection> {
        updateConnectionState(it)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentGlassesBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initLauncher()
        viewModel = ViewModelProvider(this)[GlassesViewModel::class.java]
        initUI()
        addObservers()

        viewModel.fastConnect()
    }

    override fun onResume() {
        super.onResume()
        //回到页面时按真实状态重刷一遍。这里**不能**写死 CONNECTION_OK：那个判断只看「有没有设备连着」，
        //而页面显示的可能是另一台、或就是这台但已经断开，写死会让控制页停在「已连接」——历史列表页是
        //现查状态的，两边就会对不上。
        viewModel.getUsingDevice()?.let {
            updateConnectionState(DeviceConnection(it, viewModel.getConnectState(it)))
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        removeObservers()
    }

    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String?>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        onRequestPermissionsResult(requestCode, grantResults)
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    @NeedsPermission(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    fun requestBluetoothPermission() {
        dismissPermissionTipsDialog()
        tryToShowPairDeviceDialog()
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    @OnShowRationale(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    fun onBluetoothPermissionShowRationale(request: PermissionRequest?) {
        request?.proceed()
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    @OnPermissionDenied(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    fun onBluetoothPermissionDenied() {
        dismissPermissionTipsDialog()
        showError(
            getString(
                R.string.tips_permission_denied,
                getString(R.string.connect_bt_permission)
            )
        )
    }

    //保留 COARSE 与 FINE 成对请求：Android 12 规定请求 FINE 时必须同时请求 COARSE，
    //否则权限请求会被系统忽略；Android 11 及以下两者会一起授予。
    //Android 12+ 已声明 neverForLocation，不会走到这里（isBtScanNeedsLocation 为 false）
    @NeedsPermission(
        Manifest.permission.ACCESS_COARSE_LOCATION,
        Manifest.permission.ACCESS_FINE_LOCATION
    )
    fun requestLocationPermission() {
        dismissPermissionTipsDialog()
        tryToShowPairDeviceDialog()
    }

    @OnShowRationale(
        Manifest.permission.ACCESS_COARSE_LOCATION,
        Manifest.permission.ACCESS_FINE_LOCATION
    )
    fun onLocationPermissionShowRationale(request: PermissionRequest?) {
        request?.proceed()
    }

    @OnPermissionDenied(
        Manifest.permission.ACCESS_COARSE_LOCATION,
        Manifest.permission.ACCESS_FINE_LOCATION
    )
    fun onLocationPermissionDenied() {
        dismissPermissionTipsDialog()
        showError(
            getString(
                R.string.tips_permission_denied,
                getString(R.string.scan_bt_location_permission)
            )
        )
    }

    @NeedsPermission(Manifest.permission.RECORD_AUDIO)
    fun onRecordPermissionGrant() {
        dismissPermissionTipsDialog()
        tryToShowSelectTranslationModeDialog()
    }

    @OnShowRationale(Manifest.permission.RECORD_AUDIO)
    fun onRecordPermissionShowRationale(request: PermissionRequest?) {
        request?.proceed()
    }

    @OnPermissionDenied(Manifest.permission.RECORD_AUDIO)
    fun onRecordPermissionDenied() {
        dismissPermissionTipsDialog()
        showError(
            getString(
                R.string.tips_permission_denied,
                getString(R.string.mic_permission)
            )
        )
    }

    @NeedsPermission(Manifest.permission.READ_PHONE_STATE)
    fun onReadPhoneStatePermissionGrant() {
        dismissPermissionTipsDialog()
        tryToShowSelectTranslationModeDialog()
    }

    @OnShowRationale(Manifest.permission.READ_PHONE_STATE)
    fun onReadPhoneStatePermissionShowRationale(request: PermissionRequest?) {
        request?.proceed()
    }

    @OnPermissionDenied(Manifest.permission.READ_PHONE_STATE)
    fun onReadPhoneStatePermissionDenied() {
        dismissPermissionTipsDialog()
        tryToShowSelectTranslationModeDialog(true)
    }

    @Suppress("DEPRECATION")
    private fun initLauncher() {
        openBtLauncher =
            registerForActivityResult(StartActivityForResult()) {
                if (BluetoothUtil.isBluetoothEnable()) {
                    reconnectHistory?.let { history ->
                        tryToReconnectHistory(history)
                        return@let
                    }
                }
                val history = reconnectHistory
                reconnectCallback?.accept(
                    OpResult(
                        BluetoothViewModel.OP_RECONNECT_HISTORY,
                        ErrorCode.SUB_ERR_OP_FAILED, data = history
                    )
                )
                reconnectCallback = null
                reconnectHistory = null
            }
        openGpsLauncher =
            registerForActivityResult(StartActivityForResult()) {
                if (it.resultCode == Activity.RESULT_OK) {
                    reconnectHistory?.let { history ->
                        tryToReconnectHistory(history)
                        return@let
                    }
                }
                val history = reconnectHistory
                reconnectCallback?.accept(
                    OpResult(
                        BluetoothViewModel.OP_RECONNECT_HISTORY,
                        ErrorCode.SUB_ERR_OP_FAILED, data = history
                    )
                )
                reconnectCallback = null
                reconnectHistory = null
            }
        ignoreBatteryOptimizationsLauncher = registerForActivityResult(StartActivityForResult()) {
            tryToShowSelectTranslationModeDialog()
        }

        historyStateLauncher = registerForActivityResult(StartActivityForResult()) {
            if (it.resultCode == Activity.RESULT_OK) {
                val device =
                    it.data?.getParcelableExtra<BluetoothDevice>(Constants.KEY_BLUETOOTH_DEVICE)
                if (device != null) {
                    updateConnectionState(
                        DeviceConnection(
                            device,
                            StateCode.CONNECTION_DISCONNECT
                        )
                    )
                }
            }
        }
    }

    private fun initUI() {
        glassesCtrlViewManager = GlassesCtrlViewManager(
            requireContext(),
            viewModel,
            object : OnGlassesCtrlActionListener {
                override fun onShowLoading(content: String?) {
                    showLoading(content)
                }

                override fun onDismissLoading() {
                    dismissLoading()
                }

                override fun onShowHistoryList() {
                    HistoryListDialog.Builder(
                        viewModel,
                        addDeviceHandler = { tryToShowPairDeviceDialog() },
                        reconnectDeviceHandler = { history, callback ->
                            tryToReconnectHistory(history, callback)
                        }
                    ).build().show(childFragmentManager, HistoryListDialog::class.simpleName)
                }

                override fun onReconnectDevice(history: HistoryBluetoothDevice) {
                    tryToReconnectHistory(history)
                }

                override fun onNavigateToDeviceSettings() {
                    goToDeviceSettingsFragment()
                }

                override fun onNavigateToEqMode() {
                    goToEqModeFragment()
                }

                override fun onNavigateToMultiVolume() {
                    goToMultiVolumeFragment()
                }

                override fun onShowPairDeviceDialog() {
                    tryToShowPairDeviceDialog()
                }

                override fun onShowAIRecordingGuide() {
                    AIRecodingGuideDialog.Builder {
                        viewModel.setNeedAIRecordingGuide(!it)
                        viewModel.startAIRecording()
                    }.build()
                        .show(childFragmentManager, AIRecodingGuideDialog::class.simpleName)
                }

                override fun onFunctionClick(functionId: FunctionID) {
                    when (functionId) {
                        FunctionID.FUNC_CAMERA_SETTINGS -> {
                            goToCameraSettingsFragment()
                        }

                        FunctionID.FUNC_AI_TRANSLATION -> {
                            tryToShowSelectTranslationModeDialog()
                        }

                        FunctionID.FUNC_GESTURE_SETTINGS -> {
                            CommonActivity.startActivity(
                                requireContext(), GestureSettingsFragment::class.java.canonicalName,
                            )
                        }

                        FunctionID.FUNC_SCHEDULE_REMINDERS -> {
                            goToScheduleRemindersFragment()
                        }
                    }
                }
            }
        )
    }

    private fun addObservers() {
        viewModel.connectionMLD.observeForever(connectionObserver)
        //USB 在线状态以 UsbManager 的判断为准（口径见 GlassesViewModel.usbOnlineMLD）：
        //固件报 USB 主机在位 + 本机认到过那个盘，不看设备模式
        viewModel.usbOnlineMLD.observe(viewLifecycleOwner) {
            glassesCtrlViewManager?.updateUSBOnlineState(it)
        }
        viewModel.historyCtrlMLD.observe(viewLifecycleOwner) { stateResult ->
            if (null == stateResult) return@observe
            when (stateResult.state) {
                StateResult.STATE_WORKING -> {
                    if (stateResult.op == BluetoothViewModel.OP_RECONNECT_HISTORY
                        && stateResult.data is HistoryBluetoothDevice
                    ) {
                        val history = stateResult.data as HistoryBluetoothDevice
                        updateHistoryConnectionUI(
                            HistoryDevice(
                                history,
                                StateCode.CONNECTION_CONNECTING
                            )
                        )
                    }
                }

                StateResult.STATE_STOP -> {
                    if (stateResult.op == BluetoothViewModel.OP_REMOVE_HISTORY || (stateResult.op == BluetoothViewModel.OP_RECONNECT_HISTORY
                                && !stateResult.isSuccess())
                    ) {
                        JL_Log.i(
                            TAG,
                            "historyCtrlMLD",
                            "op : ${BluetoothViewModel.printOperation(stateResult.op)}," +
                                    " code : ${CommonUtil.formatInt(stateResult.code)}"
                        )
                        if (stateResult.op == BluetoothViewModel.OP_RECONNECT_HISTORY
                            && stateResult.code != ErrorCode.SUB_ERR_OPERATION_CANCEL
                        ) {
                            showError(
                                getString(
                                    if (stateResult.code == ErrorCode.SUB_ERR_CONNECT_TIMEOUT) {
                                        R.string.tips_reconnect_history_timeout
                                    } else {
                                        R.string.tips_reconnect_history_failed
                                    }
                                )
                            )
                        }
                        val device = BluetoothUtil.getRemoteDevice(stateResult.data?.address)
                        updateConnectionState(
                            DeviceConnection(
                                device,
                                StateCode.CONNECTION_DISCONNECT
                            )
                        )
                    }
                }
            }
        }
        viewModel.functionDataMLD.observe(viewLifecycleOwner) {
            if (null == it) return@observe
            when (it.op) {
                BluetoothViewModel.OP_SYNC_EQ_INFO -> {
                    if (it.data is EqInfo) {
                        val eqInfo = it.data as EqInfo
                        glassesCtrlViewManager?.updateSoundEffectMode(eqInfo.mode)
                        if (glassesCtrlViewManager?.consumeEqModeUserFlag() == true) {
                            goToEqModeFragment()
                        }
                    }
                }

                BluetoothViewModel.OP_SYNC_VOLUME_INFO -> {
                    if (it.data is VolumeInfo) {
                        val volumeInfo = it.data as VolumeInfo
                        glassesCtrlViewManager?.updateVolume(volumeInfo)
                    }
                }

                BluetoothViewModel.OP_SYNC_BATTERY_INFO -> {
                    if (it.data is PowerInfo) {
                        val powerInfo = it.data as PowerInfo
                        glassesCtrlViewManager?.updateBatteryPower(powerInfo)
                    }
                }
            }
        }
        viewModel.opResultMLD.observe(viewLifecycleOwner) {
            if (it == null || it.isSuccess()) return@observe
            var isShowError = false
            when (it.op) {
                BluetoothViewModel.OP_SET_EQ_MODE -> {
                    isShowError = true
                    viewModel.syncEqMode()
                }

                BluetoothViewModel.OP_SET_VOLUME -> {
                    isShowError = true
                    viewModel.syncVolumeInfo()
                }
            }
            val msg =
                BluetoothViewModel.printOpFailedMsg(requireContext(), it.op, it.code, it.message)
            if (isShowError) {
                showError(msg)
            } else {
                JL_Log.e(TAG, "opResultMLD", msg)
            }
        }
        viewModel.aiRecordingSMLD.observe(viewLifecycleOwner) {
            if (it == null) return@observe
            when (it.state) {
                GlassesViewModel.STATE_START -> {
                    if (isFragmentValid) glassesCtrlViewManager?.toggleRecordState(true)
                }

                GlassesViewModel.STATE_RECORDING -> {
                    if (it.data is Int && isFragmentValid) {
                        glassesCtrlViewManager?.let { viewManager ->
                            val duration = it.data as Int
                            if (!viewManager.isRecordingUi) {
                                viewManager.toggleRecordState(true, duration)
                                return@observe
                            }
                            viewManager.updateAiRecordDuration(duration)
                        }
                    }
                }

                GlassesViewModel.STATE_PAUSE -> {
                    if (isFragmentValid) glassesCtrlViewManager?.toggleRecordState(false)
                }

                GlassesViewModel.STATE_INTERRUPTED -> {
                    // 录音途中设备断开 / 蓝牙被关：设备侧录音是离线能力，断开只意味着本机看不见了，
                    // 设备那边仍在录（实测 sessionID=7 断开时 7 秒，重连后设备报 19 秒，文件照常落盘），
                    // 所以这里不是失败，不弹任何提示 —— 连接断开本身在页面上已经看得见。
                    // 只把录制态收起来；重连后设备推状态，本页会重新接管（见 onRecordingAudioStateChange）。
                    if (isFragmentValid) glassesCtrlViewManager?.toggleRecordState(false)
                }

                GlassesViewModel.STATE_STOP -> {
                    if (isFragmentValid) glassesCtrlViewManager?.toggleRecordState(false)
                    // 收尾提示是一次性副作用：LiveData 会把最后一个值重放给新注册的观察者，而本页每次
                    // 重建视图都会重新 observe（切 Tab 回来）—— 不拦就会每次回到本页都弹一遍
                    // 「录音已保存至眼镜」。UI 复位在上面，不受影响。
                    if (!viewModel.consumeRecordStopNotice(it)) return@observe
                    if (it.isSuccess()) {
                        showSuccess(getString(R.string.tips_ai_record_success))
                    } else {
                        showError(
                            BluetoothViewModel.printOpFailedMsg(
                                requireContext(),
                                it.op, it.code, it.message
                            )
                        )
                    }
                }
            }
        }
    }

    private fun removeObservers() {
        viewModel.connectionMLD.removeObserver(connectionObserver)
    }

    /* ===================================================
     *  UI实现
     * =================================================== */

    private fun updateConnectionState(state: DeviceConnection) {
        val device = state.device
        val historyList = viewModel.getHistoryList()
        if (historyList.isEmpty()) {
            showNoneDeviceView()
            return
        }
        val history = historyList.firstOrNull {
            it.address == device?.address || it.mappedAddress == device?.address
        }
        if (history == null) {
            val fallback = historyList.first()
            val fallbackState =
                viewModel.getConnectState(BluetoothUtil.getRemoteDevice(fallback.address))
            JL_Log.w(
                TAG, "updateConnectionState",
                "device($device) is not in history, refresh with last device(${fallback.address}), " +
                        "state : ${BluetoothUtil.printConnectionState(fallbackState)}"
            )
            updateHistoryConnectionUI(HistoryDevice(fallback, fallbackState))
            return
        }
        updateHistoryConnectionUI(HistoryDevice(history, state.state))
    }

    private fun showNoneDeviceView() {
        glassesCtrlViewManager?.detach()
        binding.flContent.removeAllViews()
        requireContext().getView(R.layout.view_none_glasses).also {
            it.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    viewNoneGlassesBinding = ViewNoneGlassesBinding.bind(v)
                    viewNoneGlassesBinding?.let { binding ->
                        binding.btnConnectDevice.setOnClickListener {
                            // 弹出搜索设备对话框
                            tryToShowPairDeviceDialog()
                        }
                    }
                }

                override fun onViewDetachedFromWindow(v: View) {
                    viewNoneGlassesBinding = null
                }
            })
            binding.flContent.addView(it)
        }
    }

    private fun updateHistoryConnectionUI(
        historyDevice: HistoryDevice
    ) {
        JL_Log.d(
            TAG,
            "updateHistoryConnectionUI",
            "HistoryDevice : $historyDevice"
        )
        val history = historyDevice.history
        currentHistory = historyDevice
        val state = historyDevice.state

        // 处理加载对话框
        if (pairDeviceDialog == null || !pairDeviceDialog!!.isShow) {
            if (state == StateCode.CONNECTION_CONNECTING) {
                showLoading(getString(R.string.connection_connecting))
            } else {
                dismissLoading()
            }
        }

        if (glassesCtrlViewManager?.isAttached() != true) {
            glassesCtrlViewManager?.attach(binding.flContent, history, state)
            return
        }
        glassesCtrlViewManager?.updateConnectionUI(history, state)
    }

    private fun showTipsDialog(
        title: String?, message: String,
        successHandler: (() -> Unit)? = null,
        cancelHandler: (() -> Unit)? = null
    ) {
        TipsDialog.Builder()
            .title(title)
            .content(message)
            .cancelBtn { _, _ ->
                cancelHandler?.invoke()
            }
            .confirmBtn { _, _ ->
                successHandler?.invoke()
            }.build().show(childFragmentManager, "TipsDialog")
    }

    /* ===================================================
     * 功能实现
     * =================================================== */

    private fun tryToShowPairDeviceDialog() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (!PermissionUtils.hasSelfPermissions(
                    requireContext(),
                    Manifest.permission.BLUETOOTH_SCAN
                )
                || !PermissionUtils.hasSelfPermissions(
                    requireContext(),
                    Manifest.permission.BLUETOOTH_CONNECT
                )
            ) {
                showPermissionTipsDialog(getString(R.string.tips_connect_bt_permission))
                requestBluetoothPermissionWithPermissionCheck()
                return
            }
        }
        //Android 12+ 扫描只依赖 BLUETOOTH_SCAN（manifest 已声明 neverForLocation），
        //再要求定位权限会让只授予「大致位置」的机型误报授权失败
        if (PermissionUtil.isBtScanNeedsLocation()
            && !PermissionUtils.hasSelfPermissions(
                requireContext(),
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
            && !PermissionUtils.hasSelfPermissions(
                requireContext(),
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        ) {
            showPermissionTipsDialog(getString(R.string.tips_scan_bt_location_permission))
            requestLocationPermissionWithPermissionCheck()
            return
        }

        showPairDeviceDialog()
    }

    private fun showPairDeviceDialog() {
        if (!isFragmentValid) return
        (requireActivity() as? MainActivity)?.tryToStartForegroundService()
        pairDeviceDialog?.let {
            if (it.isShow) {
                it.dismiss()
            }
        }
        pairDeviceDialog = null
        PairDeviceDialog.Builder().build().also {
            pairDeviceDialog = it
            it.show(childFragmentManager, "PairDeviceDialog")
        }
    }

    private fun goToEqModeFragment() {
        if (!viewModel.isConnected()) return
        viewModel.getUsingDevice()?.let { device ->
            CommonActivity.startActivity(
                requireContext(), EqModeFragment::class.java.canonicalName,
                bundleOf(Constants.KEY_BLUETOOTH_DEVICE to device)
            )
        }
    }

    private fun goToMultiVolumeFragment() {
        if (!viewModel.isConnected() || !viewModel.isSupportMultiVolume()) return
        viewModel.getUsingDevice()?.let { device ->
            CommonActivity.startActivity(
                requireContext(), MultiVolumeFragment::class.java.canonicalName,
                bundleOf(Constants.KEY_BLUETOOTH_DEVICE to device)
            )
        }
    }

    private fun goToDeviceSettingsFragment() {
        currentHistory?.let {
            if (it.state == StateCode.CONNECTION_CONNECTING) return
            BluetoothUtil.getRemoteDevice(it.history.address)?.let { device ->
                CommonActivity.startActivity(
                    requireContext(), DeviceSettingsFragment::class.java.canonicalName,
                    bundleOf(Constants.KEY_BLUETOOTH_DEVICE to device), historyStateLauncher
                )
            } ?: run {
//                showTips("没有找到该设备")
            }
        }
    }

    private fun tryToReconnectHistory(
        history: HistoryBluetoothDevice,
        callback: Consumer<OpResult<HistoryBluetoothDevice>>? = null
    ) {
        if (BluetoothUtil.isBluetoothEnable()) {
            //Android 12+ 扫描不再依赖定位服务，关了定位也照样能连历史设备
            if (PermissionUtil.isBtScanNeedsLocation()
                && !PermissionUtil.checkGpsProviderEnable(requireContext())
            ) {
                reconnectHistory = history
                reconnectCallback = callback
                showTipsDialog(
                    getString(R.string.tips_missing_gps_service),
                    CommonUtil.formatString(
                        "%s, %s",
                        getString(R.string.tips_scan_bt_gps_service),
                        getString(R.string.should_we_continue)
                    ),
                    successHandler = {
                        openGpsLauncher.launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                    },
                    cancelHandler = {
                        reconnectHistory = null
                        reconnectCallback?.accept(
                            OpResult(
                                BluetoothViewModel.OP_RECONNECT_HISTORY,
                                ErrorCode.SUB_ERR_OP_FAILED, data = history
                            )
                        )
                        reconnectCallback = null
                    }
                )
                return
            }
            reconnectHistory = null
            reconnectCallback = null
            callback?.accept(
                OpResult(
                    BluetoothViewModel.OP_RECONNECT_HISTORY,
                    ErrorCode.ERR_NONE,
                    data = history
                )
            )
            viewModel.reconnectHistory(history)
            return
        }
        reconnectHistory = history
        reconnectCallback = callback
        showTipsDialog(
            getString(R.string.tips_bt_is_close),
            CommonUtil.formatString(
                "%s, %s",
                getString(R.string.tips_open_bt),
                getString(R.string.should_we_continue)
            ),
            successHandler = {
                openBtLauncher.launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            },
            cancelHandler = {
                reconnectHistory = null
                reconnectCallback?.accept(
                    OpResult(
                        BluetoothViewModel.OP_RECONNECT_HISTORY,
                        ErrorCode.SUB_ERR_OP_FAILED, data = history
                    )
                )
                reconnectCallback = null
            }
        )
    }

    private fun goToCameraSettingsFragment() {
        if (!viewModel.isConnected() || !viewModel.isSupportRecordingVideo()) return
        viewModel.getUsingDevice()?.let { device ->
            CommonActivity.startActivity(
                requireContext(), CameraSettingsFragment::class.java.canonicalName,
                bundleOf(Constants.KEY_BLUETOOTH_DEVICE to device)
            )
        }
    }

    private fun goToScheduleRemindersFragment() {
        if (!viewModel.isConnected() || !viewModel.isSupportScheduleReminders()) return
        viewModel.getUsingDevice()?.let { device ->
            CommonActivity.startActivity(
                requireContext(),
                ScheduleRemindersFragment::class.java.canonicalName,
                bundleOf(Constants.KEY_BLUETOOTH_DEVICE to device)
            )
        }
    }

    private fun showSelectTranslationModeDialog() {
        if (!viewModel.isConnected()) return
        // 鉴权校验必须放在连接校验之后，避免设备未连接也弹扫码引导
        ensureAIAuth(AIAuthGate.Purpose.TRANSLATION) {
            SelectTranslationModeDialog.Builder { translationMode ->
                // 翻译优先级高于 AI 对话：用户确认翻译后先打断可能还在进行的 AI 会话
                viewModel.onTranslationModeConfirmed()
                viewModel.getUsingDevice()?.let { device ->
                    CommonActivity.startActivity(
                        requireContext(), SelectLanguageFragment::class.java.canonicalName,
                        bundleOf(
                            Constants.KEY_BLUETOOTH_DEVICE to device,
                            Constants.KEY_TRANSLATION_MODE to translationMode
                        )
                    )
                }
            }.build().show(childFragmentManager, SelectTranslationModeDialog::class.simpleName)
        }
    }

    private fun tryToShowSelectTranslationModeDialog(isSkipPhoneStatePermission: Boolean = false) {
        if (!PermissionUtils.hasSelfPermissions(
                requireContext(),
                Manifest.permission.RECORD_AUDIO
            )
        ) {
            showPermissionTipsDialog(getString(R.string.record_audio_permission))
            onRecordPermissionGrantWithPermissionCheck()
            return
        }

        if (!isSkipPhoneStatePermission && !PermissionUtils.hasSelfPermissions(
                requireContext(),
                Manifest.permission.READ_PHONE_STATE
            )
        ) {
            showPermissionTipsDialog(getString(R.string.read_phone_state_permission))
            onReadPhoneStatePermissionGrantWithPermissionCheck()
            return
        }

        if (!viewModel.isBanIgnoringBatteryOptimizations()
            && !PermissionUtil.isIgnoringBatteryOptimizations(requireContext())
        ) {
            TipsDialog.Builder()
                .content(getString(R.string.tips_ignore_battery_optimizations))
                .cancelBtn(color = R.color.blue_3D9AFF) { _, _ ->
                    viewModel.setBanIgnoringBatteryOptimizations(true)
                }
                .confirmBtn(getString(R.string.go_to_setting)) { _, _ ->
                    viewModel.setBanIgnoringBatteryOptimizations(true)
                    if (!requestIgnoreBatteryOptimizations()) {
                        showTips(getString(R.string.tips_ignore_battery_optimizations_denied))
                    }
                }.build().show(childFragmentManager, "IgnoringBatteryOptimizationsDialog")
            return
        }
        showSelectTranslationModeDialog()
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return false
        }
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            intent.setData(("package:${requireContext().packageName}").toUri())
            ignoreBatteryOptimizationsLauncher.launch(intent)
            return true
        } catch (_: Exception) {
        }
        return false
    }
}
