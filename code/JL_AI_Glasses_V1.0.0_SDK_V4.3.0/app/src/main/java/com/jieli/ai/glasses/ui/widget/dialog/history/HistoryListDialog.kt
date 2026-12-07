package com.jieli.ai.glasses.ui.widget.dialog.history

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.util.Consumer
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.getkeepsafe.taptargetview.TapTarget
import com.getkeepsafe.taptargetview.TapTargetSequence
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.history.HistoryDevice
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.databinding.DialogHistoryListBinding
import com.jieli.ai.glasses.ui.glasses.GlassesViewModel
import com.jieli.ai.glasses.ui.widget.decoration.CommonItemDecoration
import com.jieli.ai.glasses.ui.widget.dialog.CommonDialog
import com.jieli.ai.glasses.ui.widget.dialog.TipsDialog
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.utils.BluetoothUtil

/**
 * HistoryListDialog
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/21
 * note: 历史列表弹窗
 */
class HistoryListDialog private constructor(builder: Builder) : CommonDialog(builder) {

    private lateinit var binding: DialogHistoryListBinding
    private lateinit var viewModel: GlassesViewModel
    private lateinit var historyListViewModel: HistoryListViewModel

    private lateinit var adapter: HistoryListAdapter

    override fun createView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        DialogHistoryListBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = (builder as Builder).viewModel
        historyListViewModel = ViewModelProvider(this)[HistoryListViewModel::class.java]
        initUI()
        addObserver()
        syncHistoryList()
    }

    override fun onDestroy() {
        super.onDestroy()
        binding.rvHistory.removeCallbacks(showGuideUI)
    }

    private fun initUI() {
        binding.btnAddGlasses.setOnClickListener {
            dismiss()
            if (builder is Builder) {
                builder.addDeviceHandler?.invoke()
            }
        }

        adapter = HistoryListAdapter()
        adapter.setOnItemClickListener { _, _, position ->
            val item = adapter.getItem(position) ?: return@setOnItemClickListener
            when (item.state) {
                StateCode.CONNECTION_OK -> {
                    if (!item.isUsing && viewModel.isMultiDeviceManagerMode()) {
                        //切换正在使用设备
                        BluetoothUtil.getRemoteDevice(item.history.address)?.let {
                            viewModel.switchConnectedDevice(it)
                        }
                    }
                }

                StateCode.CONNECTION_DISCONNECT -> {
                    item.state = StateCode.CONNECTION_CONNECTING
                    adapter.notifyItemChanged(adapter.itemIndexOfFirst(item))
                    if (builder is Builder) {
                        builder.reconnectDeviceHandler?.invoke(item.history) {
                            if (!it.isSuccess()) {
                                item.state = StateCode.CONNECTION_DISCONNECT
                                adapter.notifyItemChanged(adapter.itemIndexOfFirst(item))
                            }
                        }
                    }
                }
            }
        }
        adapter.setOnItemLongClickListener { _, _, position ->
            val item = adapter.getItem(position) ?: return@setOnItemLongClickListener true
            if (item.state == StateCode.CONNECTION_CONNECTING) return@setOnItemLongClickListener true
            showRemoveDeviceTipsDialog(item.history)
            return@setOnItemLongClickListener true
        }
        binding.rvHistory.layoutManager = LinearLayoutManager(requireContext())
        binding.rvHistory.adapter = adapter
        binding.rvHistory.addItemDecoration(
            CommonItemDecoration(
                requireContext(), Color.TRANSPARENT,
                RecyclerView.VERTICAL, ViewUtil.dp2px(requireContext(), 16)
            )
        )
    }

    private fun addObserver() {
        viewModel.connectionMLD.observe(this) {
            syncHistoryList()
        }
        viewModel.historyCtrlMLD.observe(viewLifecycleOwner) { stateResult ->
            if (null == stateResult) return@observe
            when (stateResult.state) {
                StateResult.STATE_STOP -> {
                    syncHistoryList()
                }
            }
        }
    }

    private val showGuideUI = Runnable {
        if (!isVisible) return@Runnable
        val itemView =
            binding.rvHistory.findViewHolderForAdapterPosition(0)?.itemView ?: return@Runnable
        val sequence = TapTargetSequence(requireDialog())
            .targets(
                TapTarget.forView(
                    itemView, getString(R.string.click),
                    getString(R.string.tips_click_to_reconnect)
                )
                    .transparentTarget(true)
                    .tintTarget(true)
                    .cancelable(false)
                    .titleTextColor(R.color.white)
                    .titleTextSize(18)
                    .titleTypeface(Typeface.DEFAULT_BOLD)
                    .descriptionTextColor(R.color.white_E6FFFFFF)
                    .descriptionTextSize(15)
                    .outerCircleColor(R.color.blue_3D9AFF)
                    .targetCircleColor(R.color.blue_204DFD),
                TapTarget.forView(
                    itemView, getString(R.string.long_press),
                    getString(R.string.long_press_to_remove_history)
                )
                    .transparentTarget(true)
                    .tintTarget(true)
                    .cancelable(false)
                    .titleTextColor(R.color.text_color)
                    .titleTextSize(18)
                    .titleTypeface(Typeface.DEFAULT_BOLD)
                    .descriptionTextColor(R.color.gray_4D000000)
                    .descriptionTextSize(15)
                    .outerCircleColor(R.color.red_F8E4E4)
                    .targetCircleColor(R.color.red_F53333)
            ).listener(object : TapTargetSequence.Listener {
                override fun onSequenceFinish() {
                    // 所有引导步骤完成
                    historyListViewModel.setNeedHistoryListGuide(false)
                }

                override fun onSequenceStep(
                    lastTarget: TapTarget?,
                    targetClicked: Boolean
                ) {
                    // 每一步被点击或跳过时回调
                    // targetClicked 为 true 表示用户点击了目标，false 表示点击了外部
                }

                override fun onSequenceCanceled(lastTarget: TapTarget?) {
                    // 用户中途取消（点击外部或返回键）
                }
            })
        sequence.start()
    }

    private fun syncHistoryList() {
        val list = viewModel.getHistoryList().map {
            val device = BluetoothUtil.getRemoteDevice(it.address)
            HistoryDevice(it, viewModel.getConnectState(device), viewModel.isUsingDevice(device))
        }
        if (list.isEmpty()) {
            dismiss()
            return
        }
        adapter.submitList(list)

        if (historyListViewModel.isNeedHistoryListGuide()) {
            binding.rvHistory.removeCallbacks(showGuideUI)
            binding.rvHistory.postDelayed(showGuideUI, 100)
        }
    }

    private fun showRemoveDeviceTipsDialog(history: HistoryBluetoothDevice) {
        TipsDialog.Builder()
            .content(getString(R.string.tips_remove_history), true, R.color.black_242424)
            .cancelBtn(isBold = false)
            .confirmBtn { _, _ ->
                viewModel.removeHistory(history)
            }.build().show(childFragmentManager, "Remove_Device_Tips_Dialog")

    }

    class Builder(
        val viewModel: GlassesViewModel,
        val addDeviceHandler: (() -> Unit)? = null,
        val reconnectDeviceHandler: ((
            history: HistoryBluetoothDevice,
            callback: Consumer<OpResult<HistoryBluetoothDevice>>?
        ) -> Unit)? = null
    ) : CommonDialog.Builder() {

        init {
            widthRate = 1.0f
            gravity = Gravity.TOP
            isImmersive = true
        }

        override fun build(): HistoryListDialog = HistoryListDialog(this)

    }
}