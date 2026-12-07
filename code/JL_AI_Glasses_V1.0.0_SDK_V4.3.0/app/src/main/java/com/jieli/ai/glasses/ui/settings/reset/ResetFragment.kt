package com.jieli.ai.glasses.ui.settings.reset

import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.databinding.FragmentResetBinding
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.ui.base.DeviceCtrlFragment
import com.jieli.ai.glasses.ui.settings.DeviceSettingsViewModel
import com.jieli.ai.glasses.ui.widget.dialog.TipsDialog

/**
 * ResetFragment
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/27
 * note: 恢复出厂设置界面
 */
class ResetFragment : DeviceCtrlFragment() {

    private lateinit var viewModel: DeviceSettingsViewModel
    private lateinit var binding: FragmentResetBinding

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentResetBinding.inflate(inflater, container, false).also {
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
    }

    override fun getBluetoothViewModel(): BluetoothViewModel = viewModel

    override fun addObservers() {
        super.addObservers()
        viewModel.opResultMLD.observe(viewLifecycleOwner) {
            if (it == null || it.op != BluetoothViewModel.OP_RESET_DEVICE) return@observe
            dismissLoading()
            if (!it.isSuccess()) {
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

    private fun initUI() {
        binding.viewTopBar.tvTitle.text = getString(R.string.restore_factory_settings)
        binding.viewTopBar.btnLeft.setOnClickListener {
            finish()
        }

        binding.btnReset.setOnClickListener {
            showResetTipsDialog()
        }
    }


    private fun showResetTipsDialog() {
        TipsDialog.Builder()
            .content(getString(R.string.question_sure_reset))
            .cancelBtn(isBold = false)
            .confirmBtn { _, _ ->
                //进行恢复出厂设置
                showLoading(getString(R.string.resetting))
                viewModel.resetDevice()
            }.build().show(childFragmentManager, TipsDialog::class.simpleName)
    }

}