package com.jieli.ai.glasses.ui.function.camera

import android.bluetooth.BluetoothDevice
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.databinding.FragmentCameraSettingsBinding
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.ui.base.DeviceCtrlFragment
import com.jieli.ai.glasses.ui.widget.dialog.select.SelectParam
import com.jieli.ai.glasses.ui.widget.dialog.select.SelectParamDialog
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.show
import com.jieli.bluetooth.bean.av.RecordVideoSettings

/**
 * CameraSettingsFragment
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/5
 * note: 相机设置界面
 */
class CameraSettingsFragment : DeviceCtrlFragment() {

    companion object {

        private const val ID_15_SEC = 15

        private const val ID_30_SEC = 30

        private const val ID_60_SEC = 60

        private const val ID_3_MIN = 180

        private const val ID_9_MIN = 540

        private fun getDurationName(duration: Int): String {
            val min = duration / 60 % 60
            val sec = duration % 60
            if (min > 1) {
                return "${min}min"
            } else if (min == 1) {
                return "60s"
            }
            return "${sec}s"
        }

    }

    private lateinit var binding: FragmentCameraSettingsBinding
    private lateinit var viewModel: CameraSettingsViewModel


    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentCameraSettingsBinding.inflate(inflater, container, false).also {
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
        viewModel = ViewModelProvider(
            this,
            CameraSettingsViewModel.Factory(device)
        )[CameraSettingsViewModel::class.java]
        initUI()
        addObservers()
        viewModel.readRecordVideoSettings()
    }

    override fun getBluetoothViewModel(): BluetoothViewModel = viewModel

    override fun addObservers() {
        super.addObservers()
        viewModel.functionDataMLD.observe(viewLifecycleOwner) {
            if (it == null || it.op != BluetoothViewModel.OP_SET_VIDEO_RECORDING_SETTINGS) return@observe
            if (it.data is RecordVideoSettings) {
                val settings = it.data as RecordVideoSettings
                updateCameraSettings(settings)
            }
        }
        viewModel.opResultMLD.observe(viewLifecycleOwner) {
            if (it == null || it.isSuccess()) return@observe
            if (it.op != BluetoothViewModel.OP_READ_VIDEO_RECORDING_SETTINGS &&
                it.op != BluetoothViewModel.OP_SET_VIDEO_RECORDING_SETTINGS
            ) return@observe
            showError(
                BluetoothViewModel.printOpFailedMsg(
                    requireContext(),
                    it.op, it.code, it.message
                )
            )
        }
    }

    private fun initUI() {
        binding.viewTopBar.tvTitle.text = getString(R.string.func_camera_settings)
        binding.viewTopBar.btnLeft.setOnClickListener { finish() }

        binding.viewDuration.root.setBackgroundResource(R.drawable.bg_c8_white_shape)

        ViewUtil.updateSettingsText(
            binding.viewDuration, getString(R.string.video_recording_duration), null, "",
            isShowArrow = true
        ) {
            val itemList = mutableListOf<SelectParam>()
            itemList.add(SelectParam(ID_15_SEC, getDurationName(ID_15_SEC), ID_15_SEC))
            itemList.add(SelectParam(ID_30_SEC, getDurationName(ID_30_SEC), ID_30_SEC))
            itemList.add(SelectParam(ID_60_SEC, getDurationName(ID_60_SEC), ID_60_SEC))
            itemList.add(SelectParam(ID_3_MIN, getDurationName(ID_3_MIN), ID_3_MIN))
            itemList.add(SelectParam(ID_9_MIN, getDurationName(ID_9_MIN), ID_9_MIN))
            var selectedItem: SelectParam? = null
            viewModel.getRecordVideoSettings()?.duration?.let { duration ->
                val maxDuration = duration.maxDuration
                selectedItem = SelectParam(maxDuration, getDurationName(maxDuration), maxDuration)
            }

            SelectParamDialog.Builder(
                getString(R.string.video_recording_duration),
                itemList, selectedItem
            ) { _, item ->
                viewModel.getRecordVideoSettings()?.let {
                    val clone = it.cloneObject()
                    clone.duration?.maxDuration = item.id
                    viewModel.setRecordVideoSettings(clone)
                }
            }.build().show(childFragmentManager, SelectParamDialog::class.simpleName)
        }

        binding.viewDuration.root.gone()
    }

    private fun updateCameraSettings(settings: RecordVideoSettings) {
        if (!isFragmentValid) return
        val duration = settings.duration
        if (null == duration) {
            binding.viewDuration.root.gone()
            return
        }
        binding.viewDuration.root.show()
        ViewUtil.updateSettingsText(
            binding.viewDuration,
            value = ViewUtil.formatSecond(duration.maxDuration)
        )
    }

}