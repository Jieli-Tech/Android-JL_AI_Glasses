package com.jieli.ai.glasses.ui.glasses

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.SeekBar
import androidx.constraintlayout.widget.ConstraintSet
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.transition.ChangeBounds
import androidx.transition.Fade
import androidx.transition.TransitionManager
import androidx.transition.TransitionSet
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.device.FunctionID
import com.jieli.ai.glasses.data.model.device.FunctionItem
import com.jieli.ai.glasses.data.model.device.PowerInfo
import com.jieli.ai.glasses.data.model.device.SoundEffectMode
import com.jieli.ai.glasses.databinding.ViewGlassesCtrlBinding
import com.jieli.ai.glasses.ui.widget.decoration.CommonItemDecoration
import com.jieli.ai.glasses.util.DeviceUtil
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.ai.glasses.util.getView
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.isShow
import com.jieli.ai.glasses.util.show
import com.jieli.bluetooth.bean.device.eq.EqInfo
import com.jieli.bluetooth.bean.device.voice.VolumeInfo
import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log

/**
 * GlassesCtrlViewManager
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/5
 * note: 眼镜控制视图管理器，封装ViewGlassesCtrlBinding的初始化与更新逻辑
 */
class GlassesCtrlViewManager(
    private val context: Context,
    private val viewModel: GlassesViewModel,
    private val listener: OnGlassesCtrlActionListener
) {

    companion object {
        private const val TAG = "GlassesCtrlViewManager"
        private const val UPDATE_DELAY = 200L
        private const val MSG_SET_VOLUME = 0x1010

        /**
         * 抬手后继续抑制音效模式列表自动滚动的时长。
         *
         * 极快连点期间选中态变化会触发滚动，把手指数下的 item 顶走，下一次点击就落到
         * 别的模式上（现象：点击的模式与高亮的模式不一致）。抬手后仍留一段静默期，
         * 覆盖"点击 → 设备回传 → 滚动"这一整个往返。
         */
        private const val EQ_MODE_SCROLL_QUIET_MS = 1_000L
    }

    /**
     * 是否是用户手动切换音效模式（用于判断是否需要跳转到自定义EQ页面）
     */
    var isEqModeFromUser: Boolean = false
        private set

    /**
     * UI是否正在录制（AI录音界面是否处于录制状态）
     */
    var isRecordingUi: Boolean = false
        private set

    private var viewBinding: ViewGlassesCtrlBinding? = null

    private var soundEffectModeAdapter: SoundEffectModeAdapter? = null
    private var functionAdapter: FunctionAdapter? = null

    /**
     * 音效模式列表是否正被手指按住
     */
    private var isTouchingEqModeList = false

    /**
     * 音效模式列表最后一次抬手时刻（[SystemClock.uptimeMillis]）
     */
    private var lastEqModeTouchUpTime = 0L

    private lateinit var idleRecordConstraintSet: ConstraintSet
    private lateinit var recordingRecordConstraintSet: ConstraintSet

    /**
     * 当前视图已经应用过的录制状态
     *
     * null 表示视图刚创建、尚未应用过任何状态。用于区分「状态真的变了」与
     * 「只是把 UI 重新同步一遍」（例如每次回到本页面都会调 [updateConnectionUI]），
     * 后者不应重放过渡动画，否则 AI录音按钮会闪烁。
     */
    private var appliedRecordingState: Boolean? = null

    /**
     * 视图的一次性初始化是否已完成
     *
     * [initUI] 挂在 attach-state 监听上，同一个视图会被反复 detach/attach（切 Tab、从子页面返回、
     * 从子页面返回后再切回），而 `addItemDecoration` / `addOnItemTouchListener` 都是**累加**语义：
     * 每重挂一次就多叠一层。功能网格的分隔符叠加后 item 间距会越切越大（现象：来回切界面后功能列表
     * 被"拉伸"，整页因此变长）。所以这部分只在视图刚创建时做一次，[attach] 里重置。
     */
    private var isViewInitialized = false

    /**
     * UI处理
     */
    private val uiHandler = Handler(Looper.getMainLooper()) {
        if (it.what == MSG_SET_VOLUME) {
            viewModel.adjustVolume(volume = it.arg1)
        }
        true
    }

    /* ===================================================
     * 公开方法
     * =================================================== */

    /**
     * 重置用户手动切换音效模式标记
     */
    fun consumeEqModeUserFlag(): Boolean {
        val wasFromUser = isEqModeFromUser
        isEqModeFromUser = false
        return wasFromUser
    }

    fun isAttached(): Boolean = viewBinding != null

    fun getBinding(): ViewGlassesCtrlBinding? = viewBinding

    /**
     * 建好控制视图并挂进容器
     *
     * [state] 只用于**首次**渲染。attach-state 监听器是跟着视图走的，而这个视图会被反复重新挂到窗口上
     * （从子页面返回、切 Tab 切回来时，窗口/ViewPager2 会把视图树 detach 再 attach）。若每次重挂都拿
     * attach 时捕获的 state 重刷，界面就会回退到几分钟前的旧状态——期间设备可能早已断开，控制页却停在
     * 「已连接」，与现查状态的「我的设备」列表对不上。所以重挂时一律回查当前状态。
     */
    fun attach(container: ViewGroup, history: HistoryBluetoothDevice, state: Int) {
        container.removeAllViews()
        // 全新视图，一次性初始化（分隔符等累加项）要重做
        isViewInitialized = false
        context.getView(R.layout.view_glasses_ctrl).also { view ->
            var isFirstAttach = true
            view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    ViewGlassesCtrlBinding.bind(v).let { binding ->
                        viewBinding = binding
                        // 新视图尚未应用过任何录制状态，随后的同步应直接静态落位而非播动画
                        appliedRecordingState = null
                        initUI(binding)
                        //首次用调用方给的 state（就是刚刚那个事件，最准，重连刚发起时 SDK 还没记下
                        //connectingDevice，回查会误判成未连接）；重挂时回查
                        val currentState = if (isFirstAttach) state else viewModel.getConnectState(
                            BluetoothUtil.getRemoteDevice(history.address)
                        )
                        isFirstAttach = false
                        updateConnectionUI(history, currentState)
                        //USB 在线那盏灯补一次当前值：它由 UsbManager 的粘性 LiveData 驱动，那一路的首次
                        //回调发生在这个视图建好之前，当时没有视图可点
                        updateUSBOnlineState(viewModel.isUsbOnline())
                    }
                }

                override fun onViewDetachedFromWindow(v: View) {
                    soundEffectModeAdapter = null
                    functionAdapter = null
                    viewBinding = null
                    appliedRecordingState = null
                }
            })
            container.addView(view)
        }
    }

    fun detach() {
        viewBinding = null
        soundEffectModeAdapter = null
        functionAdapter = null
        appliedRecordingState = null
    }

    fun updateConnectionUI(history: HistoryBluetoothDevice, state: Int) {
        val binding = viewBinding ?: return
        JL_Log.d(
            TAG,
            "updateConnectionUI",
            "HistoryDevice : $history, state : ${BluetoothUtil.printConnectionState(state)}"
        )
        val device = BluetoothUtil.getRemoteDevice(history.address) ?: return
        if (viewModel.isConnected() && !viewModel.isUsingDevice(device)) return
        binding.tvDeviceName.text = DeviceUtil.getDeviceName(context, device)

        updateHistoryCtrlUI(binding, device, state)
        updateSoundEffectModeUI(binding, device, state)
        updateVolumeCtrlUI(binding, device, state)
        updateAIRecordUI(binding, device, state)
        updateFunctionUI(binding, device, state)
    }

    fun updateBatteryPower(info: PowerInfo) {
        viewBinding?.let {
            it.viewDeviceFuncStatus.tvBatteryPower.apply {
                show()
                text = CommonUtil.formatString("%d%%", info.power)
                val resId = if (info.isCharging) {
                    R.drawable.ic_battery_charging
                } else {
                    when (info.power) {
                        in 0..10 -> R.drawable.ic_batter_low
                        in 11..24 -> R.drawable.ic_battery_1
                        in 25..49 -> R.drawable.ic_battery_2
                        in 50..74 -> R.drawable.ic_battery_3
                        in 75..90 -> R.drawable.ic_battery_4
                        else -> R.drawable.ic_battery_5
                    }
                }
                setCompoundDrawablesWithIntrinsicBounds(resId, 0, 0, 0)
            }
        }
    }

    fun updateVolume(volumeInfo: VolumeInfo) {
        viewBinding?.let {
            it.viewVolume.sbVolume.apply {
                val maxVol = if (volumeInfo.maxVol == 0) 15 else volumeInfo.maxVol
                JL_Log.d(TAG, "updateVolume", "PB max : $max, max vol : $maxVol")
                if (max != maxVol) {
                    max = maxVol
                }
                JL_Log.d(
                    TAG,
                    "updateVolume",
                    "PB progress : $progress, current vol : ${volumeInfo.volume}"
                )
                progress = volumeInfo.volume
            }
        }
    }

    fun updateSoundEffectMode(mode: Int) {
        viewBinding?.let { binding ->
            if (!binding.viewEqMode.btnMore.isShow()) {
                binding.viewEqMode.btnMore.show()
            }
            soundEffectModeAdapter?.let {
                it.updateSelectedItemByMode(mode)
                it.selectedItem?.let { item ->
                    val position = it.itemIndexOfFirst(item)
                    if (position == -1) return
                    scrollSelectedModeIntoView(binding.viewEqMode.rvSoundEffectsMode, position)
                }
            }
        }
    }

    fun updateUSBOnlineState(online: Boolean) {
        viewBinding?.let {
            it.viewDeviceFuncStatus.groupUsbState.apply {
                if (online) {
                    show()
                } else {
                    gone()
                }
            }
        }
    }

    fun toggleRecordState(isRecording: Boolean, duration: Int = 0) {
        isRecordingUi = isRecording
        val binding = viewBinding?.viewAiRecord ?: return
        val root = binding.root
        val btnRecord = binding.btnRecord
        val tvTitle = binding.tvTitle
        val tvDesc = binding.tvDesc

        // 本方法既用于「状态真的切换了」（录制开始/暂停/停止），也用于「把 UI 重新同步成当前状态」
        // （updateAIRecordUI 在每次 updateConnectionUI 都会调，包括每次回到本页面时）。
        // 只有「已应用过一个状态、且新状态不同」才播放过渡/淡入淡出动画：
        // - 视图刚创建(null)时屏幕上是 XML 默认布局，没有可过渡的旧状态，直接静态落位；
        // - 状态未变时重复同步更不该动动画，否则按钮图标每次都会闪一下。
        val shouldAnimate = appliedRecordingState?.let { it != isRecording } ?: false
        appliedRecordingState = isRecording

        if (shouldAnimate) {
            TransitionManager.beginDelayedTransition(root, TransitionSet().apply {
                addTransition(ChangeBounds().setDuration(350))
                addTransition(Fade(Fade.IN).setDuration(250).addTarget(tvDesc))
                addTransition(Fade(Fade.OUT).setDuration(250))
                interpolator = AccelerateDecelerateInterpolator()
            })
        }
        if (isRecording) {
            recordingRecordConstraintSet.applyTo(root)
        } else {
            idleRecordConstraintSet.applyTo(root)
        }

        // 更新文字内容
        if (isRecording) {
            tvTitle.text = ViewUtil.formatSecond(duration)
            tvTitle.setTextSize(
                TypedValue.COMPLEX_UNIT_PX,
                context.resources.getDimension(R.dimen.text_20sp)
            )
            tvDesc.show()
            tvDesc.text = if (viewModel.isInCalling()) {
                context.getString(R.string.call_recording)
            } else {
                context.getString(R.string.live_recording)
            }
        } else {
            tvTitle.text = context.getString(R.string.ai_record)
            tvTitle.setTextSize(
                TypedValue.COMPLEX_UNIT_PX,
                context.resources.getDimension(R.dimen.text_15sp)
            )
            tvDesc.gone()
        }

        val iconRes = if (isRecording) R.drawable.ic_stop_play_red else R.drawable.ic_play_blue
        if (!shouldAnimate) {
            // 静态落位：视图刚创建或状态未变时不重放淡出/淡入，直接保证图标与状态一致
            btnRecord.animate().cancel()
            btnRecord.alpha = 1f
            btnRecord.setImageResource(iconRes)
            return
        }
        btnRecord.animate()
            .alpha(0f)
            .setDuration(150)
            .withEndAction {
                btnRecord.setImageResource(iconRes)
                btnRecord.animate().alpha(1f).setDuration(150).start()
            }
            .start()
    }

    fun updateAiRecordDuration(duration: Int) {
        val binding = viewBinding?.viewAiRecord ?: return
        binding.tvTitle.text = ViewUtil.formatSecond(duration)
    }

    /* ===================================================
     * UI初始化
     * =================================================== */

    private fun initUI(binding: ViewGlassesCtrlBinding) {
        binding.tvDeviceName.setOnClickListener {
            listener.onShowHistoryList()
        }
        binding.btnConnectDevice.setOnClickListener {
            val history = viewModel.getCurrentHistory() ?: return@setOnClickListener
            listener.onReconnectDevice(history)
        }
        binding.btnDeviceSettings.setOnClickListener {
            listener.onNavigateToDeviceSettings()
        }

        initEqModeView(binding)
        initVolumeCtrlView(binding)
        initAIRecordView(binding)
        initFunctionView(binding)
        isViewInitialized = true
    }

    private fun initEqModeView(binding: ViewGlassesCtrlBinding) {
        binding.viewEqMode.btnMore.setOnClickListener {
            listener.onNavigateToEqMode()
        }
        if (!isViewInitialized) {
            binding.viewEqMode.rvSoundEffectsMode.layoutManager =
                LinearLayoutManager(context, RecyclerView.HORIZONTAL, false)
            binding.viewEqMode.rvSoundEffectsMode.addOnItemTouchListener(eqModeTouchListener)
        }
        SoundEffectModeAdapter().let { adapter ->
            soundEffectModeAdapter = adapter
            adapter.setOnItemClickListener { _, _, position ->
                if (!viewModel.isConnected()) return@setOnItemClickListener
                val item = adapter.getItem(position) ?: return@setOnItemClickListener
                if (adapter.isSelectedItem(item)) return@setOnItemClickListener
                JL_Log.d(
                    TAG, "onEqModeItemClick",
                    "position=$position, mode=${item.mode}, name=${item.name}"
                )
                if (item.mode == EqInfo.MODE_CUSTOM) {
                    isEqModeFromUser = true
                }
                // 点击立即高亮（乐观），设备回传到达后校正；失败由 syncEqMode 兜底
                updateSoundEffectMode(item.mode)
                viewModel.setEqMode(mode = item.mode)
            }
            binding.viewEqMode.rvSoundEffectsMode.adapter = adapter
        }
        loadEqModeList()
    }

    private fun loadEqModeList() {
        val modes = mutableListOf<SoundEffectMode>()
        modes.add(
            SoundEffectMode(
                EqInfo.MODE_STANDARD,
                context.getString(R.string.eq_standard_mode),
                R.drawable.ic_eq_standard_black,
                R.drawable.ic_eq_standard_white
            )
        )
        modes.add(
            SoundEffectMode(
                EqInfo.MODE_ROCK,
                context.getString(R.string.eq_rock_mode),
                R.drawable.ic_eq_rock_black,
                R.drawable.ic_eq_rock_white
            )
        )
        modes.add(
            SoundEffectMode(
                EqInfo.MODE_POPULAR,
                context.getString(R.string.eq_pop_mode),
                R.drawable.ic_eq_pop_black,
                R.drawable.ic_eq_pop_white
            )
        )
        modes.add(
            SoundEffectMode(
                EqInfo.MODE_CLASSICAL,
                context.getString(R.string.eq_classic_mode),
                R.drawable.ic_eq_classic_black,
                R.drawable.ic_eq_classic_white
            )
        )
        modes.add(
            SoundEffectMode(
                EqInfo.MODE_JAZZ,
                context.getString(R.string.eq_jazz_mode),
                R.drawable.ic_eq_jazz_black,
                R.drawable.ic_eq_jazz_white
            )
        )
        modes.add(
            SoundEffectMode(
                EqInfo.MODE_COUNTRY,
                context.getString(R.string.eq_country_mode),
                R.drawable.ic_eq_country_black,
                R.drawable.ic_eq_country_white
            )
        )
        modes.add(
            SoundEffectMode(
                EqInfo.MODE_CUSTOM,
                context.getString(R.string.eq_custom_mode),
                R.drawable.ic_eq_custom_black,
                R.drawable.ic_eq_custom_white
            )
        )
        soundEffectModeAdapter?.submitList(modes)
    }

    /**
     * 把选中项滚进可视区。
     *
     * 手指在列表上或刚抬手时不滚：选中态变化当口滚动会把手指下的 item 顶走，极快连点
     * 就会连锁点到别的模式上。用户点选的那一项本来就在可视区，抑制这段滚动不会让
     * 选中项藏起来；只有设备侧自主变化/刷新同步这类"没人正在操作列表"的时机才需要滚。
     */
    private fun scrollSelectedModeIntoView(recyclerView: RecyclerView, position: Int) {
        val isQuiet = !isTouchingEqModeList &&
                SystemClock.uptimeMillis() - lastEqModeTouchUpTime >= EQ_MODE_SCROLL_QUIET_MS
        if (!isQuiet) {
            JL_Log.d(
                TAG, "updateSoundEffectMode",
                "skip scroll -> $position, touching=$isTouchingEqModeList"
            )
            return
        }
        JL_Log.d(TAG, "updateSoundEffectMode", "scroll -> $position")
        recyclerView.scrollToPosition(position)
    }

    private fun initVolumeCtrlView(binding: ViewGlassesCtrlBinding) {
        binding.viewVolume.tvVolume.text = context.getString(R.string.device_volume)
        binding.viewVolume.sbVolume.setOnSeekBarChangeListener(volumeSeekBarChangeListener)
        binding.viewVolume.btnMore.setOnClickListener {
            listener.onNavigateToMultiVolume()
        }
    }

    private fun initAIRecordView(binding: ViewGlassesCtrlBinding) {
        if (!isViewInitialized) {
            val root = binding.viewAiRecord.root
            // 克隆空闲状态布局（按钮在左，文字在右）
            idleRecordConstraintSet = ConstraintSet().apply { clone(root) }
            // 构建录制状态布局（文字在左，按钮在右）
            recordingRecordConstraintSet = ConstraintSet().apply { clone(root) }
            recordingRecordConstraintSet.apply {
                clear(R.id.btnRecord, ConstraintSet.START)
                connect(
                    R.id.btnRecord, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START,
                    ViewUtil.dp2px(context, 110)
                )
                clear(R.id.clContent, ConstraintSet.START)
                connect(
                    R.id.clContent,
                    ConstraintSet.START,
                    ConstraintSet.PARENT_ID,
                    ConstraintSet.START,
                    ViewUtil.dp2px(context, 16)
                )
            }
        }
        binding.viewAiRecord.btnRecord.setOnClickListener {
            if (!viewModel.isAIRecording() && viewModel.isNeedAIRecordingGuide()) {
                listener.onShowAIRecordingGuide()
                return@setOnClickListener
            }
            if (viewModel.isAIRecording()) {
                viewModel.stopAIRecording()
            } else {
                viewModel.startAIRecording()
            }
        }
    }

    private fun initFunctionView(binding: ViewGlassesCtrlBinding) {
        val ctx = context
        FunctionAdapter().apply {
            functionAdapter = this
            setOnItemClickListener { _, _, position ->
                if (!viewModel.isConnected()) return@setOnItemClickListener
                val item = functionAdapter?.getItem(position) ?: return@setOnItemClickListener
                listener.onFunctionClick(item.func)
            }
        }
        binding.rvFunction.adapter = functionAdapter!!
        if (isViewInitialized) return
        binding.apply {
            rvFunction.layoutManager = GridLayoutManager(ctx, 2)
            val dp10 = ViewUtil.dp2px(ctx, 10)
            rvFunction.addItemDecoration(
                CommonItemDecoration(
                    ctx, Color.TRANSPARENT,
                    RecyclerView.VERTICAL, dp10
                )
            )
            rvFunction.addItemDecoration(
                CommonItemDecoration(
                    ctx, Color.TRANSPARENT,
                    RecyclerView.HORIZONTAL, dp10
                )
            )
        }
    }

    private fun updateHistoryCtrlUI(
        binding: ViewGlassesCtrlBinding,
        device: BluetoothDevice,
        state: Int
    ) {
        binding.apply {
            if (state == StateCode.CONNECTION_OK) {
                tvDeviceState.gone()
                btnConnectDevice.gone()
                ivProductDesign.apply {
                    val lp = layoutParams as ViewGroup.MarginLayoutParams
                    lp.topMargin = ViewUtil.dp2px(context, 24)
                    lp.bottomMargin = ViewUtil.dp2px(context, 24)
                }
                viewDeviceFuncStatus.root.show()
                btnDeviceSettings.show()
                ivProductDesign.setImageResource(R.drawable.ic_glasses_black)
                val deviceInfo = viewModel.getDeviceInfo(device) ?: return
                deviceInfo.quantity.let {
                    if (it == 0) {
                        viewModel.syncBatteryInfo(device)
                    } else {
                        updateBatteryPower(PowerInfo(it))
                    }
                }
                //USB 在线那盏灯不在这里点了：统一由页面观察 UsbManager.usbOnlineMLD 驱动
                //（它收敛了固件上报的 USB 主机在位，含主动查询与断连清零）
                return
            }
            val isConnecting: Boolean = state == StateCode.CONNECTION_CONNECTING
            btnDeviceSettings.apply {
                if (isConnecting) gone() else show()
            }
            viewDeviceFuncStatus.root.gone()
            tvDeviceState.apply {
                show()
                text = if (isConnecting) context.getString(R.string.connection_connecting)
                else context.getString(R.string.connection_disconnected)
                setTextColor(
                    ContextCompat.getColor(
                        context,
                        if (isConnecting) R.color.blue_3D9AFF else R.color.gray_99000000
                    )
                )
                setCompoundDrawablesWithIntrinsicBounds(
                    if (isConnecting) R.drawable.dot_blue_shape
                    else R.drawable.dot_gray_shape, 0, 0, 0
                )
            }
            ivProductDesign.setImageResource(R.drawable.ic_glasses_disconnect_black)
            btnConnectDevice.apply {
                if (isConnecting) gone() else show()
            }
            ivProductDesign.apply {
                val lp = layoutParams as ViewGroup.MarginLayoutParams
                lp.topMargin = ViewUtil.dp2px(context, if (isConnecting) 24 else 0)
                lp.bottomMargin = ViewUtil.dp2px(context, if (isConnecting) 24 else 0)
            }
        }
    }

    private fun updateSoundEffectModeUI(
        binding: ViewGlassesCtrlBinding,
        device: BluetoothDevice,
        state: Int
    ) {
        binding.apply {
            if (state == StateCode.CONNECTION_OK) {
                viewEqMode.tvSoundEffectsMode.alpha = 1f
                // 不要给这个列表开 isFocusable：它是横向列表、只靠触摸交互，一旦可获焦，
                // 在 ScrollView 高度还没量准的时机被系统选中就会触发 requestChildFocus →
                // scrollToChild，把整页往下滚一截（标题和图标被顶出可视区）
                viewEqMode.rvSoundEffectsMode.apply {
                    alpha = 1f
                    isEnabled = true
                    isClickable = true
                }
                val deviceInfo = viewModel.getDeviceInfo(device) ?: return
                deviceInfo.eqInfo?.let {
                    binding.viewEqMode.btnMore.show()
                    updateSoundEffectMode(it.mode)
                } ?: run {
                    binding.viewEqMode.btnMore.gone()
                    // 请求EQ信息
                    viewModel.syncEqMode(device)
                }
                return
            } else {
                viewEqMode.tvSoundEffectsMode.alpha = 0.5f
                viewEqMode.rvSoundEffectsMode.apply {
                    alpha = 0.5f
                    isEnabled = false
                    isClickable = false
                }
            }
        }
    }

    private fun updateVolumeCtrlUI(
        binding: ViewGlassesCtrlBinding,
        device: BluetoothDevice,
        state: Int
    ) {
        binding.apply {
            if (state == StateCode.CONNECTION_OK) {
                viewVolume.root.alpha = 1f
                viewVolume.btnMore.apply {
                    if (viewModel.isSupportMultiVolume(device)) show() else gone()
                }
                viewVolume.sbVolume.apply {
                    isEnabled = true
                    isClickable = true
                }
                val deviceInfo = viewModel.getDeviceInfo(device) ?: return
                if (deviceInfo.volume == 0 || deviceInfo.maxVol == 0) {
                    // 请求音量信息
                    viewModel.syncVolumeInfo(device)
                } else {
                    updateVolume(
                        VolumeInfo(
                            deviceInfo.maxVol,
                            deviceInfo.volume,
                            deviceInfo.isSupportVolumeSync
                        )
                    )
                }
                return
            }
            viewVolume.root.alpha = 0.5f
            viewVolume.btnMore.gone()
            viewVolume.sbVolume.apply {
                isEnabled = false
                isClickable = false
            }
        }
    }

    private fun updateAIRecordUI(
        binding: ViewGlassesCtrlBinding,
        device: BluetoothDevice,
        state: Int
    ) {
        binding.apply {
            if (state == StateCode.CONNECTION_OK) {
                val isSupportAIRecording = viewModel.isSupportAIRecording(device)
                viewAiRecord.root.apply {
                    alpha = 1.0f
                    if (!isSupportAIRecording) {
                        gone()
                    } else {
                        show()
                    }
                }
                viewAiRecord.btnRecord.apply {
                    isEnabled = true
                    isClickable = true
                }
                if (isSupportAIRecording) {
                    // 带上已知时长：本页不是发起方时（如 AI 对话的工具开的录音），拿 0 去铺会让
                    // 标题先闪一下 00:00 再等下一秒的设备广播
                    toggleRecordState(viewModel.isAIRecording(device), viewModel.recordingDuration)
                }
                return
            }
            viewAiRecord.root.alpha = 0.5f
            viewAiRecord.btnRecord.apply {
                isEnabled = false
                isClickable = false
            }
        }
    }

    private fun updateFunctionUI(
        binding: ViewGlassesCtrlBinding,
        device: BluetoothDevice,
        state: Int
    ) {
        binding.apply {
            if (state == StateCode.CONNECTION_OK) {
                binding.rvFunction.apply {
                    alpha = 1.0f
                    isEnabled = true
                    isClickable = true
                }
                loadFunction(device)
                return
            }
            binding.rvFunction.apply {
                alpha = 0.5f
                isEnabled = false
                isClickable = false
            }
        }
    }

    private fun loadFunction(device: BluetoothDevice) {
        val funcList = mutableListOf<FunctionItem>()
        if (viewModel.isSupportRecordingVideo(device)) {
            funcList.add(
                FunctionItem(
                    FunctionID.FUNC_CAMERA_SETTINGS,
                    context.getString(R.string.func_camera_settings),
                    R.drawable.ic_camera_settings_blue
                )
            )
        }
        if (viewModel.isSupportAITranslation(device)) {
            funcList.add(
                FunctionItem(
                    FunctionID.FUNC_AI_TRANSLATION,
                    context.getString(R.string.func_ai_translation),
                    R.drawable.ic_translation_orange
                )
            )
        }
        if (viewModel.isSupportGestureSettings(device)) {
            funcList.add(
                FunctionItem(
                    FunctionID.FUNC_GESTURE_SETTINGS,
                    context.getString(R.string.func_gesture_settings),
                    R.drawable.ic_gesture_settings_purple
                )
            )
        }
        if (viewModel.isSupportScheduleReminders(device)) {
            funcList.add(
                FunctionItem(
                    FunctionID.FUNC_SCHEDULE_REMINDERS,
                    context.getString(R.string.func_schedule_reminders),
                    R.drawable.ic_schedule_purple
                )
            )
        }
        functionAdapter?.submitList(funcList)
    }

    /**
     * 音量滑块监听：拖动停手后延迟下发，避免连续拖动时频繁下发
     */
    private val volumeSeekBarChangeListener = object : SeekBar.OnSeekBarChangeListener {

        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
        }

        override fun onStartTrackingTouch(seekBar: SeekBar?) {
        }

        override fun onStopTrackingTouch(seekBar: SeekBar?) {
            seekBar?.let {
                uiHandler.removeMessages(MSG_SET_VOLUME)
                uiHandler.sendMessageDelayed(
                    uiHandler.obtainMessage(
                        MSG_SET_VOLUME,
                        it.progress,
                        0
                    ), UPDATE_DELAY
                )
            }
        }
    }

    /**
     * 音效模式列表的触摸追踪：记录手指是否在列表上，供 [scrollSelectedModeIntoView] 判断是否抑制滚动
     */
    private val eqModeTouchListener = object : RecyclerView.SimpleOnItemTouchListener() {

        override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> isTouchingEqModeList = true
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isTouchingEqModeList = false
                    lastEqModeTouchUpTime = SystemClock.uptimeMillis()
                }
            }
            return false
        }
    }
}
