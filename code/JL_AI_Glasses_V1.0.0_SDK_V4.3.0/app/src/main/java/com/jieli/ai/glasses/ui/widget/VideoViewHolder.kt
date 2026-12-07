package com.jieli.ai.glasses.ui.widget

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.SeekBar
import androidx.core.content.ContextCompat
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.ViewVideoBinding
import com.jieli.ai.glasses.ui.widget.ijk.IRenderView
import com.jieli.ai.glasses.util.VideoUtil
import com.jieli.bluetooth.utils.JL_Log
import tv.danmaku.ijk.media.player.IMediaPlayer
import tv.danmaku.ijk.media.player.IjkMediaPlayer
import kotlin.math.floor

/**
 * ViewPager 中视频页面的播放器管理器
 * @ClassName:      VideoViewHolder
 * @Description:    管理 ViewPager 中单个视频页面的播放器生命周期
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/29 19:44
 */
class VideoViewHolder(
    private val context: Context,
    private val binding: ViewVideoBinding,
    private val onFullscreenClick: (() -> Unit)? = null
) {
    companion object {
        private const val TAG = "VideoViewHolder"
        private const val DEFAULT_TIMEOUT = 5000
        const val MSG_PLAYER_STATE = 0x123
    }

    private val player = binding.ijkPlayerView
    private var isIjkPlayerInitialized = false
    private val fadeOutRunnable = Runnable { hidePlayBar() }

    private var isPaused = false
    private var isCompletion = false
    private var isShowPlayBar = false
    private var pendingResume = false
    private var playStarted = false
    private val handler = Handler(Looper.getMainLooper()) { msg ->
        if (msg.what == MSG_PLAYER_STATE) {
            showPlayBar(DEFAULT_TIMEOUT + 1)
        }
        false
    }


    init {
        binding.ivCenterPlay.setOnClickListener { togglePlay() }
        binding.btnPlayPause.setOnClickListener { togglePlay() }
        binding.btnFullscreen.setOnClickListener { onFullscreenClick?.invoke() }
    }

    /**
     * 初始化指定路径的视频（不自动播放）
     * 仅完成 IjkMediaPlayer 初始化和监听器注册，不调用 start()，
     * 避免 ViewPager 预创建多个页面时并发 prepareAsync 导致 native 崩溃。
     * 实际的 start → prepareAsync 流程由 resume() 首次调用时触发。
     */
    fun initPlay(videoPath: String) {
        JL_Log.i(TAG, "initPlay", videoPath)
        IjkMediaPlayer.loadLibrariesOnce(null)
        IjkMediaPlayer.native_profileBegin("libijkplayer.so")
        isIjkPlayerInitialized = true
        player.setVideoPath(videoPath)
        // 不调用 player.start()，避免 ViewPager 预加载时多个 IjkVideoView 并发 prepareAsync

        player.setOnPreparedListener {
            JL_Log.i(TAG, "onPrepared", "pendingResume=$pendingResume, isPaused=$isPaused")
            binding.seekBar.max = player.duration / 1000
            binding.seekBar.progress = 0
            if (pendingResume) {//是否处于暂停状态
                pendingResume = false
                isPaused = false
            } else {
                player.pause()
                player.seekTo(0)
                isPaused = true
            }
            showPlayBar(DEFAULT_TIMEOUT)
        }

        player.setOnCompletionListener {
            JL_Log.i(TAG, "onCompletion", "isPaused=$isPaused")
            binding.btnPlayPause.setImageResource(R.drawable.ic_play_small)
            binding.ivCenterPlay.visibility = View.VISIBLE
            isCompletion = true
            binding.seekBar.progress = binding.seekBar.max
            handler.removeCallbacks(progressUpdateRunnable)
            updateProgressTime()
        }

        player.setOnErrorListener(object : IMediaPlayer.OnErrorListener {
            override fun onError(mp: IMediaPlayer?, frameworkErr: Int, implementErr: Int): Boolean {
                JL_Log.e(TAG, "onError", "frameworkErr=$frameworkErr, implementErr=$implementErr")
                if (implementErr == -10000) return false
                return true
            }
        })

        binding.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val position = progress * 1000L
                player.seekTo(position.toInt())
                updateProgressTime()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                showPlayBar(3600000)
                isCompletion = false
                handler.removeCallbacks(progressUpdateRunnable)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                updateProgress()
                showPlayBar(DEFAULT_TIMEOUT)
            }
        })
    }

    /**
     * 暂停播放（页面不可见 / 退后台时调用）
     *
     * @return 本次是否真的暂停了。用户自己按过暂停时为 false——调用方据此区分「自动暂停」与
     * 「用户主动暂停」，回前台时才不会把用户按下的暂停给续上。
     */
    fun pause(): Boolean {
        //暂停可能连带触发 onCompletion 而再次走进来，靠 isPaused 挡住重入
        if (player.isPlaying && !isPaused) {
            isPaused = true
            player.pause()
            updatePlayButtonState()
            return true
        }
        return false
    }

    /**
     * 恢复播放（页面重新可见时调用）
     * 首次调用时触发 player.start() → prepareAsync 流程
     */
    fun resume() {

        if (!playStarted) {
            // 首次启动：调用 start() 触发 prepareAsync，后续由 onPrepared 控制
            playStarted = true
            pendingResume = true  // 标记需要播放，避免 onPrepared 中暂停
            player.start()
            isCompletion = false
            updatePlayButtonState()
        } else if (isPaused) {
            isPaused = false
            player.start()
            isCompletion = false
            updatePlayButtonState()
            if (isShowPlayBar) {
                handler.post(progressUpdateRunnable)
            }
            handler.removeMessages(MSG_PLAYER_STATE)
            handler.sendEmptyMessageDelayed(MSG_PLAYER_STATE, 100)
        } else if (!player.isPlaying) {
            pendingResume = true
        }
    }

    /**
     * 释放播放器资源
     */
    fun release() {
        handler.removeCallbacksAndMessages(null)
        player.stopPlayback()
        player.release(true)
        if (isIjkPlayerInitialized) {
            IjkMediaPlayer.native_profileEnd()
            isIjkPlayerInitialized = false
        }
    }


    private fun togglePlay() {
        if (player.isPlaying) {
            player.pause()
        } else {
            player.start()
            isCompletion = false
        }
        handler.removeMessages(MSG_PLAYER_STATE)
        handler.sendEmptyMessageDelayed(MSG_PLAYER_STATE, 100)
    }

    private fun updatePlayButtonState() {
        if (player.isPlaying) {
            binding.ivCenterPlay.visibility = View.GONE
            binding.btnPlayPause.setImageResource(R.drawable.ic_pause_small)
        } else {
            binding.ivCenterPlay.visibility = View.VISIBLE
            binding.btnPlayPause.setImageResource(R.drawable.ic_play_small)
        }
    }

    private val progressUpdateRunnable = object : Runnable {
        override fun run() {
            if (isShowPlayBar && player.isPlaying) {
                updateProgress()
                handler.postDelayed(this, 800)
            }
        }
    }

    fun showPlayBar(timeout: Int) {
        JL_Log.i(TAG, "showPlayBar", "showBar: timeout=$timeout, isPlayBar=$isShowPlayBar")
        if (!isShowPlayBar) {
            binding.clPlayerBottomBar.visibility = View.VISIBLE
            isShowPlayBar = true
            updateProgress()
        }
        updatePlayButtonState()

        handler.removeCallbacks(progressUpdateRunnable)
        if (player.isPlaying) {
            handler.post(progressUpdateRunnable)
        }

        if (timeout != 0) {
            handler.removeCallbacks(fadeOutRunnable)
            handler.postDelayed(fadeOutRunnable, timeout.toLong())
        }
    }

    fun hidePlayBar() {
        JL_Log.i(TAG, "hidePlayBar", "hideBar: isPlayBar=$isShowPlayBar")
        if (isShowPlayBar) {
            handler.removeCallbacks(progressUpdateRunnable)
            binding.clPlayerBottomBar.visibility = View.GONE
            isShowPlayBar = false
        }
    }

    fun changeOrientation(orientation: Int) {
        player.setAspectRatio(IRenderView.AR_ASPECT_FIT_PARENT)

        // 将 dp 转换为 px
        val paddingStart = dpToPx(8f)
        val paddingTop = dpToPx(5f)
        val paddingEnd = dpToPx(8f)

        if (orientation == 1) {
            // 横屏：底部 padding 58dp
            val paddingBottom = 0
            binding.clPlayerBottomBar.setBackgroundColor(
                ContextCompat.getColor(
                    context,
                    R.color.transparent
                )
            )
            binding.clPlayerBottomBar.setPadding(
                paddingStart,
                paddingTop,
                paddingEnd,
                paddingBottom
            )
        } else {
            // 竖屏：底部 padding 0dp
            val paddingBottom = dpToPx(58f)
            binding.clPlayerBottomBar.setBackgroundColor(
                ContextCompat.getColor(
                    context,
                    R.color.black
                )
            )
            binding.clPlayerBottomBar.setPadding(
                paddingStart,
                paddingTop,
                paddingEnd,
                paddingBottom
            )
        }
    }

    // dp 转 px 工具函数
    private fun dpToPx(dp: Float): Int {
        return (dp * context.resources.displayMetrics.density + 0.5f).toInt()
    }

    // region 进度更新
    private fun updateProgress() {
        var position = player.currentPosition
        val duration = player.duration
        if (position > duration) position = duration

        if (duration > 0) {
            val progress = floor((position / 1000.0f).toDouble()).toInt()
            if (isCompletion) {
                binding.seekBar.progress = binding.seekBar.max
            } else {
                binding.seekBar.progress = progress
            }
        }
        updateProgressTime()
    }

    @SuppressLint("SetTextI18n")
    private fun updateProgressTime() {
        var position = player.currentPosition
        val duration = player.duration
        if (position > duration) position = duration

        val progressTime = if (position >= duration || isCompletion) {
            duration
        } else {
            position
        }

        val current = VideoUtil.formatDurationMS(progressTime)
        val total = VideoUtil.formatDurationMS(duration)
        binding.tvPlayTime.text = "$current/$total"
    }

}
