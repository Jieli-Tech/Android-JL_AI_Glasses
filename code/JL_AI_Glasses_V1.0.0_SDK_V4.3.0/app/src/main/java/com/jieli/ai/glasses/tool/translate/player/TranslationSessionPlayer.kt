package com.jieli.ai.glasses.tool.translate.player

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import com.jieli.ai.glasses.data.local.repository.TranslationRepository
import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.ai.glasses.data.model.translation.TranslationSessionRecord
import com.jieli.ai.glasses.tool.ai.doubao.tts.LazySourceTtsSynthesizer
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import java.io.File
import java.util.Collections
import kotlin.math.roundToInt

/**
 * TranslationSessionPlayer
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译记录播放器 — 顺序播放会话中的 WAV 音频记录
 */
class TranslationSessionPlayer private constructor() {

    companion object {
        private const val TAG = "TranslationSessionPlayer"
        private const val INTERVAL = 500L
        private const val MSG_CALC_PROGRESS = 0x6549

        @Volatile
        private var instance: TranslationSessionPlayer? = null

        fun getInstance(): TranslationSessionPlayer {
            // released 之后不能复用旧实例: 记录页退出与重新进入可能交错, 拿回已释放的播放器
            // 会让 MediaPlayer 的调用全部抛 IllegalStateException
            val cache = instance
            if (cache != null && !cache.released) return cache
            return synchronized(this) {
                val current = instance
                if (current != null && !current.released) current
                else TranslationSessionPlayer().also { instance = it }
            }
        }
    }

    private val mediaPlayer: MediaPlayer = MediaPlayer().apply {
        setAudioAttributes(
            AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .build()
        )
        setOnCompletionListener {
            JL_Log.d(TAG, "OnCompletion", "play finish.")
            handleMusicStop()
            playNextRecord(ErrorCode.ERR_NONE)
        }
        setOnErrorListener { _, what, extra ->
            JL_Log.w(TAG, "OnError", "what: $what, extra: $extra")
            handlePlayerError(index, ErrorCode.SUB_ERR_IO_EXCEPTION)
            true
        }
        setOnPreparedListener { mp ->
            mp.start()
            state = AudioPlayer.STATE_PLAYING
            val cb = callback
            if (cb != null) {
                val record = getCurrentRecord()
                if (record != null) {
                    cb.onTranslationRecord(index, record)
                }
                cb.onStateChange(AudioPlayer.STATE_PLAYING)
            }
            if (seekProgress > 0) {
                mp.seekTo(seekProgress)
                seekProgress = 0
            }
            handler.removeMessages(MSG_CALC_PROGRESS)
            handler.sendEmptyMessage(MSG_CALC_PROGRESS)
        }
    }

    /**
     * 翻译会议记录
     */
    private var sessionRecord: TranslationSessionRecord? = null

    /**
     * 播放器状态回调
     */
    private var callback: OnPlayerStateCallback? = null

    /**
     * 播放状态
     */
    private var state: Int = AudioPlayer.STATE_IDLE

    /**
     * 翻译记录播放索引
     */
    private var index: Int = 0

    /**
     * 播放类型
     */
    private var playType: Int = TranslationSessionRecord.TYPE_DEST_TEXT

    /**
     * 偏移进度
     */
    private var seekProgress: Int = 0

    /**
     * 是否已释放
     */
    @Volatile
    private var released = false

    /**
     * 正在等待原文懒合成的播放位置, 避免自动播放与用户点击重复提交导致递归播放
     */
    private val pendingPlayPositions: MutableSet<Int> =
        Collections.synchronizedSet(HashSet())

    private val handler = Handler(Looper.getMainLooper()) { msg ->
        if (msg.what == MSG_CALC_PROGRESS) handlePlayerProgress()
        true
    }

    fun setOnPlayerStateCallback(callback: OnPlayerStateCallback?) {
        this.callback = callback
    }

    fun updateTranslationSessionRecord(sessionId: Int) {
        TranslationRepository.getInstance().querySessionRecord(sessionId) { record ->
            // 查询在仓储线程完成, 统一切回主线程再改状态: 播放/释放都在主线程, sessionRecord
            // 与 callback 就不存在跨线程可见性问题; 页面退出后 handler 已清空, 迟到的结果直接丢弃
            handler.post {
                if (!released) updateTranslationSessionRecord(record)
            }
        }
    }

    /**
     * 更新会话记录 (主线程调用)
     *
     * 记录状态与播放回调都按主线程口径维护, 不要在其它线程直接调。
     */
    fun updateTranslationSessionRecord(record: TranslationSessionRecord?) {
        sessionRecord = record
        if (record != null) {
            callback?.onSessionRecordChange(record)
        }
    }

    fun getSessionRecord(): TranslationSessionRecord? = sessionRecord
    fun getCurrentRecord(): TranslationRecord? = getTranslationRecord(index)

    // 先读状态再碰 MediaPlayer: 记录页退出后懒合成回调仍可能访问本播放器, 而 MediaPlayer
    // 释放后再调 isPlaying 会抛 IllegalStateException (裸在主线程回调里就是闪退)
    val isPlaying: Boolean get() = state == AudioPlayer.STATE_PLAYING && isMediaPlayerPlaying()
    val isPaused: Boolean get() = state == AudioPlayer.STATE_PAUSE && !isMediaPlayerPlaying()
    val currentPosition: Int get() = index

    fun autoPlay(type: Int): Boolean {
        if (sessionRecord == null) return false
        callback?.onStart()
        val ret = play(type, 0)
        if (!ret) stop()
        return ret
    }

    fun play(type: Int, position: Int): Boolean {
        if (released) return false
        val record = getTranslationRecord(position) ?: return false
        try {
            val wavFilePath = if (type == TranslationSessionRecord.TYPE_SRC_TEXT)
                record.srcFilePath else record.destFilePath
            JL_Log.d(TAG, "play", "type: $type, position: $position, wavFilePath: $wavFilePath")
            if (!File(wavFilePath).exists()) {
                // 原文 WAV 已改为打开记录页时懒合成: 文件还没生成好就先合成, 完成后自动开始播放
                if (type == TranslationSessionRecord.TYPE_SRC_TEXT && record.srcText.isNotEmpty()) {
                    return playSourceLazily(type, position, record, null)
                }
                handlePlayerError(position, ErrorCode.SUB_ERR_NOT_FOUND_DATA)
                return false
            }
            playType = type
            index = position
            stop(false)
            seekProgress = 0
            // 切歌前先撤掉旧的进度消息: prepare 失败时不会回调 onPrepared, 消息会落到非法状态的播放器上
            handler.removeMessages(MSG_CALC_PROGRESS)
            mediaPlayer.reset()
            mediaPlayer.setDataSource(wavFilePath)
            mediaPlayer.prepare()
            return true
        } catch (e: Exception) {
            JL_Log.w(TAG, "play", "Exception: ${e.message}")
            handlePlayerError(position, ErrorCode.SUB_ERR_IO_EXCEPTION)
        }
        return false
    }

    fun playByProgress(type: Int, progress: Int): Boolean {
        if (released) return false
        // 记录可能被 updateTranslationSessionRecord 从其它线程换掉, 这里抓成局部量再算,
        // 避免中途变成 null 时 !!
        val session = sessionRecord ?: return false
        val record = session.findRecordByDuration(type, progress) ?: return false
        val position = session.findPosition(record)
        try {
            val wavFilePath = if (type == TranslationSessionRecord.TYPE_SRC_TEXT)
                record.srcFilePath else record.destFilePath
            JL_Log.d(
                TAG,
                "playByProgress",
                "type: $type, position: $position, wavFilePath: $wavFilePath"
            )
            if (!File(wavFilePath).exists()) {
                // 原文 WAV 已改为打开记录页时懒合成: 文件还没生成好就先合成, 完成后从原进度续播
                if (type == TranslationSessionRecord.TYPE_SRC_TEXT && record.srcText.isNotEmpty()) {
                    return playSourceLazily(type, position, record, progress)
                }
                handlePlayerError(position, ErrorCode.SUB_ERR_NOT_FOUND_DATA)
                return false
            }
            playType = type
            index = position
            stop(false)
            seekProgress = progress - session.getStartTimeByRecord(type, record)
            // 切歌前先撤掉旧的进度消息: prepare 失败时不会回调 onPrepared, 消息会落到非法状态的播放器上
            handler.removeMessages(MSG_CALC_PROGRESS)
            mediaPlayer.reset()
            mediaPlayer.setDataSource(wavFilePath)
            mediaPlayer.prepare()
            return true
        } catch (e: Exception) {
            JL_Log.w(TAG, "playByProgress", "Exception: ${e.message}")
            handlePlayerError(position, ErrorCode.SUB_ERR_IO_EXCEPTION)
        }
        return false
    }

    fun pause(): Boolean {
        val record = getCurrentRecord() ?: return false
        if (isPaused) return true
        if (!isPlaying) return false
        return try {
            mediaPlayer.pause()
            state = AudioPlayer.STATE_PAUSE
            callback?.onStateChange(AudioPlayer.STATE_PAUSE)
            handler.removeMessages(MSG_CALC_PROGRESS)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun resume(): Boolean {
        val record = getCurrentRecord() ?: return false
        if (isPlaying) return true
        if (!isPaused) return false
        return try {
            mediaPlayer.start()
            state = AudioPlayer.STATE_PLAYING
            callback?.onStateChange(AudioPlayer.STATE_PLAYING)
            handler.removeMessages(MSG_CALC_PROGRESS)
            handler.sendEmptyMessage(MSG_CALC_PROGRESS)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun stop(all: Boolean = true): Boolean {
        if (released) return false
        val record = getCurrentRecord() ?: return false
        return try {
            if (all) {
                index = sessionRecord?.recordSize ?: 0
                JL_Log.w(TAG, "stop", "Stop all music. index: $index")
            }
            if (isMediaPlayerPlaying() || state == AudioPlayer.STATE_PAUSE) {
                mediaPlayer.stop()
            }
            handleMusicStop()
            true
        } catch (e: Exception) {
            // stop 失败时 MediaPlayer 状态不可知, 状态也要回到空闲, 否则界面会卡在播放/暂停态
            JL_Log.w(TAG, "stop", "Exception: ${e.message}")
            handleMusicStop()
            false
        }
    }

    fun release() {
        if (released) return
        // 先停再置位: stop() 自身以 released 作为入口判断, 反过来会把停止流程整段跳过
        stop()
        released = true
        callback = null
        handler.removeCallbacksAndMessages(null)
        mediaPlayer.release()
        // 只清空自己持有的单例: 释放期间记录页可能已经重建了新实例, 无条件置空会把它丢掉
        if (instance === this) {
            instance = null
        }
    }

    /**
     * 按回调所有权释放播放器
     *
     * 记录页快速切换时, 新页面会先接管同一个实例再销毁旧页面 (旧 Activity 的 onDestroy
     * 晚于新 Activity 的 onCreate), 旧页面若无条件 release 会清掉新页面刚注册的回调、并把
     * 播放器置为已释放, 新页面的查询结果被 released 判定丢弃 —— 表现为记录详情页白屏。
     * 谁最后接管回调谁负责释放, 回调已为空说明没人持有, 直接释放。
     *
     * @param owner 调用方注册的回调
     */
    fun release(owner: OnPlayerStateCallback?) {
        if (callback != null && callback !== owner) return
        release()
    }

    // ---- Internal ----

    /**
     * MediaPlayer 播放状态
     *
     * MediaPlayer 释放后再调用 isPlaying 会抛 IllegalStateException (兄弟项目 2026-11-13 的
     * 闪退栈就是这么来的), 这里统一兜底, 不能直接裸调。
     */
    private fun isMediaPlayerPlaying(): Boolean {
        if (released) return false
        return try {
            mediaPlayer.isPlaying
        } catch (e: Exception) {
            JL_Log.w(TAG, "isMediaPlayerPlaying", "Exception: ${e.message}")
            false
        }
    }

    private fun getTranslationRecord(idx: Int): TranslationRecord? {
        return sessionRecord?.getItem(idx)
    }

    /**
     * 原文 WAV 缺失时先懒合成, 完成后再重试本次播放
     *
     * 同一位置的自动播放/用户点击可能同时触发, 用 position 去重, 避免重复注册回调;
     * 重复请求也返回 true, 因为这一次播放已被接管, 不能回落到「播放失败」。
     *
     * @param progress 不为 null 时按该进度续播 (进度条拖动入口)
     * @return true 表示已接管本次播放
     */
    private fun playSourceLazily(
        type: Int,
        position: Int,
        record: TranslationRecord,
        progress: Int?
    ): Boolean {
        if (!pendingPlayPositions.add(position)) return true
        JL_Log.d(TAG, "playSourceLazily", "source wav missing, synthesize lazily. position: $position")
        LazySourceTtsSynthesizer.getInstance().synthesize(record) { success, _ ->
            pendingPlayPositions.remove(position)
            if (!success) {
                handlePlayerError(position, ErrorCode.SUB_ERR_NOT_FOUND_DATA)
                return@synthesize
            }
            if (progress == null) play(type, position) else playByProgress(type, progress)
        }
        return true
    }

    private fun playNextRecord(result: Int) {
        val session = sessionRecord ?: return
        JL_Log.d(TAG, "playNextRecord", "result: $result")
        val cb = callback
        if (index >= (session.recordSize - 1)) {
            index = 0
            handler.removeMessages(MSG_CALC_PROGRESS)
            cb?.onStop(result)
            return
        }
        val next = index + 1
        if (!play(playType, next)) {
            handlePlayerError(next, ErrorCode.SUB_ERR_OP_FAILED)
        }
    }

    private fun handleMusicStop() {
        state = AudioPlayer.STATE_IDLE
        callback?.onStateChange(AudioPlayer.STATE_IDLE)
    }

    private fun handlePlayerError(position: Int, code: Int) {
        // 出错后 MediaPlayer 进入 Error 状态, 之前投递的进度消息必须停掉, 否则它会去读
        // currentPosition/duration 并抛 IllegalStateException
        handler.removeMessages(MSG_CALC_PROGRESS)
        val cb = callback
        JL_Log.w(
            TAG, "handlePlayerError",
            "position: $position, code: ${CommonUtil.formatInt(code)}"
        )
        cb?.onError(position, playType, code, ErrorCode.code2Msg(code))
        cb?.onStateChange(AudioPlayer.STATE_IDLE)
        if (code != ErrorCode.ERR_NONE) {
            index = position
        }
        // 播放失败直接停下, 不再自动尝试下一条: 文件缺失/解码失败往往是连续性的,
        // 继续 playNextRecord 会一路递归到列表末尾, 还会把整段失败都当成用户可感知的逐个报错。
    }

    private fun handlePlayerProgress() {
        if (released) return
        val session = sessionRecord ?: return
        // MediaPlayer 处于 Idle/Error 状态时 currentPosition/duration 会抛 IllegalStateException,
        // 而进度消息与 stop/reset 之间没有额外同步, 这里统一兜住
        val progress: Int
        val duration: Int
        try {
            progress = mediaPlayer.currentPosition
            duration = mediaPlayer.duration
        } catch (e: Exception) {
            JL_Log.w(TAG, "handlePlayerProgress", "Exception: ${e.message}")
            return
        }
        if (progress >= duration) {
            JL_Log.d(TAG, "handlePlayerProgress", "Play finish.")
            return
        }
        val record = getCurrentRecord() ?: return
        val cb = callback ?: return
        val startTime = session.getStartTimeByRecord(playType, record)
        val readProgress = startTime * 1000 + progress
        val value = (readProgress / 1000f).roundToInt()
        JL_Log.d(
            TAG, "handlePlayerProgress",
            "position: $index, startTime: $startTime, progress: $progress, readProgress: $readProgress, value: $value"
        )
        cb.onProgress(value)
        if (isMediaPlayerPlaying()) {
            handler.removeMessages(MSG_CALC_PROGRESS)
            handler.sendEmptyMessageDelayed(MSG_CALC_PROGRESS, INTERVAL)
        }
    }
}
