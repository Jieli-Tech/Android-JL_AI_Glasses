package com.jieli.ai.glasses.ui.settings

import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.os.bundleOf
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.databinding.FragmentDeviceSettingsBinding
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.settings.local.LocalInformationFragment
import com.jieli.ai.glasses.ui.settings.message.MessageNotificationFragment
import com.jieli.ai.glasses.ui.settings.ota.FirmwareOtaFragment
import com.jieli.ai.glasses.ui.settings.reset.ResetFragment
import com.jieli.ai.glasses.ui.widget.dialog.TipsDialog
import com.jieli.ai.glasses.util.NotificationUtil
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.bluetooth.utils.BluetoothUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/**
 * DeviceSettingsFragment
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/14
 * note: 设备设置界面
 */
class DeviceSettingsFragment : BaseFragment() {

    companion object {
        fun newInstance() = DeviceSettingsFragment()
    }

    private lateinit var binding: FragmentDeviceSettingsBinding
    private lateinit var viewModel: DeviceSettingsViewModel

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentDeviceSettingsBinding.inflate(inflater, container, false).also {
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
        viewModel = ViewModelProvider(
            this,
            DeviceSettingsViewModel.Factory(device)
        )[DeviceSettingsViewModel::class]
        initUI()
        addObservers()
        updateFunctionState(viewModel.isDeviceConnected())
    }

    private fun initUI() {
        binding.viewTopBar.tvTitle.text = getString(R.string.glasses_settings)
        binding.viewTopBar.btnLeft.setOnClickListener { finish() }

        binding.viewTakeOffSleep.root.setBackgroundResource(R.drawable.bg_c8_white_shape)
        binding.viewOTA.root.setBackgroundResource(R.drawable.bg_c8_white_shape)
        binding.viewNotificationSettings.root.setBackgroundResource(R.drawable.bg_c8_white_shape)
        binding.viewLocalInfo.root.setBackgroundResource(R.drawable.bg_c8_white_shape)
        binding.viewReset.root.setBackgroundResource(R.drawable.bg_c8_white_shape)

        // 取下睡眠开关
        ViewUtil.updateSettingSwitch(
            binding.viewTakeOffSleep,
            getString(R.string.take_off_sleep),
            getString(R.string.take_off_sleep_desc),
            false
        ) { _, isChecked ->

        }

        // 固件OTA
        ViewUtil.updateSettingsText(
            binding.viewOTA,
            getString(R.string.firmware_ota)
        ) {
            goToFirmwareOtaFragment()
        }

        // 消息通知
        ViewUtil.updateSettingsText(
            binding.viewNotificationSettings,
            getString(R.string.message_notification)
        ) {
            goToMessageNotificationFragment()
        }

        // 本地信息
        ViewUtil.updateSettingsText(
            binding.viewLocalInfo,
            getString(R.string.local_info)
        ) {
            goToLocalInformationFragment()
        }

        // 恢复出厂设置
        ViewUtil.updateSettingsText(
            binding.viewReset,
            getString(R.string.restore_factory_settings)
        ) {
            goToResetFragment()
        }

        // 解除配对
        binding.btnUnPair.setOnClickListener {
            val state = viewModel.historyCtrlMLD.value ?: StateResult.STATE_IDLE
            if (state != StateResult.STATE_WORKING) {
                showRemoveHistoryTipsDialog()
            }
        }
    }


    private fun addObservers() {
        viewModel.connectionMLD.observe(viewLifecycleOwner) {
            if (BluetoothUtil.deviceEquals(it.device, viewModel.device)) {
                updateFunctionState(it.isConnected())
            }
        }
        viewModel.historyCtrlMLD.observe(viewLifecycleOwner) {
            if (null == it || it.op != BluetoothViewModel.OP_REMOVE_HISTORY) return@observe
            if (it.state == StateResult.STATE_WORKING) {
                showLoading()
                return@observe
            }
            dismissLoading()
            if (it.state == StateResult.STATE_STOP) {
                finish(300) {
                    requireActivity().setResult(
                        Activity.RESULT_OK,
                        Intent().putExtra(
                            Constants.KEY_BLUETOOTH_DEVICE, if (it.isSuccess()) {
                                viewModel.device
                            } else null
                        )
                    )
                }
            }
        }
    }

    private fun updateFunctionState(isConnected: Boolean) {
        binding.viewTakeOffSleep.apply {
            root.let {
                it.alpha = if (isConnected) 1f else 0.5f
                it.isEnabled = isConnected
                it.isClickable = isConnected
            }
            sBtnSwitch.let {
                it.isEnabled = isConnected
                it.isClickable = isConnected
            }
        }
        binding.viewOTA.apply {
            root.let {
                it.alpha = if (isConnected) 1f else 0.5f
                it.isEnabled = isConnected
                it.isClickable = isConnected
            }
        }
        binding.viewNotificationSettings.apply {
            root.let {
                it.alpha = if (isConnected) 1f else 0.5f
                it.isEnabled = isConnected
                it.isClickable = isConnected
            }
        }
        binding.viewLocalInfo.apply {
            root.let {
                it.alpha = if (isConnected) 1f else 0.5f
                it.isEnabled = isConnected
                it.isClickable = isConnected
            }
        }
        binding.viewReset.apply {
            root.let {
                it.alpha = if (isConnected) 1f else 0.5f
                it.isEnabled = isConnected
                it.isClickable = isConnected
            }
        }

    }

    private fun goToFirmwareOtaFragment() {
        if (!viewModel.isDeviceConnected()) return
        CommonActivity.startActivity(
            requireContext(), FirmwareOtaFragment::class.java.canonicalName,
            bundleOf(Constants.KEY_BLUETOOTH_DEVICE to viewModel.device)
        )
    }

    private fun goToMessageNotificationFragment() {
        if (!viewModel.isDeviceConnected()) return
        if (!NotificationUtil.isNotificationEnable(requireContext())) {
            TipsDialog.Builder()
                .content(getString(R.string.notification_permission_desc))
                .cancelBtn()
                .confirmBtn(getString(R.string.go_to_setting)) { _, _ ->
                    NotificationUtil.openNotificationEnableSettings(requireContext())
                }.build().show(childFragmentManager, "OpenAppSettingsDialog")
            return
        }
        if (!NotificationUtil.isNotificationServiceEnabled(requireContext())) {
            TipsDialog.Builder()
                .content(getString(R.string.notification_server_listener_desc))
                .cancelBtn()
                .confirmBtn(getString(R.string.go_to_setting)) { _, _ ->
                    NotificationUtil.openNotificationListenerSettings(requireContext())
                }.build().show(childFragmentManager, "OpenNotificationServerDialog")
            return
        }
        CommonActivity.startActivity(
            requireContext(), MessageNotificationFragment::class.java.canonicalName,
            bundleOf(Constants.KEY_BLUETOOTH_DEVICE to viewModel.device)
        )
    }

    private fun goToLocalInformationFragment() {
        if (!viewModel.isDeviceConnected()) return
        CommonActivity.startActivity(
            requireContext(), LocalInformationFragment::class.java.canonicalName,
            bundleOf(Constants.KEY_BLUETOOTH_DEVICE to viewModel.device)
        )
    }

    private fun goToResetFragment() {
        if (!viewModel.isDeviceConnected()) return
        CommonActivity.startActivity(
            requireContext(), ResetFragment::class.java.canonicalName,
            bundleOf(Constants.KEY_BLUETOOTH_DEVICE to viewModel.device)
        )
    }

    private fun showRemoveHistoryTipsDialog() {
        if (!isFragmentValid) return
        TipsDialog.Builder()
            .content(getString(R.string.tips_remove_history))
            .cancelBtn()
            .confirmBtn { _, _ ->
                viewModel.removeHistory()
            }
            .build().show(childFragmentManager, TipsDialog::class.simpleName)
    }
}
