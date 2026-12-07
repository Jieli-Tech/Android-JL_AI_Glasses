package com.jieli.ai.glasses.ui.settings.storage

import android.bluetooth.BluetoothDevice
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.databinding.FragmentStorageSpaceBinding
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.ui.base.DeviceCtrlFragment
import com.jieli.ai.glasses.ui.settings.DeviceSettingsViewModel
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.bluetooth.bean.settings.v0.StorageInformation
import com.jieli.bluetooth.utils.CommonUtil


/**
 * StorageSpaceFragment
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/27
 * note: 存储空间界面
 */
class StorageSpaceFragment : DeviceCtrlFragment() {

    private lateinit var viewModel: DeviceSettingsViewModel
    private lateinit var binding: FragmentStorageSpaceBinding

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentStorageSpaceBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    @Suppress("DEPRECATION")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val device = arguments?.getParcelable<BluetoothDevice>(Constants.KEY_BLUETOOTH_DEVICE)
        val info = arguments?.getParcelable<StorageInformation>(Constants.KEY_STORAGE_INFO)
        if (null == device || null == info) {
            finish()
            return
        }
        targetDevice = device
        viewModel = ViewModelProvider(
            this,
            DeviceSettingsViewModel.Factory(device)
        )[DeviceSettingsViewModel::class]
        initUI(info)
        addObservers()
    }

    override fun getBluetoothViewModel(): BluetoothViewModel = viewModel

    override fun addObservers() {
        super.addObservers()
    }

    private fun initUI(info: StorageInformation) {
        binding.viewTopBar.tvTitle.text = getString(R.string.storage_space)
        binding.viewTopBar.btnLeft.setOnClickListener {
            finish()
        }

        binding.pbStorage.setMax(100)
        updateStorageInfo(info)
    }

    private fun updateStorageInfo(info: StorageInformation) {
        val usedStr = FileUtil.formatFileSize(info.usedSize)
        val remainingStr = FileUtil.formatFileSize(info.totalSize - info.usedSize)
        val totalStr = FileUtil.formatFileSize(info.totalSize)
        binding.pbStorage.apply {
            setSubtitleText(
                CommonUtil.formatString(
                    "%s %s/%s",
                    getString(R.string.tips_used_space),
                    usedStr,
                    totalStr
                )
            )
            progress = (info.usedSize * 100 / info.totalSize).toInt()
        }
        binding.tvUsedValue.text = usedStr
        binding.tvRemainingValue.text = remainingStr
    }

}