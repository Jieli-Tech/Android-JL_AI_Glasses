package com.jieli.ai.glasses.ui.mine.debug

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.FragmentDebugSettingsBinding
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.mine.log.LogFileFragment
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.show

/**
 * DebugSettingsFragment
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/3
 * note: 调试配置页面
 */
class DebugSettingsFragment : BaseFragment() {

    companion object {
        fun newInstance() = DebugSettingsFragment()
    }

    private lateinit var binding: FragmentDebugSettingsBinding
    private lateinit var viewModel: DebugSettingsViewModel


    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentDebugSettingsBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[DebugSettingsViewModel::class.java]
        initUI()
        addObserver()
    }

    private fun initUI() {
        binding.viewTopBar.tvTitle.text = getString(R.string.debug_settings)
        binding.viewTopBar.btnLeft.setOnClickListener { finish() }
        binding.viewTopBar.btnRight.text = getString(R.string.save)
        binding.viewTopBar.btnRight.setOnClickListener {
            viewModel.saveConfig(
                binding.viewDebugMode.sBtnSwitch.isChecked,
                binding.viewTestLocalOta.sBtnSwitch.isChecked
            )
        }

        val appVersionText =
            "${ViewUtil.getAppVersionName(requireContext())}(${ViewUtil.getAppVersion(requireContext())})"
        ViewUtil.updateSettingsText(
            binding.viewAppVersion,
            getString(R.string.app_version),
            value = appVersionText,
            isShowArrow = false
        )

        val piHomeSdkVersionText =
            "${viewModel.piHomeSdkVersion}(${viewModel.piHomeSdkVersionCode})"
        ViewUtil.updateSettingsText(
            binding.viewJlHomeLibVersion,
            getString(R.string.lib_pi_home_version),
            value = piHomeSdkVersionText,
            isShowArrow = false
        )

        ViewUtil.updateSettingSwitch(
            binding.viewDebugMode,
            getString(R.string.question_enter_debug_mode), null, viewModel.isDebugMode()
        ) { _, isChecked ->
            updateDebugModeUI(isChecked)
        }
        ViewUtil.updateSettingsText(
            binding.viewLogcatPath,
            getString(R.string.logcat_save_path),
            value = FileUtil.formatFilePath(viewModel.logFilePath),
            isShowArrow = viewModel.isSaveLogFile
        ) {
            if (!viewModel.isSaveLogFile) return@updateSettingsText
            //进入日志处理界面
            CommonActivity.startActivity(
                requireContext(),
                LogFileFragment::class.java.canonicalName
            )
        }
        updateDebugModeUI(viewModel.isDebugMode())

        ViewUtil.updateSettingSwitch(
            binding.viewTestLocalOta,
            getString(R.string.question_test_local_ota), null,
            viewModel.isTestLocalOta()
        )

        binding.btnClearCache.setOnClickListener {
            ConfigKit.getInstance().clearAIAuthMessage()
            showTips(getString(R.string.tips_clear_cache_info_successfully))
        }
    }

    private fun updateDebugModeUI(enable: Boolean) {
        if (enable) {
            binding.viewLogcatPath.root.show()
        } else {
            binding.viewLogcatPath.root.gone()
        }
    }

    private fun addObserver() {
        viewModel.cfgChangeMLD.observe(viewLifecycleOwner) {
            if (it) {
                finish(300) {
                    showTips(getString(R.string.configuration_updated))
                }
            } else {
                showTips(getString(R.string.configuration_no_change))
            }
        }
    }
}