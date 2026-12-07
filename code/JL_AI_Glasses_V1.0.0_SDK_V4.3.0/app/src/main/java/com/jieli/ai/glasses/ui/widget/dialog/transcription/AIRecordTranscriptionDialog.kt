package com.jieli.ai.glasses.ui.widget.dialog.transcription

import android.content.DialogInterface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.window.OnBackInvokedDispatcher
import com.jieli.ai.glasses.databinding.DialogAiRecordTranscriptionBinding
import com.jieli.ai.glasses.ui.widget.dialog.CommonDialog
import com.jieli.bluetooth.utils.JL_Log

/**
 * AI录音转文字弹窗
 *
 * @author zhanghuanming
 * @create 2026/8/6
 * @note 三页：页面1-源语种与提交 / 页面2-翻译目标语种 / 页面3-上传状态。
 *
 *       三页收在**同一个弹窗**里是刻意的，不是图省事：
 *       1. 它们共用一份状态（源语种/目标语种/翻译开关），页面2 的列表要按页面1 的源语种过滤、
 *          选完还要回显回页面1；
 *       2. 页面3 何时关闭**不由弹窗决定** —— 提交后由调用方在异步结果回来时关（见 [Builder.submitTranscription]）。
 *       拆成三个 DialogFragment 就得跨弹窗传状态，还得在「关 P1 开 P3」之间闪一帧没有弹窗的画面。
 *
 *       分工：状态与切页收在本类，三页各自的布局、渲染与点击收在 [TranscribeFormView] /
 *       [TargetLanguageView] / [UploadingView] 里，页与页之间不互相引用。
 *
 *       关闭语义按页不同（见 [onBackPressed] 与 [showPage]）：页面1 关弹窗、页面2 退上一页、
 *       页面3 不响应返回键与点外部（只能点「取消」，否则弹窗没了任务还在跑）。
 */
class AIRecordTranscriptionDialog private constructor(builder: Builder) : CommonDialog(builder) {

    companion object {
        /** 传输模式：传输录音文件 */
        const val TRANSFER_MODE_FILE = 0

        /** 传输模式：在线流式语音识别 */
        const val TRANSFER_MODE_STREAM = 1

        /** 页索引：转文字表单 */
        private const val PAGE_TRANSCRIBE = 0

        /** 页索引：翻译目标语种 */
        private const val PAGE_TARGET_LANGUAGE = 1

        /** 页索引：上传/识别中 */
        private const val PAGE_UPLOADING = 2
    }

    private lateinit var binding: DialogAiRecordTranscriptionBinding

    private var selectedSourceLanguage = "zh-CN"
    private var selectedTargetLanguage = "en-US"
    private var isTranslateEnabled = true
    private var transferMode = TRANSFER_MODE_FILE

    /**
     * 当前页
     *
     * 返回键的语义按页不同（见 [onCancel]），所以要记住自己在哪一页 —— 光看视图可见性也行，
     * 但那是把「状态」藏在视图里，切页与判页就成了两处口径。
     */
    private var currentPage = PAGE_TRANSCRIBE

    override fun createView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        DialogAiRecordTranscriptionBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = builder as Builder
        selectedSourceLanguage = b.defaultSourceLanguage
        selectedTargetLanguage = b.defaultTargetLanguage
        isTranslateEnabled = b.defaultTranslateEnabled
        transferMode = b.transferMode
        // 打开时若目标语种正好等于源语种，重挑一个（不能是「中文 → 中文」）。旧实现是「翻译关着就
        // 无条件重挑」，那会把源语种为「自动」时的默认目标（英语）顶成列表第一个，见 [resolveTargetLanguage]
        selectedTargetLanguage = resolveTargetLanguage(selectedSourceLanguage, selectedTargetLanguage)
        setupPages()
        setupBackHandling()
        binding.viewUploading.render(transferMode == TRANSFER_MODE_STREAM)
        // 首屏必须显式渲染一次：三页的初始态都只在布局里给了「中性」默认值（药丸不着色、开关未选、
        // 目标语种行 gone），而按钮文案是布局里写死的那句 —— 不渲染就会出现「按钮说并翻译、
        // 开关却是关的、也没有目标语种行」这种自相矛盾的首屏
        renderTranscribePage()
        showPage(PAGE_TRANSCRIBE)
    }

    /**
     * 弹窗消失时务必清掉常亮标记
     *
     * 标记挂在**宿主 Activity 的窗口**上（与实时翻译页、配对弹窗同一套写法），不会随弹窗窗口一起
     * 消失，所以只能在这里清 —— 漏掉就会让这个页面从此不息屏。
     */
    override fun onDismiss(dialog: DialogInterface) {
        setKeepScreenOn(false)
        super.onDismiss(dialog)
    }

    /**
     * 返回键按页处理
     *
     * **不能靠重写 [onCancel] 来挡**：`Dialog.cancel()` 在通知完 cancel 监听器之后**无条件 dismiss**，
     * 重写它只是「知道了」，挡不住关闭（实测按返回键仍会关掉弹窗）。所以要自己接：
     * - API 32 及以下：返回是按键事件，`setOnKeyListener` 最先拿到，返回 true 即消费掉；
     * - API 33 及以上：App 的 targetSdk ≥ 36 时**预测性返回默认开启，返回不再产生按键事件**，只能注册
     *   [OnBackInvokedDispatcher]，并且要用 `PRIORITY_OVERLAY` 压过 Dialog 自带的那个（它只会 cancel）。
     */
    private fun setupBackHandling() {
        val dialog = requireDialog()
        dialog.setOnKeyListener { _, keyCode, event ->
            //只在 UP 处理：DOWN 放行让 Dialog 起跟踪，UP 时消费掉，onBackPressed 就走不到了
            if (keyCode != KeyEvent.KEYCODE_BACK || event.action != KeyEvent.ACTION_UP) {
                false
            } else {
                onBackPressed()
                true
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            dialog.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_OVERLAY
            ) { onBackPressed() }
        }
    }

    /**
     * 返回：页面2 退回页面1，页面3 不响应，页面1 关闭
     *
     * 页面2 是页面1 的子选择页，用户多半只是想把目标语种改回来，一退就把整个弹窗关掉等于白配；
     * 页面3 的任务已经在云端跑，弹窗关掉它也不会停（要停必须点「取消」，见 [cancelTranscription]）。
     */
    private fun onBackPressed() {
        when (currentPage) {
            PAGE_TARGET_LANGUAGE -> {
                JL_Log.i(TAG, "onBackPressed", "back to transcribe page")
                showTranscribePage()
            }

            PAGE_UPLOADING -> JL_Log.i(TAG, "onBackPressed", "uploading, ignore back")

            else -> dismissAllowingStateLoss()
        }
    }

    /**
     * 三页只认回调：谁改状态、改完重画什么，全收在本类
     *
     * 页与页之间不直接通信（比如页面2 选完目标语种要回显到页面1），一律绕回这里改状态再渲染。
     */
    private fun setupPages() {
        binding.viewTranscribeForm.apply {
            onCloseClick = { dismissAllowingStateLoss() }
            onSourceLanguageClick = { onSourceLanguageChanged(it) }
            onTranslateSwitchChange = { onTranslateSwitchChanged(it) }
            onTargetLanguageClick = { showTargetLanguagePage() }
            onSubmit = { submitTranscription() }
        }
        binding.viewTargetLanguage.apply {
            onBackClick = { showTranscribePage() }
            onConfirmClick = { showTranscribePage() }
            onTargetLanguageClick = { onTargetLanguageChanged(it) }
        }
        binding.viewUploading.onCancelClick = { cancelTranscription() }
    }

    /**
     * 换源语种
     *
     * 目标语种列表是按源语种过滤出来的，旧选择可能正好等于新源语种（「中文 → 中文」），所以重挑一个；
     * 翻译开关一并关掉（既有行为）。
     */
    private fun onSourceLanguageChanged(language: String) {
        selectedSourceLanguage = language
        isTranslateEnabled = false
        selectedTargetLanguage = resolveTargetLanguage(language, selectedTargetLanguage)
        JL_Log.i(
            TAG, "onSourceLanguageChanged",
            "source=$language, target=$selectedTargetLanguage, translate=$isTranslateEnabled"
        )
        renderTranscribePage()
    }

    private fun onTranslateSwitchChanged(enabled: Boolean) {
        isTranslateEnabled = enabled
        renderTranscribePage()
    }

    private fun onTargetLanguageChanged(language: String) {
        selectedTargetLanguage = language
        renderTargetLanguagePage()
    }

    private fun submitTranscription() {
        JL_Log.i(
            TAG, "submitTranscription",
            "source=$selectedSourceLanguage, target=$selectedTargetLanguage, translate=$isTranslateEnabled"
        )
        (builder as Builder).submitTranscription?.invoke(
            this, selectedSourceLanguage, selectedTargetLanguage, isTranslateEnabled
        )
        showPage(PAGE_UPLOADING)
    }

    /**
     * 取消转写
     *
     * 「取消」与右上角「×」都走这里：**必须先回调取消再关弹窗** —— 只关弹窗的话云端任务还在跑，
     * 用户以为停了，其实还在占队列。
     */
    private fun cancelTranscription() {
        (builder as Builder).cancelTranscription?.invoke(this)
        dismissAllowingStateLoss()
    }

    private fun showTranscribePage() {
        renderTranscribePage()
        showPage(PAGE_TRANSCRIBE)
    }

    private fun showTargetLanguagePage() {
        renderTargetLanguagePage()
        showPage(PAGE_TARGET_LANGUAGE)
    }

    /** 切页：三页是同一份布局里的三个视图，切可见性即可（不重建视图、不丢选中态） */
    private fun showPage(page: Int) {
        currentPage = page
        binding.viewTranscribeForm.visibility =
            if (page == PAGE_TRANSCRIBE) View.VISIBLE else View.GONE
        binding.viewTargetLanguage.visibility =
            if (page == PAGE_TARGET_LANGUAGE) View.VISIBLE else View.GONE
        binding.viewUploading.visibility =
            if (page == PAGE_UPLOADING) View.VISIBLE else View.GONE
        // 点外部只在页面1 生效（= 放弃这次转写）：页面2 是配到一半，页面3 任务在跑，都不该被一次误触
        // 整个放弃。顺序要紧 —— setCanceledOnTouchOutside(true) 会把 Dialog 的 mCancelable 顶成 true，
        // 必须排在 isCancelable 之前，否则页面3 的双保险会被它盖掉
        dialog?.setCanceledOnTouchOutside(page == PAGE_TRANSCRIBE)
        // 页面3 连框架层面的 cancel 也一并关掉（返回键已由 [setupBackHandling] 接管，这是双保险）
        isCancelable = page != PAGE_UPLOADING
        // 页面3 是「转写/翻译跑在云端」的等待页：长录音要等几分钟，屏幕一黑用户就以为卡死了。
        // 页面3 期间弹窗也退不掉（返回键不响应、点外部不关），所以常亮与「任务在跑」是同生共死的
        setKeepScreenOn(page == PAGE_UPLOADING)
    }

    /**
     * 转写/翻译期间保持屏幕常亮
     *
     * 加在宿主 Activity 的窗口上（与实时翻译页、配对弹窗同一套写法），清掉的地方只有 [onDismiss]。
     */
    private fun setKeepScreenOn(keepOn: Boolean) {
        val window = activity?.window ?: return
        if (keepOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun renderTranscribePage() {
        binding.viewTranscribeForm.render(
            selectedSourceLanguage, selectedTargetLanguage, isTranslateEnabled
        )
    }

    private fun renderTargetLanguagePage() {
        binding.viewTargetLanguage.render(selectedSourceLanguage, selectedTargetLanguage)
    }

    class Builder(
        val defaultSourceLanguage: String = "zh-CN",
        val defaultTranslateEnabled: Boolean = false,
        val defaultTargetLanguage: String = "en-US",
        val transferMode: Int = TRANSFER_MODE_STREAM,//传输模式：传输录音文件 / 在线流式语音识别
        val submitTranscription: ((dialog: AIRecordTranscriptionDialog, sourceLanguage: String, targetLanguage: String, isTranslateEnabled: Boolean) -> Unit)? = null,
        val cancelTranscription: ((dialog: AIRecordTranscriptionDialog) -> Unit)? = null
    ) : CommonDialog.Builder() {
        init {
            cancelable = true
            widthRate = 1.0f
            gravity = Gravity.BOTTOM
        }

        override fun build(): AIRecordTranscriptionDialog = AIRecordTranscriptionDialog(this)
    }
}
