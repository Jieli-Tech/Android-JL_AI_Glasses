/**
 * Des:
 * author: Bob
 * date: 2026/05/29
 * Copyright: Jieli Technology
 * Modify date:
 * Modified by:
 */

package com.jieli.ai.glasses.ui.mine

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.BuildConfig
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.databinding.FragmentAboutBinding
import com.jieli.ai.glasses.tool.http.UpdateChecker
import com.jieli.ai.glasses.tool.view.ActivityManager
import com.jieli.ai.glasses.ui.base.BaseActivity
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.base.WebFragment
import com.jieli.ai.glasses.ui.dialog.AppUpdateCheckDialog
import com.jieli.ai.glasses.ui.mine.debug.DebugSettingsFragment
import com.jieli.ai.glasses.ui.viewmodel.AppUpdateViewModel
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.bluetooth.utils.JL_Log

class AboutFragment : BaseFragment() {
    companion object {
        fun newInstance() = AboutFragment()
    }

    private lateinit var binding: FragmentAboutBinding

    /**
     * App 更新检测（「检查更新」入口）
     *
     * 与 MainActivity 启动时那次自动检查各持一个实例：检测结果走各自的 LiveData，互不干扰。
     */
    private lateinit var appUpdateViewModel: AppUpdateViewModel

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentAboutBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        appUpdateViewModel = ViewModelProvider(this)[AppUpdateViewModel::class.java]
        initUI()
        observeAppUpdateState()
    }

    private fun initUI() {
        binding.viewToolBar.tvTitle.text = getString(R.string.about)
        binding.viewToolBar.btnLeft.setOnClickListener { finish() }

        binding.tvVersion.text = getAppVersionInfo()
        binding.tvVersion.setOnClickListener {
            val count = ViewUtil.checkMultiClick(5, 3000)
            if (count == 0) {
                CommonActivity.startActivity(
                    requireContext(),
                    DebugSettingsFragment::class.java.canonicalName
                )
            }
        }

        ViewUtil.updateSettingsText(
            binding.viewCheckUpdate,
            getString(R.string.check_update),
            isShowArrow = true
        ) {
            // 主动检查：必须出结果，所以绕过「同版本同一天只弹一次」的去重（见 AppUpdateViewModel.checkAppUpdate）
            appUpdateViewModel.checkAppUpdate(manual = true)
        }

        ViewUtil.updateSettingsText(
            binding.viewUserService,
            getString(R.string.user_service_agreement),
            isShowArrow = true
        ) {
            WebFragment.start(
                requireContext(), getString(R.string.user_service_agreement),
                getString(R.string.user_agreement_url)
            )
        }
        ViewUtil.updateSettingsText(
            binding.viewPrivacyPolicy,
            getString(R.string.privacy_policy),
            isShowArrow = true
        ) {
            WebFragment.start(
                requireContext(), getString(R.string.privacy_policy),
                getString(R.string.app_privacy_policy_url)
            )
        }
    }

    /**
     * 观察「检查更新」的结果
     *
     * 主动检查必须有明确反馈（MainActivity 那条自动检查的链路是静默的，没有新版本就什么都不做）：
     * 检测中 → loading；有新版本 → 更新弹窗；已是最新 → 提示；失败 → 按失败原因提示。
     */
    private fun observeAppUpdateState() {
        appUpdateViewModel.updateStateMLD.observe(viewLifecycleOwner) { state ->
            when (state?.state) {
                StateResult.STATE_WORKING -> showLoading()
                StateResult.STATE_STOP -> onUpdateChecked(state)
            }
        }
    }

    private fun onUpdateChecked(state: StateResult<UpdateChecker.UpdateInfo>) {
        // 页面已走就别再动 UI：检测是异步的，用户可能等不及直接返回了
        if (!isFragmentValid) return
        dismissLoading()
        val updateInfo = state.data
        when {
            state.code != 0 -> {
                JL_Log.w(
                    TAG, "onUpdateChecked",
                    "check failed. code=${state.code}, message=${state.message}"
                )
                // 网络问题和「服务端/数据有问题」必须分开报：前者用户去查网络、重试一次就好，
                // 后者重试没用。判据在 ViewModel（见 AppUpdateViewModel.error）
                showError(
                    getString(
                        when (state.code) {
                            AppUpdateViewModel.CODE_NO_NETWORK -> R.string.tips_no_network
                            AppUpdateViewModel.CODE_NETWORK_ERROR -> R.string.tips_network_error
                            else -> R.string.op_failed
                        }
                    )
                )
            }

            updateInfo == null -> {
                JL_Log.w(TAG, "onUpdateChecked", "update info is null.")
                showError(getString(R.string.op_failed))
            }

            updateInfo.buildHaveNewVersion -> showUpdateDialog(updateInfo)
            else -> showTips(getString(R.string.it_is_latest_version))
        }
    }

    /**
     * 弹更新弹窗（强制升级时点「暂不」会二次确认，确认后退出应用）
     *
     * 用 [parentFragmentManager]：本页在 CommonActivity 里，弹窗要盖在整个子页面之上。
     */
    private fun showUpdateDialog(updateInfo: UpdateChecker.UpdateInfo) {
        val downloadUrl = updateInfo.downloadURL ?: ""
        AppUpdateCheckDialog.show(
            fragmentManager = parentFragmentManager,
            version = updateInfo.buildVersion ?: "",
            updateDescription = updateInfo.buildUpdateDescription ?: "",
            downloadURL = downloadUrl,
            downloadPageUrl = updateInfo.appUrl ?: "",
            forceUpdate = updateInfo.needForceUpdate,
            onUpdateClick = {
                // 跳转逻辑（市场 / 下载页）挂在 BaseActivity 上：返回接收要用 ActivityResultLauncher
                (activity as? BaseActivity)?.openAppUpdate(
                    downloadPageUrl = updateInfo.appUrl,
                    downloadUrl = downloadUrl
                )
            },
            onExitApp = { ActivityManager.getInstance().exitApp() }
        )
    }

    private fun getAppVersionInfo(): String {
        val versionName = ViewUtil.getAppVersionName(requireContext())
        val versionCode = ViewUtil.getAppVersion(requireContext())
        return getString(R.string.version) + ": V$versionName${if (BuildConfig.DEBUG) "_$versionCode" else ""}"
    }
}
