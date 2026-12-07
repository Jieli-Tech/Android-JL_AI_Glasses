package com.jieli.ai.glasses.ui.function.translation.record

import android.os.Bundle
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.ai.glasses.data.model.translation.TranslationSessionRecord
import com.jieli.ai.glasses.databinding.FragmentSessionRecordBinding
import com.jieli.ai.glasses.tool.translate.player.AudioPlayer
import com.jieli.ai.glasses.ui.function.translation.basic.BasicRecordFragment

/**
 * SessionRecordFragment
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 同声传译记录
 * @since 2026/8/18
 */
class SessionRecordFragment : BasicRecordFragment() {

    private lateinit var binding: FragmentSessionRecordBinding

    /** 当前展示的会议记录 */
    private var lastSessionRecord: TranslationSessionRecord? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentSessionRecordBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override val playType: Int = TranslationSessionRecord.TYPE_SRC_TEXT

    override fun updateSessionRecord(sessionRecord: TranslationSessionRecord) {
        if (!isFragmentValid) return
        val max = sessionRecord.getDuration(playType)
        updateTime(binding.viewPlayer.tvEndTime, max)
        binding.viewPlayer.sbProgress.max = max
        // 原文 WAV 懒合成完成会用同一个记录对象反复刷新: 只更新结束时长,
        // 不能重置进度、内容高亮和播放状态, 否则正在播放的进度会被打回起点
        if (sessionRecord === lastSessionRecord) return
        lastSessionRecord = sessionRecord
        binding.viewTopBar.tvTitle.text = sessionRecord.session.title
        binding.tvSrcContent.text = sessionRecord.getText(TranslationSessionRecord.TYPE_SRC_TEXT)
        binding.tvDestContent.text = sessionRecord.getText(TranslationSessionRecord.TYPE_DEST_TEXT)
        updateProgress(binding.viewPlayer, 0)
        updatePlayerState(AudioPlayer.STATE_IDLE)
        autoPlayIfNeeded()
    }

    override fun updatePlayerState(state: Int) {
        if (!isFragmentValid) return
        binding.viewPlayer.btnPp.apply {
            text = getString(
                if (state == AudioPlayer.STATE_PLAYING) {
                    R.string.pause
                } else {
                    R.string.playback
                }
            )
            setCompoundDrawablesRelativeWithIntrinsicBounds(
                if (state == AudioPlayer.STATE_PLAYING) {
                    R.drawable.ic_pause_session_blue
                } else {
                    R.drawable.ic_play_sessions_blue
                }, 0, 0, 0
            )
        }
    }

    override fun updateSessionState(sessionState: StateResult<Int>) {
        if (!isFragmentValid) return
        when (sessionState.state) {
            StateResult.STATE_WORKING -> {
                sessionState.progress.let {
                    if (it >= 0) {
                        updateProgress(binding.viewPlayer, it.toInt())
                    }
                }
            }

            StateResult.STATE_STOP -> {
                if (sessionState.isSuccess()) {
                    updateProgress(binding.viewPlayer, binding.viewPlayer.sbProgress.max)
                }
                binding.tvSrcContent.setTextColor(
                    ContextCompat.getColor(
                        requireContext(),
                        R.color.text_color
                    )
                )
                binding.tvSrcContent.text = binding.tvSrcContent.getText().toString()
                binding.tvDestContent.setTextColor(
                    ContextCompat.getColor(
                        requireContext(),
                        R.color.black_80000000
                    )
                )
                binding.tvDestContent.text = binding.tvDestContent.getText().toString()
            }
        }
    }

    override fun updateTranslationRecord(record: TranslationRecord?) {
        if (!isFragmentValid || null == record) return
        val srcText = record.srcText
        val allSrcText = binding.tvSrcContent.text.toString()
        val startPos = allSrcText.indexOf(srcText)
        val color = ContextCompat.getColor(requireContext(), R.color.orange_F89514)
        if (startPos != -1) {
            val endPos = startPos + srcText.length
            SpannableString(allSrcText).apply {
                setSpan(
                    ForegroundColorSpan(color),
                    startPos, endPos, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                binding.tvSrcContent.text = this
            }
        }

        val destText = record.destText
        val allDestText = binding.tvDestContent.text.toString()
        val startPos1 = allDestText.indexOf(destText)
        if (startPos1 != -1) {
            val endPos1 = startPos1 + destText.length
            SpannableString(allDestText).apply {
                setSpan(
                    ForegroundColorSpan(color),
                    startPos1, endPos1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                binding.tvDestContent.text = this
            }
        }
    }

    override fun initUI() {
        super.initUI()
        binding.viewTopBar.btnLeft.setOnClickListener { finish() }
        initViewPlayer(binding.viewPlayer)
    }
}