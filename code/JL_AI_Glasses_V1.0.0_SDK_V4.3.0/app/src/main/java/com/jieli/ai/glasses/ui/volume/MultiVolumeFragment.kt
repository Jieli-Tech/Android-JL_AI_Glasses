package com.jieli.ai.glasses.ui.volume

import android.bluetooth.BluetoothDevice
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.databinding.FragmentMultiVolumeBinding
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.ui.base.DeviceCtrlFragment
import com.jieli.bluetooth.bean.device.voice.VolumeInfo

/**
 * MultiVolumeFragment
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/8
 * note: 调整多通道音量界面
 */
class MultiVolumeFragment : DeviceCtrlFragment() {

    companion object {

        private const val UPDATE_DELAY = 200L
        private const val MSG_SET_VOLUME = 0x1010

        private const val FLAG_SYSTEM_VOLUME = 0x01
        private const val FLAG_CALL_VOLUME = 0x02
        private const val FLAG_MEDIA_VOLUME = 0x04

        fun newInstance(): MultiVolumeFragment {
            return MultiVolumeFragment()
        }
    }

    private lateinit var binding: FragmentMultiVolumeBinding
    private lateinit var viewModel: MultiVolumeViewModel

    /**
     * UI处理
     */
    private val uiHandler = Handler(Looper.getMainLooper()) {
        if (it.what == MSG_SET_VOLUME) {
            if (it.obj is VolumeInfo) {
                viewModel.adjustMultiVolume(it.obj as VolumeInfo)
            }
        }
        return@Handler true
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentMultiVolumeBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    @Suppress("DEPRECATION")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val device = arguments?.getParcelable<BluetoothDevice>(Constants.KEY_BLUETOOTH_DEVICE)
        if (device == null) {
            finish()
            return
        }
        viewModel = ViewModelProvider(
            this,
            MultiVolumeViewModel.Factory(device)
        )[MultiVolumeViewModel::class.java]
        initUI()
        addObservers()
        viewModel.syncVolumeInfo()
    }

    override fun getBluetoothViewModel(): BluetoothViewModel = viewModel

    override fun addObservers() {
        super.addObservers()
        viewModel.opResultMLD.observe(viewLifecycleOwner) {
            if (it == null || it.isSuccess()) return@observe
            if (it.op != BluetoothViewModel.OP_SYNC_VOLUME_INFO && it.op != BluetoothViewModel.OP_SET_VOLUME) return@observe
            val tips =
                BluetoothViewModel.printOpFailedMsg(requireContext(), it.op, it.code, it.message)
            if (it.op == BluetoothViewModel.OP_SYNC_VOLUME_INFO) {
                finish(500L) {
                    showTips(tips)
                }
            } else {
                showTips(tips)
            }
        }
        viewModel.volumeInfoMLD.observe(viewLifecycleOwner) {
            if (it == null) return@observe
            updateVolumeInfo(it)
        }
    }

    private fun initUI() {
        binding.viewTopBar.tvTitle.text = getString(R.string.device_volume)
        binding.viewTopBar.btnLeft.setOnClickListener { finish() }

        binding.viewSystemVolume.sbVolume.setOnSeekBarChangeListener(
            CustomSeekBarChangeListener(
                FLAG_SYSTEM_VOLUME
            )
        )
        binding.viewCallVolume.sbVolume.setOnSeekBarChangeListener(
            CustomSeekBarChangeListener(
                FLAG_CALL_VOLUME
            )
        )
        binding.viewMediaVolume.sbVolume.setOnSeekBarChangeListener(
            CustomSeekBarChangeListener(
                FLAG_MEDIA_VOLUME
            )
        )

        binding.viewSystemVolume.tvVolume.text = getString(R.string.system_volume)
        binding.viewCallVolume.tvVolume.text = getString(R.string.call_volume)
        binding.viewMediaVolume.tvVolume.text = getString(R.string.media_volume)

    }

    private fun updateVolumeInfo(volumeInfo: VolumeInfo) {
        if (!isFragmentValid) return
        binding.viewSystemVolume.sbVolume.let {
            if (it.max != volumeInfo.maxVol) {
                it.max = volumeInfo.maxVol
            }
            it.progress = volumeInfo.volume
        }
        binding.viewCallVolume.sbVolume.let {
            if (it.max != volumeInfo.maxVol) {
                it.max = volumeInfo.maxVol
            }
            it.progress = volumeInfo.callVolume
        }
        binding.viewMediaVolume.sbVolume.let {
            if (it.max != volumeInfo.maxVol) {
                it.max = volumeInfo.maxVol
            }
            it.progress = volumeInfo.mediaVolume
        }
    }

    private inner class CustomSeekBarChangeListener(private val flag: Int) :
        SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(
            seekBar: SeekBar?,
            progress: Int,
            fromUser: Boolean
        ) {

        }

        override fun onStartTrackingTouch(seekBar: SeekBar?) {

        }

        override fun onStopTrackingTouch(seekBar: SeekBar?) {
            seekBar?.let {
                val sysVol = binding.viewSystemVolume.sbVolume.progress
                val callVol = binding.viewCallVolume.sbVolume.progress
                val mediaVol = binding.viewMediaVolume.sbVolume.progress
                val volumeInfo = VolumeInfo(
                    viewModel.getMaxVolume(), sysVol, viewModel.isSupportSyncVolume(),
                    viewModel.isSupportMultiVolume(), mediaVol, callVol
                )
                uiHandler.removeMessages(MSG_SET_VOLUME)
                uiHandler.sendMessageDelayed(
                    uiHandler.obtainMessage(
                        MSG_SET_VOLUME,
                        flag,
                        0,
                        volumeInfo
                    ), UPDATE_DELAY
                )
            }
        }
    }
}