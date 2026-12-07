package com.jieli.ai.glasses.ui.widget.dialog.pair

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Spannable
import android.text.SpannableString
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.device.ScanDevice
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.databinding.DialogPairDeviceBinding
import com.jieli.ai.glasses.ui.widget.decoration.CommonItemDecoration
import com.jieli.ai.glasses.ui.widget.dialog.CommonDialog
import com.jieli.ai.glasses.ui.widget.dialog.TipsDialog
import com.jieli.ai.glasses.util.PermissionUtil
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.hide
import com.jieli.ai.glasses.util.show
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log

/**
 * PairDeviceDialog
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/18
 * note: 配对设备对话框
 */
class PairDeviceDialog private constructor(builder: Builder) : CommonDialog(builder) {

    private lateinit var binding: DialogPairDeviceBinding
    private lateinit var viewModel: PairDeviceViewModel

    private lateinit var adapter: ScanDeviceAdapter

    private lateinit var openBtLauncher: ActivityResultLauncher<Intent>

    private lateinit var openGpsLauncher: ActivityResultLauncher<Intent>

    private var isDismiss = false

    /**
     * 本次扫描是否已经提示过「可尝试打开定位」
     *
     * Android 12+ 声明 neverForLocation 后扫描不再依赖定位服务，但个别 ROM 仍有
     * 「定位关闭时扫描结果为空」的差异。只在超时且列表为空时软提示一次，不阻断重试。
     */
    private var locationHintShown = false

    override fun createView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        DialogPairDeviceBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        openBtLauncher =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                if (BluetoothUtil.isBluetoothEnable()) {
                    tryToExecuteFlow()
                }
            }
        openGpsLauncher =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                if (it.resultCode == Activity.RESULT_OK) {
                    tryToExecuteFlow()
                }
            }
        viewModel = ViewModelProvider(this)[PairDeviceViewModel::class.java]
        initUI()
        addObserver()
    }

    override fun onResume() {
        super.onResume()
        val state = viewModel.currentPairState()
        if (state.state == PairDeviceViewModel.PAIR_STATE_STOP && !state.isSuccess()) {
            tryToExecuteFlow()
        }
    }

    override fun onPause() {
        super.onPause()
        if (viewModel.isScanning()) {
            viewModel.stop()
        }
    }

    private fun initUI() {
        binding.btnOperation.setOnClickListener {
            val state = viewModel.currentPairState().also {
                JL_Log.d(
                    tag,
                    "btnOperation",
                    "state : ${PairDeviceViewModel.printPairState(it.state)}"
                )
            }
            when (state.state) {
                PairDeviceViewModel.PAIR_STATE_SCANNING -> {
                    isDismiss = true
                    viewModel.stop()
                }

                PairDeviceViewModel.PAIR_STATE_FOUND_DEVICE,
                PairDeviceViewModel.PAIR_STATE_PREPARE -> {
                    val scanDevice = adapter.selectedItem ?: return@setOnClickListener
                    viewModel.execute(scanDevice)
                }

                PairDeviceViewModel.PAIR_STATE_IDLE,
                PairDeviceViewModel.PAIR_STATE_STOP -> {
                    if (state.state == PairDeviceViewModel.PAIR_STATE_STOP && state.isSuccess()) {
                        dismiss()
                        return@setOnClickListener
                    }
                    tryToExecuteFlow()
                }
            }
        }

        binding.btnClose.setOnClickListener {
            isDismiss = true
            if (viewModel.isPairing()) {
                //配对中关闭：先取消配对流程(断开连接中设备)，再由状态回调统一 dismiss
                viewModel.stop()
            } else {
                dismiss()
            }
        }

        val tips = getString(R.string.tips_not_found_device)
        val clickText = getString(R.string.manual_pairing);
        val startPos = tips.length
        val endPos = startPos + clickText.length
        val span = SpannableString("${tips}$clickText")
        span.setSpan(object : ClickableSpan() {
            override fun onClick(widget: View) {
                openBtLauncher.launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }

        }, startPos, endPos, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE)
        span.setSpan(
            ForegroundColorSpan(resources.getColor(R.color.blue_3D9AFF)),
            startPos,
            endPos,
            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        binding.tvTips.text = span
        binding.tvTips.movementMethod = LinkMovementMethod.getInstance()
        binding.tvTips.isLongClickable = false

        adapter = ScanDeviceAdapter().apply {
            setOnItemClickListener { _, _, position ->
                val item = adapter.getItem(position) ?: return@setOnItemClickListener
                adapter.selectedItem = item
            }
        }
        binding.rvDevice.layoutManager = LinearLayoutManager(requireContext())
        binding.rvDevice.adapter = adapter
        binding.rvDevice.addItemDecoration(
            CommonItemDecoration(
                requireContext(), Color.TRANSPARENT, RecyclerView.VERTICAL,
                ViewUtil.dp2px(requireContext(), 12)
            )
        )
    }

    private fun addObserver() {
        viewModel.pairStateMLD.observe(viewLifecycleOwner) {
            updateStateUI(it)
        }
    }

    private fun updateStateUI(state: StateResult<Any>) {
        when (state.state) {
            PairDeviceViewModel.PAIR_STATE_IDLE -> {
                isCancelable = true
                updateIdleStateUI()
            }

            PairDeviceViewModel.PAIR_STATE_SCANNING -> {
                isCancelable = false
                locationHintShown = false
                requireActivity().window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                updateScanningUI()
            }

            PairDeviceViewModel.PAIR_STATE_FOUND_DEVICE -> {
                isCancelable = true
                updateFoundDeviceUI(state)
            }

            PairDeviceViewModel.PAIR_STATE_PREPARE -> {
                isCancelable = true
            }

            PairDeviceViewModel.PAIR_STATE_PAIRING -> {
                //连接/配对期间禁止点外部与返回键关闭：中途打断连接会让设备停在半连接状态。
                //但标题栏的关闭图标必须保留，且点击时会先中止连接再关闭对话框，否则连接异常时用户会被困在「配对中」。
                isCancelable = false
                updatePairingDeviceUI(state)
            }

            PairDeviceViewModel.PAIR_STATE_STOP -> {
                isCancelable = true
                requireActivity().window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (state.code == ErrorCode.SUB_ERR_OPERATION_CANCEL && isDismiss) { //用户取消操作
                    isDismiss = false
                    dismiss()
                    return
                }
                updatePairingDeviceResultUI(state)
            }
        }
    }

    private fun updateIdleStateUI() {
        binding.tvState.text = getString(R.string.ready_pairing)
        binding.btnClose.gone()
        binding.tvMessage.gone()
        binding.flContainer.gone()
        binding.scrollPairingTips.show()
        binding.tvTips.hide()
        binding.btnOperation.apply {
            isEnabled = true
            alpha = 1.0f
            setBackgroundResource(R.drawable.bg_btn_c25_blue_gray_selector)
            setTextColor(ContextCompat.getColor(requireContext(), R.color.white))
            text = getString(R.string.next_step)
        }
    }

    private fun updateScanningUI() {
        binding.tvState.text = getString(R.string.device_scanning)
        binding.btnClose.gone()
        binding.tvMessage.gone()
        binding.viewPairingDeviceTips.root.gone()
        binding.scrollPairingTips.gone()
        binding.flContainer.show()
        binding.rvDevice.gone()
        binding.tvTips.show()
        binding.ivScanAnim.show()
        Glide.with(GlassesApplication.application)
            .asGif()
            .load(R.drawable.anim_search_device)
            .diskCacheStrategy(DiskCacheStrategy.DATA)
            .into(binding.ivScanAnim)
        adapter.submitList(mutableListOf())
        binding.btnOperation.apply {
            isEnabled = true
            alpha = 1.0f
            setBackgroundResource(R.drawable.bg_btn_c25_gray_white_selector)
            setTextColor(ContextCompat.getColor(requireContext(), R.color.black))
            text = getString(R.string.cancel)
        }
    }


    @SuppressLint("NotifyDataSetChanged")
    private fun updateFoundDeviceUI(state: StateResult<Any>) {
        binding.ivScanAnim.gone()
        binding.rvDevice.show()
        binding.tvTips.hide()
        if (adapter.items.isEmpty()) {
            binding.tvState.text = getString(R.string.device_scanning)
            binding.tvMessage.let {
                it.show()
                it.text = getString(R.string.tips_select_device)
            }
            binding.btnOperation.apply {
                isEnabled = true
                alpha = 1.0f
                setBackgroundResource(R.drawable.bg_btn_c25_blue_gray_selector)
                setTextColor(ContextCompat.getColor(requireContext(), R.color.white))
                text = getString(R.string.start_pairing)
            }
        }
        if (state.data is ScanDevice) {
            val scanDevice = (state.data as ScanDevice)
            adapter.add(scanDevice)
            if (adapter.selectedItem == null && adapter.items.size == 1) {
                adapter.selectedItem = scanDevice
            } else {
                adapter.notifyDataSetChanged()
            }
        }

    }

    private fun updatePairingDeviceUI(state: StateResult<Any>) {
        binding.btnClose.show()
        binding.tvMessage.gone()
        binding.ivScanAnim.gone()
        binding.tvTips.hide()
        binding.rvDevice.show()
        binding.tvState.text = getString(R.string.pairing)
        if (state.data is ScanDevice) {
            val scanDevice = (state.data as ScanDevice)
            if (!adapter.isSelectedItem(scanDevice) || adapter.items.size > 1) {
                adapter.submitList(listOf(scanDevice))
                adapter.selectedItem = scanDevice
            }
        }
        binding.btnOperation.apply {
            isEnabled = false
            alpha = 0.38f
            setBackgroundResource(R.drawable.bg_btn_c25_blue_shape)
            setTextColor(ContextCompat.getColor(requireContext(), R.color.white))
            text = getString(R.string.start_pairing)
        }
    }

    private fun updatePairingDeviceResultUI(state: StateResult<Any>) {
        val result =
            getString(if (state.isSuccess()) R.string.pairing_successful else R.string.pairing_failed)
        binding.tvState.text = result
        binding.tvMessage.gone()
        binding.tvTips.hide()
        if (state.isSuccess()) {
            binding.btnClose.gone()
            binding.ivScanAnim.gone()
            binding.rvDevice.show()
            if (state.data is ScanDevice) {
                val scanDevice = (state.data as ScanDevice)
                if (!adapter.isSelectedItem(scanDevice) || adapter.items.size > 1) {
                    adapter.submitList(listOf(scanDevice))
                    adapter.selectedItem = scanDevice
                }
            }
            binding.btnOperation.apply {
                isEnabled = true
                alpha = 1.0f
                setBackgroundResource(R.drawable.bg_btn_c25_blue_gray_selector)
                setTextColor(ContextCompat.getColor(requireContext(), R.color.white))
                text = getString(R.string.finish)
            }
        } else {
            binding.rvDevice.gone()
            binding.btnClose.show()
            binding.ivScanAnim.show()
            binding.ivScanAnim.setImageResource(R.drawable.ic_failure_gray)
            binding.btnOperation.apply {
                isEnabled = true
                alpha = 1.0f
                setBackgroundResource(R.drawable.bg_btn_c25_gray_white_selector)
                setTextColor(ContextCompat.getColor(requireContext(), R.color.black))
                text = getString(R.string.retry)
            }
            showLocationHintIfNeeded(state)
        }
    }

    /**
     * 扫描超时且一台设备都没找到时，按需提示「可尝试打开定位」
     *
     * Android 12+ 已声明 neverForLocation，正常机型不依赖定位服务；但个别 ROM 仍有
     * 「定位关闭时扫描为空」的差异，这里只做软提示，不阻断重试。
     */
    private fun showLocationHintIfNeeded(state: StateResult<Any>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (locationHintShown) return
        if (state.code != ErrorCode.SUB_ERR_NOT_FOUND_DATA) return
        if (adapter.items.isNotEmpty()) return
        if (PermissionUtil.isLocationServiceEnable(requireContext())) return
        locationHintShown = true
        showTips(getString(R.string.tips_ble_scan_location_hint))
    }

    private fun tryToExecuteFlow() {
        if (BluetoothUtil.isBluetoothEnable()) {
            //Android 12+ 扫描不再依赖定位服务，关了定位也照样能搜设备
            if (PermissionUtil.isBtScanNeedsLocation()
                && !PermissionUtil.checkGpsProviderEnable(requireContext())
            ) {
                showTipsDialog(
                    getString(R.string.tips_missing_gps_service),
                    CommonUtil.formatString(
                        "%s, %s",
                        getString(R.string.tips_scan_bt_gps_service),
                        getString(R.string.should_we_continue)
                    )
                ) {
                    openGpsLauncher.launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }
                return
            }
            viewModel.execute()
            return
        }
        showTipsDialog(
            getString(R.string.tips_bt_is_close),
            CommonUtil.formatString(
                "%s, %s",
                getString(R.string.tips_open_bt),
                getString(R.string.should_we_continue)
            )
        ) {
            openBtLauncher.launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }
    }

    private fun showTipsDialog(title: String, message: String, handler: () -> Unit) {
        TipsDialog.Builder()
            .title(title)
            .content(message)
            .cancelBtn()
            .confirmBtn { _, _ ->
                handler()
            }.build().show(childFragmentManager, "TipsDialog")
    }

    class Builder : CommonDialog.Builder() {

        init {
            widthRate = 1.0f
            gravity = Gravity.BOTTOM
        }

        override fun build(): PairDeviceDialog = PairDeviceDialog(this)

    }
}