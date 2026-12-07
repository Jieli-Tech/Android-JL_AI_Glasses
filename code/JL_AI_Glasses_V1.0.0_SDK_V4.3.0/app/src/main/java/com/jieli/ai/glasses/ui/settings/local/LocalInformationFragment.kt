package com.jieli.ai.glasses.ui.settings.local

import android.bluetooth.BluetoothDevice
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.os.bundleOf
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.databinding.FragmentLocalInformationBinding
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.ui.base.BluetoothViewModel.Companion.OP_MODIFY_DEVICE_NAME
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.base.DeviceCtrlFragment
import com.jieli.ai.glasses.ui.settings.DeviceSettingsViewModel
import com.jieli.ai.glasses.ui.settings.storage.StorageSpaceFragment
import com.jieli.ai.glasses.ui.widget.dialog.InputTextDialog
import com.jieli.ai.glasses.util.DeviceUtil
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.bluetooth.bean.settings.v0.StorageInformation
import com.jieli.bluetooth.utils.JL_Log

/**
 * LocalInformationFragment
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/24
 * note: 本机信息界面
 */
class LocalInformationFragment : DeviceCtrlFragment() {

    private lateinit var viewModel: DeviceSettingsViewModel
    private lateinit var binding: FragmentLocalInformationBinding

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentLocalInformationBinding.inflate(inflater, container, false).also {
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
            DeviceSettingsViewModel.Factory(device)
        )[DeviceSettingsViewModel::class]
        initUI()
        addObservers()
        viewModel.getStorageInfo()?.let {
            ViewUtil.updateSettingsText(
                binding.viewStorageInfo,
                value = printStorageInfo(it),
                isShowArrow = true
            )
        } ?: run {
            viewModel.syncStorageInfo()
        }
    }

    override fun getBluetoothViewModel(): BluetoothViewModel = viewModel

    override fun addObservers() {
        super.addObservers()
        viewModel.opResultMLD.observe(viewLifecycleOwner) {
            if (it == null) return@observe
            var isNeedShowTips = false
            when (it.op) {
                OP_MODIFY_DEVICE_NAME -> {
                    isNeedShowTips = true
                    dismissLoading()
                }

                BluetoothViewModel.OP_GET_STORAGE_INFO -> {
                    if (it.isSuccess() && it.data is StorageInformation) {
                        val info = it.data as StorageInformation
                        ViewUtil.updateSettingsText(
                            binding.viewStorageInfo,
                            value = printStorageInfo(info),
                            isShowArrow = true
                        )
                    }
                }
            }
            if (isNeedShowTips && !it.isSuccess()) {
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
    }

    private fun initUI() {
        binding.viewTopBar.tvTitle.text = getString(R.string.local_info)
        binding.viewTopBar.btnLeft.setOnClickListener { finish() }

        binding.viewStorageInfo.root.setBackgroundResource(R.drawable.bg_c8_white_shape)
        ViewUtil.updateSettingsText(
            binding.viewDeviceName, getString(R.string.device_name),
            value = viewModel.getDeviceName(), isShowArrow = true
        ) {
            showInputNameDialog()
        }
        ViewUtil.updateSettingsText(
            binding.viewChipName, getString(R.string.chip_name),
            value = viewModel.getChipName(), isShowArrow = false
        )
        ViewUtil.updateSettingsText(
            binding.viewDeviceMac, getString(R.string.device_mac),
            value = viewModel.device.address, isShowArrow = false
        )
        ViewUtil.updateSettingsText(
            binding.viewFirmwareVersion, getString(R.string.system_version),
            value = viewModel.getFirmwareVersion(), isShowArrow = false
        )

        ViewUtil.updateSettingsText(
            binding.viewStorageInfo, getString(R.string.storage_space),
            value = "", isShowArrow = false
        ) {
            viewModel.getStorageInfo()?.let {
                goToStorageSpaceFragment(it)
            }
        }
    }

    private fun showInputNameDialog() {
        if (!isFragmentValid) return
        InputTextDialog.show(
            childFragmentManager,
            getString(R.string.modify_device_name),
            getString(R.string.hint_change_device_name),
            DeviceUtil.getDeviceName(requireContext(), viewModel.device),
            15
        ) { _, value ->
            val deviceName = viewModel.getDeviceName()
            if (value == deviceName) {
                JL_Log.d(TAG, "showInputNameDialog", "Device Name not changed.")
                return@show
            }
            showLoading()
            viewModel.modifyDeviceName(value)
        }
    }


    private fun goToStorageSpaceFragment(info: StorageInformation) {
        CommonActivity.startActivity(
            requireContext(), StorageSpaceFragment::class.java.canonicalName,
            bundleOf(Constants.KEY_BLUETOOTH_DEVICE to viewModel.device,
                Constants.KEY_STORAGE_INFO to info)
        )
    }

    private fun printStorageInfo(info: StorageInformation): String {
        return "${FileUtil.formatFileSize(info.usedSize)} / ${FileUtil.formatFileSize(info.totalSize)}"
    }
}