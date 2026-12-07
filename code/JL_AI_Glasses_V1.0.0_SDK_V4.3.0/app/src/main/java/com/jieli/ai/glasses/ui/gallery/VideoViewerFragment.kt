/**
 * Des:
 * author: Bob
 * date: 2026/05/22
 * Copyright: Jieli Technology
 * Modify date:
 * Modified by:
 */

package com.jieli.ai.glasses.ui.gallery

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.activity.addCallback
import androidx.fragment.app.Fragment
import com.google.android.material.snackbar.Snackbar
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.FragmentVideoViewerBinding
import com.jieli.ai.glasses.ui.gallery.bean.JlFileInfo
import com.jieli.ai.glasses.ui.widget.ijk.IRenderView
import com.jieli.ai.glasses.ui.widget.ijk.IjkVideoView
import com.jieli.ai.glasses.util.IntentConst
import com.jieli.ai.glasses.util.VideoUtil
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.show
import com.jieli.bluetooth.utils.JL_Log
import tv.danmaku.ijk.media.player.IMediaPlayer
import tv.danmaku.ijk.media.player.IjkMediaPlayer
import kotlin.math.floor

private const val TAG = "VideoViewerFragment"
@Deprecated("使用MediaPreviewFragment代替", level = DeprecationLevel.HIDDEN  )
class VideoViewerFragment : Fragment() {
    companion object {
        const val DEFAULT_TIMEOUT = 5000
        const val MSG_PLAYER_STATE = 0x123
    }
    private lateinit var binding: FragmentVideoViewerBinding
    private lateinit var player: IjkVideoView

    private var selectFileInfo: JlFileInfo? = null
    private var isIjkPlayerInitialized = false
    private val fadeOutRunnable = Runnable { hidePlayBar() }
    private var isPaused = false
    private var isCompletion = false
    private var isShowPlayBar = false
    private val handler = Handler(Looper.getMainLooper()) { msg ->
        if (msg.what == MSG_PLAYER_STATE) {
            showPlayBar(DEFAULT_TIMEOUT + 1)
        }
        false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        arguments?.let {
            selectFileInfo = if (Build.VERSION.SDK_INT >= 33) {
                it.getParcelable(IntentConst.FILE_INFO, JlFileInfo::class.java)
            } else {
                it.getParcelable(IntentConst.FILE_INFO)
            }
            JL_Log.i(TAG, "onCreate", "File info=$selectFileInfo")
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        binding = FragmentVideoViewerBinding.inflate(inflater, container, false)
        player = binding.ijkPlayerView
        binding.root.setOnTouchListener(onTouchListener)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        selectFileInfo?.run {
            binding.tvFileDate.text = dateFormated
            binding.tvFileTime.text = timeFormated
            initPlayer()
        }

        binding.ivBack.setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner) {
            val orientation = resources.configuration.orientation
            if (ActivityInfo.SCREEN_ORIENTATION_PORTRAIT != orientation) {
                changeOrientation()
            } else {
                requireActivity().finish()
            }
        }

        binding.ivCenterPlay.setOnClickListener { togglePlay() }
        binding.btnPlayPause.setOnClickListener { togglePlay() }
        binding.btnFullscreen.setOnClickListener { changeOrientation() }
    }

    override fun onResume() {
        super.onResume()
        if (isPaused) {
            isPaused = false
            togglePlay()// on resume
        }
    }

    override fun onPause() {
        super.onPause()
        if (!isPaused) {
            isPaused = true
            togglePlay()// on pause
        }
    }

    override fun onStop() {
        super.onStop()
        player.pause()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        handler.removeCallbacksAndMessages(null)
        player.stopPlayback()
        player.release(true)
        if (isIjkPlayerInitialized) IjkMediaPlayer.native_profileEnd()
        isIjkPlayerInitialized = false
    }

    private val onTouchListener = object : View.OnTouchListener {
        override fun onTouch(v: View, event: MotionEvent): Boolean {
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    showPlayBar(0) // show until hide is called
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    v.performClick()
                    showPlayBar(DEFAULT_TIMEOUT + 2) // action up
                    return true
                }
            }
            return false
        }
    }

    private fun initPlayer() {
        val videoUrl = selectFileInfo?.path ?: return
        JL_Log.i(TAG, "initPlayer", videoUrl)
        IjkMediaPlayer.loadLibrariesOnce(null)
        IjkMediaPlayer.native_profileBegin("libijkplayer.so")
        isIjkPlayerInitialized = true
        player.setVideoPath(videoUrl)
        player.start()
        player.setOnPreparedListener {
            JL_Log.i(TAG, "onPrepared", "duration=${player.duration}")
            binding.seekBar.setMax(player.getDuration() / 1000)
            binding.seekBar.progress = 0

            showPlayBar(DEFAULT_TIMEOUT + 3)
        }

        player.setOnCompletionListener {
            JL_Log.i(TAG, "onCompletion", "isPaused=$isPaused")
            binding.btnPlayPause.setImageResource(R.drawable.ic_play_small)
            binding.ivCenterPlay.show()
            isCompletion = true
        }

        player.setOnErrorListener(object : IMediaPlayer.OnErrorListener {
            override fun onError(mp: IMediaPlayer?, frameworkErr: Int, implementErr: Int): Boolean {
                JL_Log.e(TAG, "onError", "frameworkErr${frameworkErr}, implementErr=${implementErr}")
                if (implementErr == -10000) return false

                requireActivity().onBackPressedDispatcher.onBackPressed()

                Snackbar.make(binding.root, getString(R.string.player_not_support_media),
                    Snackbar.LENGTH_LONG).show()
                return true
            }
        })

        binding.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) {
                    return
                }
                val position = progress * 1000L
                player.seekTo(position.toInt())
                updateProgressTime()// on progress changed
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                showPlayBar(3600000)// on Start Tracking Touch
                isCompletion = false
                handler.removeCallbacks(progressUpdateRunnable)
            }
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                updateProgress()// seekbar stop tracking
                showPlayBar(DEFAULT_TIMEOUT + 4)
            }
        })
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

    private val progressUpdateRunnable = object: Runnable {
        override fun run() {
            if (isShowPlayBar && player.isPlaying) {
                updateProgress()// progress regular runnable
                handler.postDelayed(this, 800)
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private fun updateProgressTime() {
        var progressTime: Int
        var position = player.getCurrentPosition()
        val duration = player.getDuration()
        if (position > duration) position = duration

        progressTime = if (position >= duration || isCompletion) {
            duration
        } else {
            position
        }

        val current = VideoUtil.formatDurationMS(progressTime)
        val total = VideoUtil.formatDurationMS(duration)
//        JLog.i(TAG, "current=${current}, total=${total}")
        binding.tvPlayTime.text = "$current/$total"
    }

    private fun updatePlayButtonState() {
        if (player.isPlaying) {
            binding.ivCenterPlay.gone()
            binding.btnPlayPause.setImageResource(R.drawable.ic_pause_small)
        } else {
            binding.ivCenterPlay.show()
            binding.btnPlayPause.setImageResource(R.drawable.ic_play_small)
        }
    }

    private fun showPlayBar(timeout: Int) {
        JL_Log.i(TAG, "showPlayBar", "showBar: timeout=$timeout, is PlayBar=$isShowPlayBar")
        if (!isShowPlayBar) {
            binding.clPlayerTopBar.show()
            binding.clPlayerBottomBar.show()
            isShowPlayBar = true
            updateProgress()// show play bar
        }
        updatePlayButtonState()// from show()

        handler.removeCallbacks(progressUpdateRunnable)
        if (player.isPlaying) {
            handler.post(progressUpdateRunnable)
        }

        if (timeout != 0) {
            handler.removeCallbacks(fadeOutRunnable)
            handler.postDelayed(fadeOutRunnable, timeout.toLong())
        }
    }

    private fun hidePlayBar() {
        if (isShowPlayBar) {
            handler.removeCallbacks(progressUpdateRunnable)
            binding.clPlayerTopBar.gone()
            binding.clPlayerBottomBar.gone()
            isShowPlayBar = false
        }
    }

    private fun updateProgress() {
        var position = player.getCurrentPosition()
        val duration = player.getDuration()
        if (position > duration) position = duration

        if (duration > 0) {
            val progress = floor((position / 1000.0f).toDouble()).toInt()
//            JLog.i(TAG, "updateProgress position=$position, duration=$duration, progress=$progress")
            if (isCompletion) {
                binding.seekBar.progress = binding.seekBar.max
            } else {
                binding.seekBar.progress = progress
            }
        }

        updateProgressTime()// update progress
    }

    private fun changeOrientation() {
        val orientation = resources.configuration.orientation
        JL_Log.i(TAG, "changeOrientation", "orientation=$orientation")
        if (orientation == 1) {
            player.setAspectRatio(IRenderView.AR_ASPECT_FIT_PARENT)
            requireActivity().setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
            binding.btnFullscreen.gone()
        } else {
            player.setAspectRatio(IRenderView.AR_ASPECT_FIT_PARENT)
            requireActivity().setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_USER)
            binding.btnFullscreen.show()
        }
    }
}