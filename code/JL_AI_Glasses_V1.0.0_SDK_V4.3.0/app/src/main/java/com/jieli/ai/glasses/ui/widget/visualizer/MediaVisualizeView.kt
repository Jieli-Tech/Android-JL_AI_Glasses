package com.jieli.ai.glasses.ui.widget.visualizer

import android.content.Context
import android.media.MediaPlayer
import android.util.AttributeSet
import androidx.core.net.toUri

/**
 * MediaVisualizeView
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 媒体音频振幅控件
 * @since 2025/6/23
 */
class MediaVisualizeView : VisualizeView {
    /**
     * 音乐播放器
     */
    private var mediaPlayer: MediaPlayer? = null

    constructor(context: Context) : super(context)

    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)

    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) : super(
        context,
        attrs,
        defStyleAttr
    )

    val isPlaying: Boolean
        get() = mediaPlayer?.isPlaying ?: false

    fun playMusic(context: Context, rawId: Int): Boolean {
        try {
            releaseMediaPlayer()
            MediaPlayer.create(context, rawId)?.let { player ->
                mediaPlayer = player
                player.setOnErrorListener { _: MediaPlayer?, _: Int, _: Int ->
                    release()
                    true
                }
                player.setOnCompletionListener { _: MediaPlayer? -> release() }
                player.setOnPreparedListener { mp: MediaPlayer? ->
                    mp?.let {
                        setAudioSessionId(it.audioSessionId)
                        it.start()
                    }
                }
                player.prepare()
                return true
            }
        } catch (_: Exception) {
        }
        return false
    }

    fun playMusic(context: Context, filePath: String): Boolean {
        try {
            releaseMediaPlayer()
            MediaPlayer.create(context, filePath.toUri())?.let { player ->
                mediaPlayer = player
                player.setOnErrorListener { _: MediaPlayer?, _: Int, _: Int ->
                    release()
                    true
                }
                player.setOnCompletionListener { _: MediaPlayer? -> release() }
                player.setOnPreparedListener { mp: MediaPlayer? ->
                    mp?.let {
                        setAudioSessionId(it.audioSessionId)
                        it.start()
                    }
                }
                player.prepare()
                return true
            }
        } catch (_: Exception) {
        }
        return false
    }

    override fun release() {
        releaseMediaPlayer()
        super.release()
    }

    private fun releaseMediaPlayer() {
        mediaPlayer?.let {
            if (it.isPlaying) {
                it.stop()
            }
            it.reset()
            it.release()
        }
        mediaPlayer = null
    }
}