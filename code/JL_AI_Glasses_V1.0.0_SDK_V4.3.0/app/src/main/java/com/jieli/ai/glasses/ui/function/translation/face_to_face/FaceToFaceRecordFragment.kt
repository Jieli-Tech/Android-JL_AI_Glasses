package com.jieli.ai.glasses.ui.function.translation.face_to_face

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.ai.glasses.data.model.translation.TranslationSessionRecord
import com.jieli.ai.glasses.databinding.FragmentFaceToFaceRecordBinding
import com.jieli.ai.glasses.tool.translate.player.AudioPlayer
import com.jieli.ai.glasses.ui.function.translation.basic.BasicRecordFragment
import com.jieli.ai.glasses.util.ViewUtil

/**
 * FaceToFaceRecordFragment
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 面对面翻译记录
 * @since 2026/8/18
 */
class FaceToFaceRecordFragment : BasicRecordFragment() {

    private lateinit var binding: FragmentFaceToFaceRecordBinding
    private lateinit var adapter: TranslationRecordAdapter

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentFaceToFaceRecordBinding.inflate(inflater, container, false).also {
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
        // 播放中刷新 (原文 WAV 懒合成完成) 只更新总时长, 否则会重置进度和选中项
        if (isPlayerActive()) return
        binding.viewTopBar.tvTitle.text = sessionRecord.session.title
        adapter.submitList(sessionRecord.records)
        adapter.selectedItem = null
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
                adapter.selectedItem = null
            }
        }
    }

    override fun updateTranslationRecord(record: TranslationRecord?) {
        if (!isFragmentValid || null == record) return
        adapter.selectedItem = record
        val position = adapter.itemIndexOfFirst(record)
        val isItemVisible = ViewUtil.isItemVisible(binding.rvTranslationRecord, position, true)
        if (!isItemVisible) {
            binding.rvTranslationRecord.scrollToPosition(position)
        }
    }

    override fun initUI() {
        super.initUI()
        binding.viewTopBar.btnLeft.setOnClickListener {
            finish()
        }
        initViewPlayer(binding.viewPlayer)

        adapter = TranslationRecordAdapter().apply {
            setOnItemClickListener { _, _, position ->
                val item = adapter.getItem(position) ?: return@setOnItemClickListener
                if (adapter.isSelectedItem(item)) return@setOnItemClickListener
                viewModel.playByPosition(playType, position)
            }
            setItemSelectedColor(R.color.orange_F89514, R.color.orange_F89514)
        }
        binding.rvTranslationRecord.adapter = adapter
    }
}