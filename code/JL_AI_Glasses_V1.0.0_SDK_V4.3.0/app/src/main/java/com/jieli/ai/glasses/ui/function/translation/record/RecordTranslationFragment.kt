package com.jieli.ai.glasses.ui.function.translation.record

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.os.bundleOf
import androidx.lifecycle.Observer
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.ai.glasses.data.model.translation.TranslateState
import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.ai.glasses.databinding.FragmentRecordTranslationBinding
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.language.Language
import com.jieli.ai.glasses.ui.base.BaseActivity
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.function.translation.TranslateViewModel
import com.jieli.ai.glasses.ui.function.translation.basic.BasicTranslationFragment
import com.jieli.ai.glasses.ui.widget.dialog.TipsDialog
import com.jieli.ai.glasses.ui.widget.visualizer.record.data.IdleState
import com.jieli.ai.glasses.ui.widget.visualizer.record.data.StartState
import com.jieli.ai.glasses.ui.widget.visualizer.record.data.WorkingState
import com.jieli.ai.glasses.util.TranslateUtil
import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bluetooth.constant.Constants as BtConstants

/**
 * RecordTranslationFragment
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/11
 * note: 同声传译界面 (Simultaneous Interpreting)
 */
class RecordTranslationFragment : BasicTranslationFragment() {

    private lateinit var binding: FragmentRecordTranslationBinding

    private val translateStateObserver = Observer<TranslateState> { state ->
        if (!isFragmentValid) return@Observer
        when (state) {
            TranslateState.STATE_IDLE -> {
                binding.btnPp.setImageResource(R.drawable.ic_play_record_blue)
                binding.btnPp.isClickable = false
                binding.viewPlayWave.release()
            }

            TranslateState.STATE_WORKING -> {
                binding.btnPp.isClickable = true
                binding.btnPp.setImageResource(R.drawable.ic_pause_record_blue)
                binding.viewPlayWave.startRecord { recordState ->
                    when (recordState) {
                        is StartState -> {
                            // 录音已开始
                        }

                        is WorkingState -> {
                            viewModel.writeAudioData(
                                AudioData(
                                    AudioData.SOURCE_PHONE_MIC,
                                    BtConstants.AUDIO_TYPE_PCM,
                                    recordState.data
                                )
                            )
                        }

                        is IdleState -> {
                            if (recordState.code != ErrorCode.ERR_NONE) {
                                showError(
                                    CommonUtil.formatString(
                                        "%s\n%s : %s, %s",
                                        getString(R.string.recording_failed),
                                        getString(R.string.error_code),
                                        CommonUtil.formatInt(recordState.code),
                                        recordState.message
                                    )
                                )
                            }
                        }
                    }
                }
            }

            TranslateState.STATE_PAUSE -> {
                binding.btnPp.isClickable = true
                binding.btnPp.setImageResource(R.drawable.ic_play_record_blue)
                binding.viewPlayWave.release()
            }
        }
    }

    private val translationRecordObserver = Observer<OpResult<TranslationRecord>> { result ->
        if (!isFragmentValid) return@Observer
        if (result.isSuccess()) {
            result.data?.let { updateTranslateUI(it) }
            return@Observer
        }
        showError(TranslateViewModel.buildErrorTips(requireContext(), result))
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentRecordTranslationBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun getTranslationMode(): Int = TranslationMode.MODE_RECORDING_TRANSLATION

    override fun addObservers() {
        super.addObservers()
        viewModel.translateStateMLD.observeForever(translateStateObserver)
        viewModel.translationRecordMLD.observeForever(translationRecordObserver)

        viewModel.workTimeMLD.observe(viewLifecycleOwner) { time ->
            if (!isFragmentValid) return@observe
            binding.viewToolBar.tvTitle.text = TranslateUtil.formatDuration(time ?: 0)
        }
        viewModel.muteStateMLD.observe(viewLifecycleOwner) { isMute ->
            if (!isFragmentValid) return@observe
            // 图标表示当前状态而不是点击后的动作：静音中就显示喇叭打叉
            binding.viewToolBar.btnVolumeCtrl.setImageResource(
                if (isMute == true) R.drawable.ic_mute_black else R.drawable.ic_voice_black
            )
        }
        viewModel.saveSessionRecordMLD.observe(viewLifecycleOwner) { result ->
            if (!isFragmentValid || null == result) return@observe
            val sessionId = result.data
            if (result.isSuccess() && sessionId != null) {
                CommonActivity.startActivity(
                    requireContext(), SessionRecordFragment::class.java.canonicalName,
                    bundleOf(Constants.KEY_TRANSLATION_SESSION_ID to sessionId)
                )
            }
            // 收尾回调已到，无论有没有会话都要关页；失败(会话被删/无有效记录)时不能让页面停着
            // 等基类的兜底超时
            finish()
        }
    }

    override fun removeObservers() {
        viewModel.translateStateMLD.removeObserver(translateStateObserver)
        viewModel.translationRecordMLD.removeObserver(translationRecordObserver)
        super.removeObservers()
    }

    override fun initUI() {
        super.initUI()
        if (requireActivity() is BaseActivity) {
            (requireActivity() as BaseActivity).onBackPressedIntercept = {
                exitFragment()
                true
            }
        }
        binding.viewToolBar.ivTranslationDirection.setImageResource(R.drawable.ic_left_arrow_gray)
        binding.viewToolBar.btnBack.setOnClickListener { exitFragment() }
        binding.viewToolBar.btnVolumeCtrl.setOnClickListener {
            if (!viewModel.isTranslating()) return@setOnClickListener
            viewModel.setMuteState(!viewModel.isMute())
        }
        binding.btnPp.setOnClickListener {
            if (!viewModel.isTranslating()) return@setOnClickListener
            if (viewModel.isPaused()) {
                viewModel.resumeTranslate()
            } else {
                viewModel.pauseTranslate()
            }
        }

        binding.btnStopTranslation.setOnClickListener {
            JL_Log.i(TAG, "exitFragment", "User actively exits translation mode.")
            viewModel.exitMode()
        }

        binding.viewToolBar.tvDestLanguage.text =
            Language.getDisplayName(requireContext(), destLanguage)
        binding.viewToolBar.tvSrcLanguage.text =
            Language.getDisplayName(requireContext(), srcLanguage)
    }

    private fun exitFragment() {
        if (viewModel.isTranslating()) {
            viewModel.pauseTranslate()
            TipsDialog.Builder().apply {
                content(getString(R.string.exit_simultaneous_interpreting))
                cancelBtn(color = R.color.blue_3D9AFF) { _, _ -> viewModel.resumeTranslate() }
                confirmBtn { _, _ -> viewModel.exitMode(true) }
            }.build().show(childFragmentManager, TipsDialog::class.java.simpleName)
        } else {
            finish()
        }
    }

    private fun updateTranslateUI(record: TranslationRecord) {
        if (!isFragmentValid) return
        if (record.srcText.isNotEmpty()) {
            binding.tvSrcContent.append(record.srcText)
        }
        if (record.destText.isNotEmpty()) {
            binding.tvDestContent.append(record.destText)
        }
    }
}
