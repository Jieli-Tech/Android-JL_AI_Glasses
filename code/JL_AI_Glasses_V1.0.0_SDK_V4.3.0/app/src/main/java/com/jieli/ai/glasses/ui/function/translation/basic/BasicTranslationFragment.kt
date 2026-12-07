package com.jieli.ai.glasses.ui.function.translation.basic

import android.bluetooth.BluetoothDevice
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.language.Language
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.ui.base.DeviceCtrlFragment
import com.jieli.ai.glasses.ui.function.translation.TranslateViewModel
import com.jieli.bluetooth.bean.translation.TranslationMode

/**
 * BasicTranslationFragment
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/12 15:35
 * note: 翻译模式基础界面
 */
abstract class BasicTranslationFragment : DeviceCtrlFragment() {

    companion object {
        /**
         * 等会话收尾回调关页的兜底时长
         *
         * 正常路径由子界面的保存结果回调（跳转记录详情页后 finish）抢先关页，
         * 这个超时只兜「收尾失败/无记录/回调丢失」，避免页面停在这里不关。
         */
        private const val FINISH_WAIT_SESSION_TIMEOUT_MS = 1500L
    }

    /** 翻译功能逻辑实现 */
    protected lateinit var viewModel: TranslateViewModel

    /** 翻译模式信息 */
    protected lateinit var translationMode: TranslationMode

    /** 原文语言 */
    protected var srcLanguage: String = Language.LANG_ZH

    /** 译文语言 */
    protected var destLanguage: String = Language.LANG_EN


    private var isStartTranslation = false

    private val uiHandler = Handler(Looper.getMainLooper())

    private val finishFallbackRunnable = Runnable {
        if (!isFragmentValid) return@Runnable
        finish()
    }

    private val modeObserver = Observer<TranslationMode?> { mode ->
        if (mode == null || !isFragmentValid) return@Observer
        if (mode.mode != getTranslationMode()) {
            if (mode.mode == TranslationMode.MODE_IDLE && isStartTranslation) {
                isStartTranslation = false
                viewModel.enterMode(translationMode, srcLanguage, destLanguage)
            } else {
                requireActivity().window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                // 收尾结果（会议 ID）由数据库异步回填后才经 saveSessionRecordMLD 上抛。
                // 这里立刻 finish 的话，紧随其后的「跳转记录详情页」就落在已 finish 的 Activity 上
                // 被系统丢弃 —— 表现为「结束面对面翻译不跳转记录详情页」（2026-11-13 日志：
                // 页面 28.888 finish，sessionId 28.891 才回填）。先等收尾回调，超时再关。
                if (viewModel.isFinishingSession()) {
                    uiHandler.removeCallbacks(finishFallbackRunnable)
                    uiHandler.postDelayed(finishFallbackRunnable, FINISH_WAIT_SESSION_TIMEOUT_MS)
                    return@Observer
                }
                finish()
            }
        } else {
            requireActivity().window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    /**
     * 关闭页面（等 AI 对话退出超时等场景，由 ViewModel 决策）
     */
    private val finishPageObserver = Observer<Long> {
        if (!isFragmentValid) return@Observer
        finish()
    }

    @TranslationMode.Mode
    abstract fun getTranslationMode(): Int

    @Suppress("DEPRECATION")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val device = arguments?.getParcelable<BluetoothDevice>(Constants.KEY_BLUETOOTH_DEVICE)
        val mode = arguments?.getParcelable<TranslationMode>(Constants.KEY_TRANSLATION_MODE)
        if (device == null || mode == null) {
            finish()
            return
        }
        targetDevice = device
        translationMode = mode
        isStartTranslation = true
        viewModel = ViewModelProvider(
            this,
            TranslateViewModel.Factory(device)
        )[TranslateViewModel::class.java]
        if (viewModel.isTranslating()) {
            finish()
            return
        }
        if (mode.mode != getTranslationMode()) {
            finish()
            return
        }
        srcLanguage = arguments?.getString(Constants.KEY_SRC_LANGUAGE_CODE, Language.LANG_ZH)
            ?: Language.LANG_ZH
        destLanguage = arguments?.getString(Constants.KEY_DEST_LANGUAGE_CODE, Language.LANG_EN)
            ?: Language.LANG_EN
        initUI()
        addObservers()
    }

    override fun getBluetoothViewModel(): BluetoothViewModel = viewModel

    override fun addObservers() {
        super.addObservers()
        viewModel.modeChangeMLD.observeForever(modeObserver)
        viewModel.finishPageMLD.observeForever(finishPageObserver)
        viewModel.opResultMLD.observe(viewLifecycleOwner) { result ->
            if (result == null || result.isSuccess()) return@observe
            // 白名单只放「翻译会话本身」的失败。进模式成不成由 onModeChange 表达，运行期失败
            // (云端连接断/弱网/服务端报错)统一走 OP_AI_TRANSLATION —— 两者原先共用
            // OP_ENTER_TRANSLATION_MODE，导致已经开始翻译了界面却说「进入翻译模式 操作失败」。
            if (result.op != BluetoothViewModel.OP_EXIT_TRANSLATION_MODE &&
                result.op != BluetoothViewModel.OP_SYNC_TRANSLATION_MODE &&
                result.op != BluetoothViewModel.OP_DEVICE_RECORD &&
                result.op != BluetoothViewModel.OP_AI_TRANSLATION &&
                result.op != BluetoothViewModel.OP_ENTER_TRANSLATION_MODE
            ) return@observe
            showError(TranslateViewModel.buildErrorTips(requireContext(), result))
        }

    }

    override fun removeObservers() {
        super.removeObservers()
        viewModel.modeChangeMLD.removeObserver(modeObserver)
        viewModel.finishPageMLD.removeObserver(finishPageObserver)
        uiHandler.removeCallbacks(finishFallbackRunnable)
    }

    protected open fun initUI() {

    }

}