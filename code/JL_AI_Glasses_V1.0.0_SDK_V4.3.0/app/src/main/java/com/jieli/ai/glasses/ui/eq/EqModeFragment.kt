package com.jieli.ai.glasses.ui.eq

import android.bluetooth.BluetoothDevice
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.model.device.SoundEffectMode
import com.jieli.ai.glasses.data.model.eq.EqGain
import com.jieli.ai.glasses.databinding.FragmentEqModeBinding
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.ui.base.DeviceCtrlFragment
import com.jieli.ai.glasses.ui.glasses.SoundEffectModeAdapter
import com.jieli.ai.glasses.ui.widget.decoration.CommonItemDecoration
import com.jieli.ai.glasses.ui.widget.decoration.EqualSpaceLayoutHelper
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.bluetooth.bean.device.eq.EqInfo
import com.jieli.bluetooth.utils.JL_Log
import kotlinx.coroutines.launch

/**
 * EqModeFragment
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/6/3 18:47
 * note: EQ模式界面
 */
class EqModeFragment : DeviceCtrlFragment() {

    companion object {
        fun newInstance() = EqModeFragment()
    }

    private lateinit var viewModel: EqModeViewModel
    private lateinit var binding: FragmentEqModeBinding

    private lateinit var adapter: SoundEffectModeAdapter

    private lateinit var gainAdapter: EqGainAdapter

    private var equalSpaceHelper: EqualSpaceLayoutHelper? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentEqModeBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    @Suppress("DEPRECATION")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val device = arguments?.getParcelable<BluetoothDevice>(Constants.KEY_BLUETOOTH_DEVICE)
        if (null == device) {
            finish()
            return
        }
        targetDevice = device
        viewModel = ViewModelProvider(this, EqModeViewModel.Factory(device))[EqModeViewModel::class]
        initUI()
        addObservers()
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshEqInfo()
    }

    override fun getBluetoothViewModel(): BluetoothViewModel = viewModel

    override fun onDestroy() {
        super.onDestroy()
        equalSpaceHelper?.let {
            it.release()
            equalSpaceHelper = null
        }
    }

    override fun addObservers() {
        super.addObservers()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.eqInfo.collect { info ->
                    JL_Log.d(TAG, "eqInfo", "" + info)
                    // 拖动中不刷新：否则设备回传会把手指正在拖的位置顶回去
                    if (gainAdapter.isDragging) return@collect
                    info?.let { updateEqInfo(it) }
                }
            }
        }
        viewModel.opResultMLD.observe(viewLifecycleOwner) {
            if (it == null || it.isSuccess()) return@observe
            if (it.op == BluetoothViewModel.OP_SET_EQ_MODE) {
                viewModel.syncEqMode()
            } else if (it.op == BluetoothViewModel.OP_SYNC_EQ_INFO) {
                finish(300)
            }
            showError(
                BluetoothViewModel.printOpFailedMsg(
                    requireContext(),
                    it.op,
                    it.code,
                    it.message
                )
            )
        }
    }

    private fun initUI() {
        binding.viewTopBar.tvTitle.text = getString(R.string.sound_effects_mode)
        binding.viewTopBar.btnLeft.setOnClickListener { _ ->
            finish()
        }

        binding.btnReset.setOnClickListener { _ ->
            viewModel.resetEqMode()
        }

        adapter = SoundEffectModeAdapter()
        adapter.setOnItemClickListener { _, _, position ->
            val item = adapter.getItem(position) ?: return@setOnItemClickListener
            if (adapter.isSelectedItem(item)) return@setOnItemClickListener
            viewModel.setEqMode(item.mode)
        }
        binding.rvEqMode.layoutManager = GridLayoutManager(requireContext(), 4)
        binding.rvEqMode.adapter = adapter
        binding.rvEqMode.addItemDecoration(
            CommonItemDecoration(
                requireContext(),
                ContextCompat.getColor(requireContext(), R.color.transparent),
                RecyclerView.VERTICAL, ViewUtil.dp2px(requireContext(), 23)
            )
        )

        gainAdapter = EqGainAdapter(lifecycleScope) {
            viewModel.setEqMode(it)
        }
        binding.rvEqFrequency.layoutManager =
            LinearLayoutManager(requireContext(), RecyclerView.HORIZONTAL, false)
        // 关闭 item 变更动画，避免增益条在差异刷新时出现交叉淡入淡出的闪烁
        binding.rvEqFrequency.itemAnimator = null
        binding.rvEqFrequency.adapter = gainAdapter
        equalSpaceHelper = EqualSpaceLayoutHelper(
            binding.rvEqFrequency,
            minItemSize = ViewUtil.dp2px(requireContext(), 48),
            divideCount = 7
        )

        binding.tvMaxVale.text = "+12"
        binding.tvMedian.text = "0"
        binding.tvMinVale.text = "-12"
    }

    private fun updateEqInfo(eqInfo: EqInfo) {
        val mode = eqInfo.mode
        updateResetButton(eqInfo)
        loadEqModeList(mode)
        adapter.selectedItem?.let {
            binding.tvModeName.text = it.name
        }
        val frequencyArray = eqInfo.freqs
        val gains: IntArray = eqInfo.value?.map { value ->
            value.toInt()
        }?.toIntArray() ?: intArrayOf()
        val itemList = mutableListOf<EqGain>()
        for ((index, freq) in frequencyArray.withIndex()) {
            val gain = if (index >= gains.size) 0 else gains[index]
            itemList.add(EqGain(mode, freq, isDynamicEq = eqInfo.isDynamic, gain = gain))
        }
        gainAdapter.submitList(itemList)
    }

    private fun updateResetButton(eqInfo: EqInfo) {
        val enable = isResetEnable(eqInfo)
        binding.btnReset.isEnabled = enable
        binding.btnReset.isClickable = enable
        binding.btnReset.setTextColor(
            ContextCompat.getColor(
                requireContext(),
                if (enable) R.color.text_color else R.color.gray_33000000
            )
        )
    }

    /**
     * 自定义模式、且存在非 0 增益时才可重置（对齐官方 isEnableResetBtn）：
     * 增益已经全 0 就没有可重置的内容，按钮置灰，作为「已重置」的反馈。
     */
    private fun isResetEnable(eqInfo: EqInfo): Boolean {
        if (eqInfo.mode != EqInfo.MODE_CUSTOM) return false
        val value = eqInfo.value ?: return true
        return value.any { it != 0.toByte() }
    }

    private fun loadEqModeList(mode: Int) {
        val modes = mutableListOf<SoundEffectMode>()
        modes.add(
            SoundEffectMode(
                EqInfo.MODE_STANDARD,
                getString(R.string.eq_standard_mode),
                R.drawable.ic_eq_standard_black,
                R.drawable.ic_eq_standard_white
            )
        )
        modes.add(
            SoundEffectMode(
                EqInfo.MODE_ROCK,
                getString(R.string.eq_rock_mode),
                R.drawable.ic_eq_rock_black,
                R.drawable.ic_eq_rock_white
            )
        )
        modes.add(
            SoundEffectMode(
                EqInfo.MODE_POPULAR,
                getString(R.string.eq_pop_mode),
                R.drawable.ic_eq_pop_black,
                R.drawable.ic_eq_pop_white
            )
        )
        modes.add(
            SoundEffectMode(
                EqInfo.MODE_CLASSICAL,
                getString(R.string.eq_classic_mode),
                R.drawable.ic_eq_classic_black,
                R.drawable.ic_eq_classic_white
            )
        )
        modes.add(
            SoundEffectMode(
                EqInfo.MODE_JAZZ,
                getString(R.string.eq_jazz_mode),
                R.drawable.ic_eq_jazz_black,
                R.drawable.ic_eq_jazz_white
            )
        )
        modes.add(
            SoundEffectMode(
                EqInfo.MODE_COUNTRY,
                getString(R.string.eq_country_mode),
                R.drawable.ic_eq_country_black,
                R.drawable.ic_eq_country_white
            )
        )
        modes.add(
            SoundEffectMode(
                EqInfo.MODE_CUSTOM,
                getString(R.string.eq_custom_mode),
                R.drawable.ic_eq_custom_black,
                R.drawable.ic_eq_custom_white
            )
        )
        adapter.submitList(modes)
        adapter.updateSelectedItemByMode(mode)
    }
}