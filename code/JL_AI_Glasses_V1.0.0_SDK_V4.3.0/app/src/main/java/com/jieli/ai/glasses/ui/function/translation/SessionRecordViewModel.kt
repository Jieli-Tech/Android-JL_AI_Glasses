package com.jieli.ai.glasses.ui.function.translation

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.ai.glasses.data.model.translation.TranslationSessionRecord
import com.jieli.ai.glasses.tool.ai.doubao.tts.LazySourceTtsSynthesizer
import com.jieli.ai.glasses.tool.translate.player.AudioPlayer
import com.jieli.ai.glasses.tool.translate.player.OnPlayerStateCallback
import com.jieli.ai.glasses.tool.translate.player.TranslationSessionPlayer
import com.jieli.ai.glasses.ui.base.BaseViewModel
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.util.WavUtil
import com.jieli.bluetooth.constant.ErrorCode

/**
 * SessionRecordViewModel
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 会议记录逻辑实现
 * @since 2026/8/18
 */
class SessionRecordViewModel(
    /** 会议ID */
    val sessionId: Int
) : BaseViewModel() {

    /** 会议记录回调 */
    private val _sessionRecordMLD = MutableLiveData<TranslationSessionRecord>()
    val sessionRecordMLD: LiveData<TranslationSessionRecord> = _sessionRecordMLD

    /** 播放器状态回调 */
    private val _playerStateMLD = MutableLiveData<Int>()
    val playerStateMLD: LiveData<Int> = _playerStateMLD

    /** 记录播放状态 */
    private val _sessionStateMLD = MutableLiveData<StateResult<Int>>()
    val sessionStateMLD: LiveData<StateResult<Int>> = _sessionStateMLD

    /** 记录切换回调 */
    private val _recordStateMLD = MutableLiveData<OpResult<TranslationRecord>>()
    val recordStateMLD: LiveData<OpResult<TranslationRecord>> = _recordStateMLD

    /** 是否已发起原文 TTS 懒合成 (播放器刷新记录时不再重复遍历) */
    private var sourceTtsRequested = false

    /** 是否已释放 (页面退出后懒合成回调仍可能到达) */
    @Volatile
    private var released = false

    private val onPlayerStateCb = object : OnPlayerStateCallback {
        override fun onSessionRecordChange(record: TranslationSessionRecord) {
            val firstLoad = !sourceTtsRequested
            if (firstLoad) sourceTtsRequested = true
            _sessionRecordMLD.postValue(record)
            // 打开记录页时懒合成缺失的原文 WAV, 不阻塞译文/已有原文的播放
            if (firstLoad) lazySynthesizeSourceWav(record)
        }

        override fun onStart() {
            _sessionStateMLD.postValue(
                StateResult(
                    BluetoothViewModel.OP_PLAY_AUDIO,
                    StateResult.STATE_IDLE,
                    ErrorCode.ERR_NONE
                )
            )
        }

        override fun onStateChange(state: Int) {
            if (state != AudioPlayer.STATE_IDLE) {
                postPlayerState(state)
            }
        }

        override fun onProgress(progress: Int) {
            _sessionStateMLD.value = StateResult<Int>(
                BluetoothViewModel.OP_PLAY_AUDIO,
                StateResult.STATE_WORKING,
                ErrorCode.ERR_NONE
            ).apply {
                this.progress = progress.toFloat()
            }
        }

        override fun onTranslationRecord(
            index: Int,
            record: TranslationRecord
        ) {
            _recordStateMLD.postValue(OpResult(index, ErrorCode.ERR_NONE, data = record))
        }

        override fun onError(
            index: Int,
            type: Int,
            code: Int,
            message: String
        ) {
            postPlayerState(AudioPlayer.STATE_IDLE)
            _recordStateMLD.postValue(OpResult(index, code, message))
        }

        override fun onStop(result: Int) {
            postPlayerState(AudioPlayer.STATE_IDLE)
            _sessionStateMLD.value =
                StateResult(BluetoothViewModel.OP_PLAY_AUDIO, StateResult.STATE_STOP, result)
        }
    }

    private val sessionPlayer = TranslationSessionPlayer.getInstance().apply {
        setOnPlayerStateCallback(onPlayerStateCb)
        // 复用到的实例可能还在播上一条记录页的音频: 必须先停掉, 否则旧音频会继续播放并把
        // 进度/选中记录回调到本页, 本页首次渲染也会被 isPlayerActive() 挡住(内容不刷新)
        stop(false)
        updateTranslationSessionRecord(sessionId)
    }


    override fun destroy() {
        released = true
        // 只能释放仍由自己持有回调的实例: 快速返回再点另一条记录时, 新页面会先接管同一个
        // 播放器, 旧页面 Activity 晚一步才销毁; 这里无条件清回调和释放会让新页面收不到任何
        // 数据(白屏)。判据与反例见 TranslationSessionPlayer.release(owner)
        sessionPlayer.release(onPlayerStateCb)
        super.destroy()
    }

    val isPlaying: Boolean get() = sessionPlayer.isPlaying

    val isPaused: Boolean get() = sessionPlayer.isPaused

    val currentPosition: Int get() = sessionPlayer.currentPosition
    val sessionRecord: TranslationSessionRecord?
        get() = _sessionRecordMLD.value ?: sessionPlayer.getSessionRecord()


    fun getRecordByPosition(position: Int): TranslationRecord? {
        val sessionRecord = this.sessionRecord ?: return null
        return sessionRecord.getItem(position)
    }

    fun play(type: Int): Boolean = sessionPlayer.autoPlay(type)

    fun playByPosition(type: Int, position: Int): Boolean =
        sessionPlayer.play(type, position)

    fun playByProgress(type: Int, progress: Int): Boolean =
        sessionPlayer.playByProgress(type, progress)

    fun pause(): Boolean = sessionPlayer.pause()

    fun resume(): Boolean = sessionPlayer.resume()

    /**
     * 懒合成记录中缺失的原文 WAV
     *
     * 翻译时不再同步合成原文音频 (见 LazySourceTtsSynthesizer), 打开记录页后按需逐条生成;
     * 生成完成后刷新播放器数据 (时长/文件路径)。
     */
    private fun lazySynthesizeSourceWav(record: TranslationSessionRecord) {
        val synthesizer = LazySourceTtsSynthesizer.getInstance()
        synthesizer.resetFailedRecords()
        for (item in record.records) {
            if (item.srcFilePath.isEmpty() && item.srcText.isNotEmpty()) {
                synthesizer.synthesize(item) { success, filePath ->
                    if (released || !success) return@synthesize
                    // 合成器更新的是首次发起合成时传入的记录对象; 退出再进入记录页后本页拿到的是
                    // 新查询的对象, 必须用回调返回的路径补齐, 否则时长/路径不会更新(表现为合成没继续)
                    if (!filePath.isNullOrEmpty() && item.srcFilePath.isEmpty()) {
                        item.srcFilePath = filePath
                        item.srcFileDuration = WavUtil.getWavDuration(filePath)
                    }
                    // 合成完成后记录时长有变化, 必须刷新界面总时长, 否则播放进度会超过结束时长;
                    // 播放/暂停中由记录页只更新时长, 不重置进度和列表
                    _sessionRecordMLD.postValue(record)
                }
            }
        }
    }

    private fun postPlayerState(state: Int) {
        val cacheState = _playerStateMLD.getValue()
        if (cacheState == null || cacheState != state) {
            _playerStateMLD.postValue(state)
        }
    }

    @Suppress("UNCHECKED_CAST")
    class Factory(private val sessionId: Int) :
        ViewModelProvider.Factory {

        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SessionRecordViewModel(sessionId) as T
        }
    }
}
