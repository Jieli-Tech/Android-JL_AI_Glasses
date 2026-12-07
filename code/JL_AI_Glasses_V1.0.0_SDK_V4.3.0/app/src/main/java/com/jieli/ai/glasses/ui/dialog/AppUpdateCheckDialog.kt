package com.jieli.ai.glasses.ui.dialog

import android.content.Intent
import android.graphics.Paint
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.DialogAppUpdateCheckBinding
import com.jieli.ai.glasses.ui.widget.dialog.TipsDialog
import com.jieli.ai.glasses.util.WebUrlUtil
import com.jieli.bluetooth.utils.JL_Log

/**
 * App更新检查弹窗
 * 提示用户发现新版本，支持普通更新和强制更新两种模式
 *
 * @ClassName:      AppUpdateCheckDialog
 * @Description:     App更新检查对话框
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/27 13:51
 */
class AppUpdateCheckDialog : DialogFragment() {

    private lateinit var binding: DialogAppUpdateCheckBinding

    /** 版本号 */
    private var version: String = ""

    /** 更新内容 */
    private var updateDescription: String = ""

    /** 下载地址（直装链接 `downloadURL`；只在下载页地址缺失时兜底） */
    private var downloadURL: String = ""

    /** 应用下载页地址（安装落地页 `appURl`，不含 API Key） */
    private var downloadPageUrl: String = ""

    /** 是否强制更新 */
    private var forceUpdate: Boolean = false

    /** 立即更新回调 */
    private var onUpdateClick: (() -> Unit)? = null

    /** 退出应用回调（强制升级被用户确认放弃更新时调用） */
    private var onExitApp: (() -> Unit)? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        dialog?.requestWindowFeature(Window.FEATURE_NO_TITLE)
        binding = DialogAppUpdateCheckBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        dialog?.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            val params = attributes
            params.width = WindowManager.LayoutParams.MATCH_PARENT
            params.height = WindowManager.LayoutParams.MATCH_PARENT
            attributes = params
        }

        // 必须由用户显式选「立即更新」或「暂不」才能关：点外部与返回键都不消失。
        // 否则一次误触就把升级提示关掉，用户以为已经处理过了（强制升级时更会绕过升级门禁）。
        isCancelable = false

        updateUI()
        initClickListeners()
    }

    private fun updateUI() {
        // 版本号
        binding.tvVersion.text = getString(R.string.app_version_prefix, version)

        // 更新内容
        //  解析侧(UpdateChecker.unescapeJson)已把换行转义还原成真换行，这里只兜底服务端偶尔下发
        //  字面量 "\n" 的情况
        binding.tvUpdateDescription.text = updateDescription.replace("\\n", "\n")

        // 「去下载页」→ 打开应用的安装落地页（不含 API Key）。没有落地页时退到直装链接，总比点了没反应强
        binding.tvDownloadApk.setOnClickListener {
            openBrowser(downloadPageUrl.ifBlank { downloadURL })
            dismissAllowingStateLoss()
        }
        binding.tvDownloadApk.paintFlags = binding.tvDownloadApk.paintFlags or Paint.UNDERLINE_TEXT_FLAG
    }

    private fun initClickListeners() {
        // "暂不" → 非强制升级直接关闭；强制升级要先过二次确认（见 [showForceExitConfirm]）
        binding.btnLater.setOnClickListener {
            if (forceUpdate) {
                showForceExitConfirm()
            } else {
                dismissAllowingStateLoss()
            }
        }

        // "立即更新" → 交给调用方（跳应用市场 / 打开下载页），本弹窗先关掉
        binding.btnUpdateNow.setOnClickListener {
            if (onUpdateClick != null) {
                onUpdateClick?.invoke()
            } else if (downloadURL.isNotEmpty()) {
                openBrowser(downloadURL)
            }
            dismissAllowingStateLoss()
        }
    }

    /**
     * 强制升级点「暂不」后的二次确认
     *
     * 强制升级不允许跳过，所以「暂不」的代价是退出应用 —— 直接退太粗暴（误触就没了），这里让用户
     * 再确认一次：确认才退出，取消则留在更新弹窗继续更新。
     */
    private fun showForceExitConfirm() {
        TipsDialog.Builder()
            .title(getString(R.string.update_force_exit_title))
            .content(getString(R.string.update_force_exit_tips))
            .confirmBtn(getString(R.string.confirm)) { _, _ ->
                onExitApp?.invoke()
            }
            .cancelBtn(getString(R.string.cancel)) { _, _ ->
                // 反悔：留在更新弹窗，什么都不做
            }
            .build()
            .show(parentFragmentManager, TipsDialog::class.simpleName)
    }

    /**
     * 打开浏览器到下载地址
     *
     * 地址取不出来时必须直接返回：`Uri.parse("")` 一样能构造出 ACTION_VIEW，交给浏览器后落在空白页/
     * 搜索页上，比什么都不做更让人困惑。
     */
    private fun openBrowser(url: String) {
        val uri = WebUrlUtil.toWebUri(url)
        if (null == uri) {
            // 落地页和直装地址都没给：用户侧表现为"点了没反应"，排查时先看这一行
            JL_Log.w(TAG, "openBrowser", "no url to open. page=$downloadPageUrl, apk=$downloadURL")
            return
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, uri)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            // 打出实际打开的地址：现场反馈"浏览器没跳到下载页"时要能一眼看出开的到底是哪个链接
            JL_Log.i(TAG, "openBrowser", "open $uri")
        } catch (e: Exception) {
            JL_Log.w(TAG, "openBrowser", "open failed. url=$uri, ${e.message}")
        }
    }

    companion object {
        private const val TAG = "AppUpdateCheckDialog"

        /**
         * 显示App更新弹窗
         *
         * @param fragmentManager FragmentManager
         * @param version 最新版本号
         * @param updateDescription 更新内容
         * @param downloadURL 下载地址（直装链接，下载页地址缺失时兜底）
         * @param downloadPageUrl 应用下载页地址（安装落地页，不含 API Key）
         * @param forceUpdate 是否强制更新（true 时点"暂不"要先过二次确认，确认放弃更新即退出应用）
         * @param onUpdateClick 点击"立即更新"时的回调（由调用方跳应用市场或打开下载页）
         * @param onExitApp 强制升级下用户确认放弃更新时的回调（由调用方执行退出应用）
         */
        fun show(
            fragmentManager: FragmentManager,
            version: String,
            updateDescription: String,
            downloadURL: String = "",
            downloadPageUrl: String = "",
            forceUpdate: Boolean = false,
            onUpdateClick: (() -> Unit)? = null,
            onExitApp: (() -> Unit)? = null
        ) {
            if (fragmentManager.findFragmentByTag(TAG) != null) return
            AppUpdateCheckDialog().apply {
                this.version = version
                this.updateDescription = updateDescription
                this.downloadURL = downloadURL
                this.downloadPageUrl = downloadPageUrl
                this.forceUpdate = forceUpdate
                this.onUpdateClick = onUpdateClick
                this.onExitApp = onExitApp
            }.show(fragmentManager, TAG)
        }
    }
}
