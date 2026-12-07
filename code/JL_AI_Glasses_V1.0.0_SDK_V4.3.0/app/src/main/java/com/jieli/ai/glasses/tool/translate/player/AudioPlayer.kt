package com.jieli.ai.glasses.tool.translate.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Build
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue

/**
 * AudioPlayer
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 音频播放器 — PCM/WAV 播放, 扬声器切换
 */
class AudioPlayer private constructor() {

    companion object {
        private const val TAG = "AudioPlayer"
        const val CHANNEL_NUM = AudioFormat.CHANNEL_OUT_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        const val SAMPLE_RATE = 16000

        const val STATE_IDLE = 0
        const val STATE_PLAYING = 1
        const val STATE_PAUSE = 2

        private const val TYPE_PCM = 0
        private const val TYPE_WAV = 1

        @Volatile
        private var instance: AudioPlayer? = null

        fun getInstance(): AudioPlayer {
            return instance ?: synchronized(this) {
                instance ?: AudioPlayer().also { instance = it }
            }
        }
    }

    private val audioTrack: AudioTrack = AudioTrack(
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build(),
        AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setEncoding(AUDIO_FORMAT)
            .setChannelMask(CHANNEL_NUM)
            .build(),
        AudioTrack.getMinBufferSize(SAMPLE_RATE, CHANNEL_NUM, AUDIO_FORMAT),
        AudioTrack.MODE_STREAM,
        AudioManager.AUDIO_SESSION_ID_GENERATE
    )

    private val mediaPlayer: MediaPlayer = MediaPlayer().apply {
        setOnCompletionListener {
            JL_Log.i(TAG, "OnCompletion", "play finish.")
            callbackCompletion()
        }
        setOnErrorListener { _, what, extra ->
            JL_Log.i(TAG, "onError", "---> what : $what, extra : $extra")
            callbackError(what, "$extra")
            true
        }
        setOnPreparedListener { mp ->
            JL_Log.i(TAG, "onPrepared", "---> start play")
            mp.start()
            callbackStart(mp.duration, 0)
        }
    }

    private var threadPool: ExecutorService? = null
    private var handleTaskThread: HandleTaskThread? = null
    @Volatile
    private var wrapper: PlayMusicWrapper? = null

    val isPlaying: Boolean get() = wrapper?.playState == STATE_PLAYING
    val isPaused: Boolean get() = wrapper?.playState == STATE_PAUSE

    private val calcProcessRunnable = Runnable {
        while (wrapper != null) {
            val w = wrapper ?: break
            if (w.playState == STATE_IDLE) break
            val progress = mediaPlayer.currentPosition
            val duration = mediaPlayer.duration
            if (progress >= duration) {
                JL_Log.d(TAG, "calcProcess", "Play finish.")
                break
            }
            w.callback?.onProgress(w.filePath, progress)
            Thread.sleep(300)
        }
    }

    private val checkPlaybackRunnable = Runnable {
        while (wrapper != null) {
            val w = wrapper ?: break
            if (w.playState == STATE_IDLE) break
            val totalFrames = w.dataSize / 2
            val position = audioTrack.playbackHeadPosition
            if (position >= totalFrames) {
                JL_Log.d(TAG, "checkPlaybackStatus", "Play finish.")
                callbackCompletion()
                break
            }
            w.callback?.onProgress(w.filePath, position)
            Thread.sleep(300)
        }
    }

    fun play(task: PlayTask): Boolean {
        if (handleTaskThread?.isRunning != true) {
            handleTaskThread = HandleTaskThread()
            handleTaskThread?.start()
            Thread.sleep(100)
        }
        return handleTaskThread?.addMusicTask(task) ?: false
    }

    fun pause(): Boolean {
        val w = wrapper ?: return false
        if (w.playState == STATE_PAUSE) return true
        if (w.playState == STATE_IDLE) return false
        if (w.type == TYPE_PCM) audioTrack.pause() else mediaPlayer.pause()
        w.playState = STATE_PAUSE
        return true
    }

    fun resume(): Boolean {
        val w = wrapper ?: return false
        if (w.playState == STATE_PLAYING) return true
        if (w.playState == STATE_IDLE) return false
        if (w.type == TYPE_PCM) audioTrack.play() else mediaPlayer.start()
        w.playState = STATE_PLAYING
        return true
    }

    fun stop(all: Boolean = true) {
        if (all) {
            handleTaskThread?.stopThread()
            handleTaskThread = null
        }
        val w = wrapper ?: return
        if (w.playState == STATE_IDLE) return
        if (w.type == TYPE_PCM) stopPlayPcm() else stopPlayWav()
    }

    fun release() {
        stop()
        releaseThreadPool()
        audioTrack.release()
        mediaPlayer.release()
        instance = null
    }

    // ---- Internal ----

    private fun playPcmFile(pcmFilePath: String, callback: OnMusicStateCallback?) {
        stop(false)
        try {
            val pcmData = FileUtil.readDataByFilePath(pcmFilePath)
            val duration = ((pcmData.size.toDouble() / 2.0) * 1000.0 / SAMPLE_RATE).toInt()
            wrapper = PlayMusicWrapper(pcmFilePath, callback, TYPE_PCM)
            audioTrack.play()
            callbackStart(duration, pcmData.size)
            // Android 17 后台音频加固: 无效生命周期下 write 静默失败(不抛异常、无错误码),
            // 只表现为返回值 <= 0。不核对返回值会把"没出声"当成"播完了"。
            val written = audioTrack.write(pcmData, 0, pcmData.size)
            if (written <= 0) {
                // 一个字节都没写进去, 把 track 停掉, 避免留一个空缓冲的播放态占着输出流
                try {
                    if (audioTrack.playState == AudioTrack.PLAYSTATE_PLAYING) audioTrack.stop()
                } catch (_: Exception) {
                }
                callbackError(
                    ErrorCode.SUB_ERR_OP_FAILED,
                    "AudioTrack.write blocked. ret=$written, playState=${audioTrack.playState}, " +
                            "sdk=${Build.VERSION.SDK_INT}, size=${pcmData.size}"
                )
                return
            }
            if (written < pcmData.size) {
                JL_Log.w(
                    TAG, "playPcmFile",
                    "partial write. written=$written/${pcmData.size}, path=$pcmFilePath"
                )
            }
        } catch (e: Exception) {
            callbackError(ErrorCode.SUB_ERR_IO_EXCEPTION, "Exception: ${e.message}")
        }
    }

    private fun stopPlayPcm() {
        val w = wrapper ?: return
        if (w.type != TYPE_PCM) return
        try {
            if (audioTrack.playState == AudioTrack.PLAYSTATE_PLAYING) audioTrack.stop()
        } catch (_: Exception) {
        }
        callbackCompletion()
    }

    @Suppress("DEPRECATION")
    private fun playWavFile(
        filePath: String,
        isUseSpeaker: Boolean,
        callback: OnMusicStateCallback?
    ) {
        stop(false)
        try {
            wrapper = PlayMusicWrapper(filePath, callback, TYPE_WAV)
            mediaPlayer.reset()
            if (isUseSpeaker) {
                mediaPlayer.setAudioStreamType(AudioManager.STREAM_MUSIC)
                mediaPlayer.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .build()
                )
                // 直接指定输出设备为扬声器，避免被 A2DP 抢占路由
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    (GlassesApplication.application.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
                        ?.let { am ->
                            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                                ?.let { mediaPlayer.setPreferredDevice(it) }
                        }
                }
            } else {
                mediaPlayer.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )
            }
            mediaPlayer.setDataSource(filePath)
            mediaPlayer.prepare()
        } catch (e: Exception) {
            callbackError(ErrorCode.SUB_ERR_IO_EXCEPTION, "Exception: ${e.message}")
        }
    }

    private fun stopPlayWav() {
        val w = wrapper ?: return
        if (w.type != TYPE_WAV) return
        try {
            if (mediaPlayer.isPlaying) mediaPlayer.stop()
        } catch (_: Exception) {
        }
        callbackCompletion()
    }

    private fun callbackStart(duration: Int, dataSize: Int) {
        val w = wrapper ?: return
        w.duration = duration
        w.dataSize = dataSize
        w.playState = STATE_PLAYING
        w.callback?.onStart(w.filePath, duration)

        if (threadPool?.isShutdown != false) threadPool = Executors.newSingleThreadExecutor()
        val runnable = if (w.type == TYPE_PCM) checkPlaybackRunnable else calcProcessRunnable
        threadPool?.submit(runnable)
    }

    private fun callbackCompletion() {
        val w = wrapper ?: return
        val filePath = w.filePath
        val cb = w.callback
        wrapper = null
        releaseThreadPool()
        JL_Log.d(TAG, "callbackCompletion", "---> $filePath")
        cb?.onCompletion(filePath)
    }

    private fun callbackError(code: Int, message: String) {
        val w = wrapper ?: return
        val filePath = w.filePath
        val cb = w.callback
        wrapper = null
        releaseThreadPool()
        JL_Log.w(TAG, "callbackError", "---> $filePath, \ncode: $code, $message")
        cb?.onError(filePath, code, message)
    }

    private fun releaseThreadPool() {
        threadPool?.let {
            if (!it.isShutdown) it.shutdownNow()
        }
        threadPool = null
    }

    // ---- Inner Classes ----

    class PlayTask(
        val filePath: String,
        val isUseSpeaker: Boolean = false,
        /**
         * 播放状态回调 (onCompletion/onError 可用于清理临时文件)
         */
        val callback: OnMusicStateCallback? = null,
        /**
         * 是否抢占式播放: true 时清空待播队列并停止当前播放 (互斥独占), false 时按序排队
         */
        val preempt: Boolean = false
    ) {
        val isInvalid: Boolean get() = filePath.isEmpty()
        override fun toString(): String =
            "PlayTask{filePath='$filePath', isUseSpeaker=$isUseSpeaker, preempt=$preempt}"
    }

    private class PlayMusicWrapper(
        val filePath: String,
        val callback: OnMusicStateCallback?,
        val type: Int
    ) {
        var duration: Int = 0
        var dataSize: Int = 0
        var playState: Int = STATE_IDLE
    }

    private inner class HandleTaskThread : Thread() {
        private val taskQueue = LinkedBlockingQueue<PlayTask>()
        @Volatile
        var isRunning: Boolean = false
            private set
        private var isQueueEmpty = true
        private var isLocked = false
        private var isScoConnected = false
        private var originalVolume = 0
        private var originalRouting = 0
        private var result = Int.MIN_VALUE
        private var playTask: PlayTask? = null

        override fun run() {
            isRunning = true
            synchronized(taskQueue) {
                while (isRunning) {
                    playTask = null
                    isQueueEmpty = taskQueue.isEmpty()
                    if (isQueueEmpty) {
                        lock(); continue
                    }
                    val task = taskQueue.poll() ?: continue
                    if (task.isInvalid) continue
                    playFile(task)
                }
                isRunning = false
                taskQueue.clear()
                isQueueEmpty = true
            }
        }

        fun addMusicTask(task: PlayTask): Boolean {
            if (!isRunning || task.isInvalid) return false
            return try {
                if (task.preempt) {
                    // 抢占: 清空待播队列并放入队首, 再停止当前播放 (触发 unlock 让阻塞的 playFile 尽快返回)
                    synchronized(taskQueue) {
                        taskQueue.clear()
                        taskQueue.put(task)
                    }
                    this@AudioPlayer.stop(false)
                } else {
                    taskQueue.put(task)
                }
                if (isQueueEmpty && isLocked && playTask == null) {
                    isQueueEmpty = false; unlock()
                }
                true
            } catch (_: Exception) {
                false
            }
        }

        fun stopThread() {
            isRunning = false; unlock()
        }

        private fun lock() {
            synchronized(taskQueue) {
                if (isLocked) return
                try {
                    isLocked = true; (taskQueue as Object).wait()
                } catch (_: Exception) {
                }
                isLocked = false
            }
        }

        private fun unlock() {
            synchronized(taskQueue) {
                if (!isLocked) return
                try {
                    (taskQueue as Object).notifyAll()
                } catch (_: Exception) {
                }
            }
        }

        private fun playFile(task: PlayTask) {
            playTask = task
            val filePath = task.filePath
            val isPcmFile = filePath.endsWith(".pcm", ignoreCase = true)
            result = Int.MIN_VALUE
            val handler = object : OnMusicStateCallback {
                override fun onStart(url: String, duration: Int) {
                    task.callback?.onStart(url, duration)
                }

                override fun onProgress(url: String, position: Int) {
                    task.callback?.onProgress(url, position)
                }

                override fun onCompletion(url: String) {
                    task.callback?.onCompletion(url)
                    result = ErrorCode.ERR_NONE; unlock()
                }

                override fun onError(url: String, code: Int, message: String) {
                    task.callback?.onError(url, code, message)
                    result = code; unlock()
                }
            }
            val useSpeaker = task.isUseSpeaker
            JL_Log.d(TAG, "playFile", "isUseSpeaker: $useSpeaker, filePath: $filePath")
            if (useSpeaker) switchToSpeaker()
            if (isPcmFile) playPcmFile(filePath, handler) else playWavFile(
                filePath,
                useSpeaker,
                handler
            )
            if (result == Int.MIN_VALUE) lock()
            if (useSpeaker) resetAudioMode()
        }

        // ---- Speaker / Audio Routing ----

        @Suppress("DEPRECATION")
        private fun switchToSpeaker() {
            val am =
                GlassesApplication.application.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    ?: return
            try {
                originalVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                originalRouting = am.mode
                JL_Log.d(
                    TAG,
                    "switchToSpeaker",
                    "originalVolume=$originalVolume, originalRouting=$originalRouting"
                )

                if (isBluetoothHeadsetConnected(am)) {
                    isScoConnected = am.isBluetoothScoOn
                    JL_Log.d(TAG, "switchToSpeaker", "isScoConnected=$isScoConnected")
                    if (isScoConnected) {
                        am.stopBluetoothSco()
                        am.isBluetoothScoOn = false
                    }
                }
                // 旧接口在新版本上可能失效（且阻塞轮询会导致播放延迟），这里只做尽力而为；
                // 实际扬声器路由由 MediaPlayer/AudioTrack 的 setPreferredDevice 保证。
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                am.isSpeakerphoneOn = true

                val maxVolume = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val targetVolume = (maxVolume * 0.7).toInt()
                am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVolume, 0)
                // Android 17 起后台调用 setStreamVolume 会被静默忽略(不抛异常、无错误码),
                // 回读一次才能区分"设成了"和"被拦了"。
                val actualVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (actualVolume != targetVolume) {
                    JL_Log.w(
                        TAG, "switchToSpeaker",
                        "setStreamVolume ignored. want=$targetVolume, actual=$actualVolume " +
                                "(sdk=${Build.VERSION.SDK_INT}, 后台音频加固会静默拦截)"
                    )
                } else {
                    JL_Log.d(TAG, "switchToSpeaker", "volume=$targetVolume/$maxVolume")
                }

            } catch (_: Exception) {
            }
        }

        @Suppress("DEPRECATION")
        private fun resetAudioMode() {
            val am =
                GlassesApplication.application.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    ?: return
            try {
                am.isSpeakerphoneOn = false

                if (isBluetoothHeadsetConnected(am) && isScoConnected) {
                    isScoConnected = false
                    am.startBluetoothSco()
                    am.isBluetoothScoOn = true
                }
                am.setStreamVolume(AudioManager.STREAM_MUSIC, originalVolume, 0)
                am.mode = originalRouting
                // 同 switchToSpeaker: 后台被静默拦截时回读值对不上, 打日志便于定位
                val actualVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (actualVolume != originalVolume) {
                    JL_Log.w(
                        TAG, "resetAudioMode",
                        "restore volume ignored. want=$originalVolume, actual=$actualVolume, " +
                                "mode=$originalRouting"
                    )
                }
            } catch (_: Exception) {
            }
        }

        @Suppress("DEPRECATION")
        private fun isBluetoothHeadsetConnected(am: AudioManager): Boolean {
            if (!CommonUtil.checkHasConnectPermission(GlassesApplication.application)) return false
            return am.isBluetoothA2dpOn || am.isBluetoothScoOn
        }
    }
}
