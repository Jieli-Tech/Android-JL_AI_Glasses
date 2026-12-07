package com.jieli.ai.glasses.ui.settings.message

import android.bluetooth.BluetoothDevice
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.model.device.DeviceSettings
import com.jieli.ai.glasses.databinding.FragmentMessageNotificationBinding
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.ui.base.DeviceCtrlFragment
import com.jieli.ai.glasses.util.NotificationUtil
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.show

/**
 * MessageNotificationFragment
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/24
 * note: 消息通知界面
 */
class MessageNotificationFragment : DeviceCtrlFragment() {

    companion object {
        fun newInstance() = MessageNotificationFragment()
    }

    private lateinit var viewModel: MessageNotificationViewModel
    private lateinit var binding: FragmentMessageNotificationBinding

    private var settings: DeviceSettings? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentMessageNotificationBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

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
            MessageNotificationViewModel.Factory(device)
        )[MessageNotificationViewModel::class]
        initUI()
        addObservers()
        viewModel.syncDeviceSettings()
    }

    override fun getBluetoothViewModel(): BluetoothViewModel = viewModel

    override fun addObservers() {
        super.addObservers()
        viewModel.deviceSettingsMLD.observe(viewLifecycleOwner) {
            settings = it
            settings?.let { deviceSettings ->
                updateDeviceSettings(deviceSettings)
            }
        }
    }

    private fun initUI() {
        binding.viewTopBar.tvTitle.text = getString(R.string.message_notification)
        binding.viewTopBar.btnLeft.setOnClickListener { finish() }

        binding.viewMessageSwitch.root.setBackgroundResource(R.drawable.bg_c8_white_shape)

        ViewUtil.updateSettingSwitch(
            binding.viewMessageSwitch,
            getString(R.string.message_notification),
            null,
            false
        ) { _, isChecked ->
            settings?.let {
                it.isSyncMessage = isChecked
                if (isChecked && it.appPacketList.isEmpty()) {
                    it.addApp(NotificationUtil.PACKET_NAME_TELEPHONE)
                    it.addApp(NotificationUtil.PACKET_NAME_WECHAT)
                    it.addApp(NotificationUtil.PACKET_NAME_QQ)
                    it.addApp(NotificationUtil.PACKET_NAME_SMS)
                    it.addApp(NotificationUtil.PACKET_NAME_JL_AI_GLASSES)
                }
                viewModel.updateDeviceSettings(it)
            }
        }

        ViewUtil.updateSettingSwitch(
            binding.viewCallSwitch,
            getString(R.string.app_telephone),
            null,
            false
        ) { _, isChecked ->
            settings?.let {
                if (isChecked) {
                    it.addApp(NotificationUtil.PACKET_NAME_TELEPHONE)
                } else {
                    it.removeApp(NotificationUtil.PACKET_NAME_TELEPHONE)
                }
                viewModel.updateDeviceSettings(it)
            }
        }
        ViewUtil.updateSettingSwitch(
            binding.viewWeiXinSwitch,
            getString(R.string.app_we_chat),
            null,
            false
        ) { _, isChecked ->
            settings?.let {
                if (isChecked) {
                    it.addApp(NotificationUtil.PACKET_NAME_WECHAT)
                } else {
                    it.removeApp(NotificationUtil.PACKET_NAME_WECHAT)
                }
                viewModel.updateDeviceSettings(it)
            }
        }

        ViewUtil.updateSettingSwitch(
            binding.viewQQSwitch,
            getString(R.string.app_qq),
            null,
            false
        ) { _, isChecked ->
            settings?.let {
                if (isChecked) {
                    it.addApp(NotificationUtil.PACKET_NAME_QQ)
                } else {
                    it.removeApp(NotificationUtil.PACKET_NAME_QQ)
                }
                viewModel.updateDeviceSettings(it)
            }
        }

        ViewUtil.updateSettingSwitch(
            binding.viewSmsSwitch,
            getString(R.string.app_sms),
            null,
            false
        ) { _, isChecked ->
            settings?.let {
                if (isChecked) {
                    it.addApp(NotificationUtil.PACKET_NAME_SMS)
                } else {
                    it.removeApp(NotificationUtil.PACKET_NAME_SMS)
                }
                viewModel.updateDeviceSettings(it)
            }
        }

        ViewUtil.updateSettingSwitch(
            binding.viewScheduleSwitch,
            getString(R.string.app_schedule),
            null,
            false
        ) { _, isChecked ->
            settings?.let {
                if (isChecked) {
                    it.addApp(NotificationUtil.PACKET_NAME_JL_AI_GLASSES)
                } else {
                    it.removeApp(NotificationUtil.PACKET_NAME_JL_AI_GLASSES)
                }
                viewModel.updateDeviceSettings(it)
            }
        }
    }

    private fun updateDeviceSettings(deviceSettings: DeviceSettings) {
        if (!isFragmentValid) return
        val isSyncMsg = deviceSettings.isSyncMessage
        binding.viewMessageSwitch.sBtnSwitch.setCheckedNoEvent(isSyncMsg)

        binding.tvSelectedApp.apply {
            if (isSyncMsg) show() else gone()
        }
        binding.viewCallSwitch.apply {
            if (isSyncMsg) root.show() else root.gone()
            sBtnSwitch.setCheckedNoEvent(deviceSettings.isValidApp(NotificationUtil.PACKET_NAME_TELEPHONE))
        }
        binding.viewWeiXinSwitch.apply {
            if (isSyncMsg) root.show() else root.gone()
            sBtnSwitch.setCheckedNoEvent(deviceSettings.isValidApp(NotificationUtil.PACKET_NAME_WECHAT))
        }
        binding.viewQQSwitch.apply {
            if (isSyncMsg) root.show() else root.gone()
            sBtnSwitch.setCheckedNoEvent(deviceSettings.isValidApp(NotificationUtil.PACKET_NAME_QQ))
        }
        binding.viewSmsSwitch.apply {
            if (isSyncMsg) root.show() else root.gone()
            sBtnSwitch.setCheckedNoEvent(deviceSettings.isValidApp(NotificationUtil.PACKET_NAME_SMS))
        }
        binding.viewScheduleSwitch.apply {
            if (isSyncMsg) root.show() else root.gone()
            sBtnSwitch.setCheckedNoEvent(deviceSettings.isValidApp(NotificationUtil.PACKET_NAME_JL_AI_GLASSES))
        }
    }

}