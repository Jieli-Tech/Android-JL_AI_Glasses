package com.jieli.ai.glasses.ui.function.translation.basic

import android.os.Bundle
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.ai.glasses.data.model.translation.TranslationSessionRecord
import com.jieli.ai.glasses.databinding.ViewRecordPlayerBinding
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.function.translation.SessionRecordViewModel
import com.jieli.ai.glasses.util.TranslateUtil
import com.jieli.bluetooth.utils.CommonUtil

/**
 * BasicRecordFragment
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译记录基类
 * @since 2026/8/18
 */
abstract class BasicRecordFragment : BaseFragment() {

    protected lateinit var viewModel: SessionRecordViewModel

    /** 是否已自动开始播放 (记录页数据刷新不应重复触发播放) */
    private var autoPlayed = false

    abstract val playType: Int

    abstract fun updateSessionRecord(sessionRecord: TranslationSessionRecord)

    abstract fun updatePlayerState(state: Int)

    abstract fun updateSessionState(sessionState: StateResult<Int>)

    abstract fun updateTranslationRecord(record: TranslationRecord?)

    @Suppress("DEPRECATION")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val sessionId = arguments?.getInt(Constants.KEY_TRANSLATION_SESSION_ID, -1) ?: -1
        if (sessionId == -1) {
            finish()
            return
        }
        viewModel = ViewModelProvider(
            this,
            SessionRecordViewModel.Factory(sessionId)
        )[SessionRecordViewModel::class.java]
        initUI()
        addObservers()
    }

    protected open fun addObservers() {
        viewModel.sessionRecordMLD.observe(viewLifecycleOwner) { sessionRecord ->
            this.updateSessionRecord(sessionRecord)
        }
        viewModel.playerStateMLD.observe(viewLifecycleOwner) { state ->
            this.updatePlayerState(state)
        }
        viewModel.sessionStateMLD.observe(viewLifecycleOwner) { stateResult ->
            this.updateSessionState(stateResult)
        }
        viewModel.recordStateMLD.observe(viewLifecycleOwner) { result ->
            if (!isFragmentValid || null == result) return@observe
            if (result.isSuccess()) { //播放成功
                updateTranslationRecord(result.data)
                return@observe
            }
            //播放音频失败
            val record = viewModel.getRecordByPosition(result.op) ?: return@observe
            val content: String? = if (this.playType == TranslationSessionRecord.TYPE_DEST_TEXT)
                record.destText
            else
                record.srcText
            showTips(
                CommonUtil.formatString(
                    "%s\n%s : %s, %s",
                    getString(R.string.play_failed, content), getString(R.string.error_code),
                    CommonUtil.formatInt(result.code), result.message
                )
            )
        }
    }

    protected open fun initUI() {

    }

    /**
     * 记录页首次加载完成后自动播放一次
     *
     * 原文 WAV 改为打开记录页时懒合成, 合成完成会刷新记录页数据;
     * 不加守卫的话每次刷新都会从头重播。
     */
    protected fun autoPlayIfNeeded() {
        if (autoPlayed) return
        autoPlayed = viewModel.play(playType)
    }

    protected fun initViewPlayer(binding: ViewRecordPlayerBinding) {
        binding.sbProgress.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            var isFromUser: Boolean = false

            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                isFromUser = fromUser
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                if (!isFromUser) return
                val progress: Int = seekBar.progress
                if (!viewModel.playByProgress(playType, progress)) {
                    showTips(getString(R.string.playback_failed))
                }
            }
        })
        binding.btnPp.setOnClickListener {
            if (viewModel.isPlaying) {
                viewModel.pause()
            } else if (viewModel.isPaused) {
                viewModel.resume()
            } else {
                viewModel.play(playType)
            }
        }
    }

    /**
     * 播放器是否处于播放或暂停中
     *
     * 原文 WAV 懒合成完成会刷新会议记录, 播放中只能更新总时长,
     * 否则会把进度条、选中项和高亮重置回起点。
     */
    protected fun isPlayerActive(): Boolean {
        return viewModel.isPlaying || viewModel.isPaused
    }

    protected fun updateProgress(binding: ViewRecordPlayerBinding, progress: Int) {
        if (!isFragmentValid) return
        // 原文 WAV 按需合成, 结束时长可能暂时小于当前播放位置:
        // 先把总时长顶上去再设置进度, 保证左侧播放时间不会大于右侧结束时间
        if (progress > binding.sbProgress.max) {
            binding.sbProgress.max = progress
            updateTime(binding.tvEndTime, progress)
        }
        binding.sbProgress.progress = progress
        updateTime(binding.tvStartTime, progress)
    }

    protected fun updateTime(textView: TextView, time: Int) {
        textView.text = TranslateUtil.formatDurationToHm(time)
    }
}
