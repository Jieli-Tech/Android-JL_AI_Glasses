package com.jieli.ai.glasses.ui.settings.ota

import android.bluetooth.BluetoothDevice
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.model.ota.OtaServiceMessage
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.databinding.FragmentFirmwareOtaBinding
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.widget.dialog.file.SelectFileDialog
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.hide
import com.jieli.ai.glasses.util.show
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.CommonUtil

/**
 * FirmwareOtaFragment
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/15
 * note: 设备OTA界面
 */
class FirmwareOtaFragment : BaseFragment() {

    companion object {
        fun newInstance() = FirmwareOtaFragment()
    }

    private lateinit var binding: FragmentFirmwareOtaBinding
    private lateinit var viewModel: FirmwareOtaViewModel

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentFirmwareOtaBinding.inflate(inflater, container, false).also {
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
            FirmwareOtaViewModel.Factory(device)
        )[FirmwareOtaViewModel::class]
        initUI()
        addObservers()
    }

    private fun initUI() {
        binding.viewTopBar.tvTitle.text = getString(R.string.firmware_ota)
        binding.viewTopBar.btnLeft.setOnClickListener { finish() }
        binding.viewTopBar.btnRight.setCompoundDrawablesWithIntrinsicBounds(
            0, 0, if (viewModel.isTestLocalOta())
                R.drawable.ic_add_black else 0, 0
        )
        if (viewModel.isTestLocalOta()) {
            binding.viewTopBar.btnRight.setOnClickListener {
                if (!viewModel.isLocalOtaFolderAvailable()) {
                    //空路径会枚举进程工作目录，选中的文件也会写到错误落点
                    showTips(getString(R.string.storage_unavailable_tips))
                    return@setOnClickListener
                }
                SelectFileDialog.Builder(viewModel.otaFileFolderPath) { file ->
                    viewModel.localFilePath = file.path
                }.build().show(childFragmentManager, SelectFileDialog::class.simpleName)
            }
        }

        binding.btnOta.setOnClickListener {
            val otaState = viewModel.getOtaState()?.state ?: return@setOnClickListener
            if (otaState == FirmwareOtaViewModel.OTA_STATE_STOP) {
                finish()
            } else {
                viewModel.executeOTA()
            }
        }
    }

    private fun addObservers() {
        viewModel.connectionMLD.observe(viewLifecycleOwner) {
            if (null == it || !BluetoothUtil.deviceEquals(
                    it.device,
                    viewModel.device
                )
            ) return@observe
            if (it.state != StateCode.CONNECTION_OK && !viewModel.isOTA()) {
                finish()
            }
        }
        viewModel.initMLD.observe(viewLifecycleOwner) {
            updateOtaBtnState(it)
        }
        viewModel.otaStateMLD.observe(viewLifecycleOwner) {
            updateOtaState(it)
        }
    }

    private fun updateOtaBtnState(enable: Boolean) {
        binding.btnOta.isEnabled = enable
        binding.btnOta.isClickable = enable
        binding.btnOta.alpha = if (enable) 1f else 0.5f
    }

    private fun updateOtaState(state: StateResult<Any>) {
        when (state.state) {
            FirmwareOtaViewModel.OTA_STATE_IDLE -> {
                binding.svOtaUpdate.gone()
                binding.viewOtaState.show()
                binding.pvOtaProgress.gone()
                binding.tvOtaTips.hide()
                binding.ivOtaState.show()
                binding.ivOtaState.setImageResource(R.drawable.ic_ota_idle)
                binding.tvOtaState.text = CommonUtil.formatString(
                    "%s : v%s",
                    getString(R.string.current_version),
                    viewModel.getFirmwareVersion()
                )
                binding.btnOta.setBackgroundResource(R.drawable.bg_btn_c25_blue_gray_selector)
                binding.btnOta.setTextColor(ContextCompat.getColor(requireContext(), R.color.white))
                binding.btnOta.text = getString(R.string.check_update)
                updateOtaBtnState(viewModel.isOtaInit())
            }

            FirmwareOtaViewModel.OTA_STATE_FOUND_NEW_VERSION -> {
                binding.viewOtaState.gone()
                binding.svOtaUpdate.show()
                if (state.data is OtaServiceMessage) {
                    val otaMsg = state.data as OtaServiceMessage
                    binding.tvCurrentVersionValue.text = "v${viewModel.getFirmwareVersion()}"
                    binding.tvNewVersionValue.text = "v${otaMsg.version}"
                    binding.tvFileSizeValue.text = FileUtil.formatFileSize(otaMsg.size)
                    binding.tvUpdateContentValue.text = otaMsg.content
                }
                binding.btnOta.setBackgroundResource(R.drawable.bg_btn_c25_blue_gray_selector)
                binding.btnOta.text = getString(R.string.update_now)
            }

            FirmwareOtaViewModel.OTA_STATE_DOWNLOADING -> {
                binding.svOtaUpdate.gone()
                binding.btnOta.hide()
                binding.viewOtaState.show()
                binding.ivOtaState.gone()
                binding.pvOtaProgress.show()
                binding.tvOtaTips.show()
                binding.tvOtaState.text = getString(R.string.state_downloading)
                binding.tvOtaTips.text = getString(R.string.tips_upgrading)
                binding.pvOtaProgress.progress = state.progress.toInt()
            }

            FirmwareOtaViewModel.OTA_STATE_TRANSMISSING -> {
                binding.svOtaUpdate.gone()
                binding.btnOta.hide()
                binding.viewOtaState.show()
                binding.ivOtaState.gone()
                binding.pvOtaProgress.show()
                binding.tvOtaTips.show()
                binding.tvOtaState.text = getString(R.string.state_transferring)
                binding.tvOtaTips.text = getString(R.string.tips_upgrading)
                binding.pvOtaProgress.progress = state.progress.toInt()
            }

            FirmwareOtaViewModel.OTA_STATE_RECONNECT -> {
//                binding.svOtaUpdate.gone()
//                binding.btnOta.hide()
//                binding.viewOtaState.show()
            }

            FirmwareOtaViewModel.OTA_STATE_UPGRADING -> {
                binding.svOtaUpdate.gone()
                binding.btnOta.hide()
                binding.viewOtaState.show()
                binding.ivOtaState.gone()
                binding.pvOtaProgress.show()
                binding.tvOtaTips.show()
                binding.tvOtaState.text = getString(R.string.state_upgrading)
                binding.tvOtaTips.text = getString(R.string.tips_upgrading)
                binding.pvOtaProgress.progress = state.progress.toInt()
            }

            FirmwareOtaViewModel.OTA_STATE_STOP -> {
                binding.svOtaUpdate.gone()
                binding.btnOta.show()
                binding.viewOtaState.show()
                binding.pvOtaProgress.gone()
                binding.ivOtaState.show()
                binding.tvOtaTips.show()
                val code = state.code
                when (code) {
                    FirmwareOtaViewModel.ERR_LATEST_VERSION -> {
                        binding.ivOtaState.setImageResource(R.drawable.ic_ota_success)
                        binding.tvOtaState.text = getString(R.string.it_is_latest_version)
                        binding.tvOtaTips.text = CommonUtil.formatString(
                            "%s : v%s",
                            getString(R.string.current_version),
                            viewModel.getFirmwareVersion()
                        )
                    }
                    ErrorCode.ERR_NONE -> {
                        binding.ivOtaState.setImageResource(R.drawable.ic_ota_success)
                        binding.tvOtaState.text = getString(R.string.ota_successful)
                        binding.tvOtaTips.text = CommonUtil.formatString(
                            "%s : v%s",
                            getString(R.string.current_version),
                            viewModel.getFirmwareVersion()
                        )
                    }
                    else -> {
                        binding.ivOtaState.setImageResource(R.drawable.ic_ota_failed)
                        binding.tvOtaState.text = getString(R.string.ota_failed)
                        binding.tvOtaTips.text = CommonUtil.formatString(
                            "%s : %s", getString(R.string.failed_reason),
                            state.message ?: ""
                        )
                    }
                }
                binding.btnOta.setBackgroundResource(R.drawable.bg_btn_c25_half_blue_to_light_blue_selector)
                binding.btnOta.setTextColor(ContextCompat.getColor(requireContext(), R.color.blue_3D9AFF))
                binding.btnOta.text = getString(R.string.confirm)
            }
        }
    }
}
