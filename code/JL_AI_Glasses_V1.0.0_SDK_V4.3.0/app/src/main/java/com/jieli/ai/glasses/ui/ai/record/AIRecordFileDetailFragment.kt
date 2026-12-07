package com.jieli.ai.glasses.ui.ai.record

import android.content.ClipData
import android.content.Intent
import android.graphics.Color
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupWindow
import android.widget.SeekBar
import androidx.core.os.BundleCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.FragmentAiRecordFileDetailBinding
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIAuthGate
import com.jieli.ai.glasses.tool.ai.doubao.recognition.model.TranscribeAudioParam
import com.jieli.ai.glasses.tool.record.AIRecordManager
import com.jieli.ai.glasses.tool.record.bean.RecordInfo
import com.jieli.ai.glasses.tool.record.manager.RecordFileManager
import com.jieli.ai.glasses.tool.record.uitl.AudioDecoder
import com.jieli.ai.glasses.tool.record.uitl.SubtitleUtil
import com.jieli.ai.glasses.ui.ai.adapter.AIRecordTranscriptAdapter
import com.jieli.ai.glasses.ui.ai.record.AIRecordViewModel.TranscribeResult
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.widget.dialog.transcription.AIRecordTranscriptionDialog
import com.jieli.ai.glasses.ui.widget.dialog.ExportFileDialog
import com.jieli.ai.glasses.ui.widget.dialog.ExportFileDialog.ExportType
import com.jieli.ai.glasses.ui.widget.dialog.InputTextDialog
import com.jieli.ai.glasses.ui.widget.dialog.InputTextDialog.Companion.TruncateMode
import com.jieli.ai.glasses.ui.widget.dialog.TipsDialog
import com.jieli.ai.glasses.ui.widget.dialog.TipsDialog2
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.bluetooth.utils.JL_Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import androidx.core.graphics.drawable.toDrawable
import com.jieli.ai.glasses.util.getView
import java.util.Locale

/**
 * AI录音文件详情页
 *
 * @author zhanghuanming
 * @create 2026/8/6
 * @note 展示录音文件信息、波形图和播放控制
 */
class AIRecordFileDetailFragment : BaseFragment() {

    companion object {
        /** 入参 key，跳转方（[AIRecordFragment]）与本页共用同一个常量，别再各写一遍字面量 */
        const val ARG_RECORD_INFO = "record_info"
        private const val PROGRESS_UPDATE_INTERVAL = 100L
    }

    private lateinit var binding: FragmentAiRecordFileDetailBinding
    private var isPlaying = false
    private var isFirstPlay = true
    private val transcriptAdapter: AIRecordTranscriptAdapter by lazy { AIRecordTranscriptAdapter() }
    private lateinit var viewModel: AIRecordDetailViewModel
    private var recordInfo: RecordInfo? = null

    // ── 播放器 ──
    private var mediaPlayer: MediaPlayer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val progressRunnable = object : Runnable {
        override fun run() {
            updatePlaybackProgress()
            mainHandler.postDelayed(this, PROGRESS_UPDATE_INTERVAL)
        }
    }

    // ── 波形数据缓存 ──
    private var cachedAmplitudes: List<Float>? = null
    private var audioDecoder: AudioDecoder? = null
    private var decodeJob: Job? = null
    private var isDecoding = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentAiRecordFileDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[AIRecordDetailViewModel::class.java]
        initUI()
        initObservers()
        loadFileInfo()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        audioDecoder?.cancel()
        decodeJob?.cancel()
        audioDecoder = null
        decodeJob = null
        isDecoding = false
        releasePlayer()
    }

    private fun initObservers() {
        viewModel.subtitleListMLD.observe(viewLifecycleOwner) { items ->
            transcriptAdapter.submitList(items)
        }
        viewModel.currentSubtitleIndexMLD.observe(viewLifecycleOwner) { index ->
            transcriptAdapter.setPlayIndex(index)
        }
    }

    private fun initUI() {
        binding.btnBack.setOnClickListener { finish() }

        // 波形进度回调 → 同步 SeekBar
        binding.waveformView.onProgressChanged = { pct ->
            val newPos = (pct * binding.sbProgress.max).toInt()
            binding.sbProgress.progress = newPos
            updateTimeLabel()
            seekToPosition(newPos)
            // 拖动波形时同步字幕定位
            viewModel.syncToPosition(newPos.toLong())
            JL_Log.d(TAG, "onProgressChanged", "pct=$pct")
        }

        // 转写列表
        binding.rvTranscript.layoutManager = LinearLayoutManager(requireContext())
        binding.rvTranscript.adapter = transcriptAdapter

        // 更多按钮
        binding.btnMore.setOnClickListener { view ->
            showMorePopupWindow(view)
        }

        // 转文字按钮
        binding.llTranslate.setOnClickListener {
            if (recordInfo?.hasTranscription == true) {
                showReTranscriptDialog()
            } else {
                showAIRecordTranscriptionDialog()
            }
        }

        // 播放/暂停
        binding.btnPlayPause.setOnClickListener {
            togglePlayPause()
        }

        // 后退15s
        binding.btnRewind.setOnClickListener {
            val skip = 15000
            val newPos = (binding.sbProgress.progress - skip).coerceAtLeast(0)
            binding.sbProgress.progress = newPos
            seekToPosition(newPos)
            if (!isPlaying) {
                val max = binding.sbProgress.max
                val pct = if (max > 0) newPos.toFloat() / max else 0f
                binding.waveformView.setProgress(pct, fromPlayback = false)
            }
            updateTimeLabel()
        }

        // 前进15s
        binding.btnForward.setOnClickListener {
            val skip = 15000
            val newPos = (binding.sbProgress.progress + skip).coerceAtMost(binding.sbProgress.max)
            binding.sbProgress.progress = newPos
            seekToPosition(newPos)
            if (!isPlaying) {
                val max = binding.sbProgress.max
                val pct = if (max > 0) newPos.toFloat() / max else 0f
                binding.waveformView.setProgress(pct, fromPlayback = false)
            }
            updateTimeLabel()
        }

        // 进度条
        binding.sbProgress.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    updateTimeLabel()
                    seekToPosition(progress)
                    // 用户拖动时同步字幕定位
                    viewModel.syncToPosition(progress.toLong())
                    // 用户拖动时同步波形，使用 scrollToPositionWithOffset（像素级准确）
                    val max = binding.sbProgress.max
                    val pct = if (max > 0) progress.toFloat() / max else 0f
                    binding.waveformView.setProgress(pct, fromPlayback = false)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                stopProgressUpdates()
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if (isPlaying) startProgressUpdates()
            }
        })
    }

    private fun loadFileInfo() {
        // 用 BundleCompat 而不是已废弃的 Bundle.getParcelable(key)：后者在 API 33+ 会走
        // 类型擦除的老分支，取错类型时静默返回 null（表现为整页空白）
        val args = arguments ?: return
        recordInfo = BundleCompat.getParcelable(args, ARG_RECORD_INFO, RecordInfo::class.java)
            ?: return

        binding.tvFileName.text = recordInfo!!.displayName
        binding.tvFileDate.text = recordInfo!!.dateFormatted

        val duration = recordInfo!!.duration
        binding.sbProgress.max = ((duration / 100) * 100).toInt()
        binding.tvTotalTime.text = recordInfo!!.durationFormatted
        updateTimeLabel()

        // 初始化播放器
        initPlayer()

        if (recordInfo!!.hasTranscription) {
            showTranscriptView()
        } else {
            showWaveformView()
        }
    }

    /**
     * 切到波形视图
     *
     * **不能只改可见性**：走字幕分支进页面的记录（hasTranscription=true）从没初始化过波形 ——
     * 没设总时长、没提振幅，只把 visibility 打开就是一张空图（时间轴也不对）。所以「从字幕切回波形」
     * （重转后没识别到说话人）同样必须走这里。
     */
    private fun showWaveformView() {
        binding.waveformView.visibility = View.VISIBLE
        binding.rvTranscript.visibility = View.GONE
        binding.waveformView.setTotalDuration(recordInfo?.duration ?: 0L)
        loadAudioTrack()
    }

    /**
     * 切到字幕视图
     */
    private fun showTranscriptView() {
        binding.waveformView.visibility = View.GONE
        binding.rvTranscript.visibility = View.VISIBLE
        viewModel.loadSubtitleFile(recordInfo?.subtitleFile)
    }

    // ═══════════════════════════════════════
    // 播放器
    // ═══════════════════════════════════════

    /**
     * 初始化 MediaPlayer
     */
    private fun initPlayer() {
        val audioFile = recordInfo?.audioFile
        if (audioFile == null || !audioFile.exists()) {
            JL_Log.w(TAG, "initPlayer", "音频文件不存在，无法初始化播放器")
            return
        }

        releasePlayer()

        mediaPlayer = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )

            setOnPreparedListener { mp ->
                JL_Log.d(TAG, "onPrepared", "播放器就绪, duration=${mp.duration}")
                // 就绪后归零一次。这里**不能**用「start + pause」预热：start() 会让音频流真的起播
                // （默认路由时还会把系统的 A2DP 播放状态顶起来），用户听到的就是「一进详情页自己出声」。
                // 「进度停在末尾时首次播放立刻 complete」由 [togglePlayPause] 的归零分支兜着。
                if (isFirstPlay) {
                    isFirstPlay = false
                    try {
                        mp.seekTo(0)
                    } catch (e: IllegalStateException) {
                        JL_Log.w(TAG, "onPrepared", "seek to 0 failed: ${e.message}")
                    }
                }
            }

            setOnCompletionListener {
                JL_Log.d(TAG, "onCompletion", "播放完成")
                this@AIRecordFileDetailFragment.isPlaying = false
                updatePlayPauseIcon()
                stopProgressUpdates()
                binding.sbProgress.progress = binding.sbProgress.max
                updateTimeLabel()
                binding.waveformView.setProgress(1f)
            }

            setOnErrorListener { _, what, extra ->
                JL_Log.e(TAG, "onError", "播放器错误: what=$what, extra=$extra")
                this@AIRecordFileDetailFragment.isPlaying = false
                updatePlayPauseIcon()
                stopProgressUpdates()
                true
            }

            try {
                setDataSource(audioFile.absolutePath)
                prepareAsync()
            } catch (e: Exception) {
                JL_Log.e(TAG, "initPlayer", "播放器初始化失败: ${e.message}")
            }
        }
    }

    /**
     * 播放/暂停切换
     */
    private fun togglePlayPause() {
        val mp = mediaPlayer ?: return
        if (isPlaying) {
            mp.pause()
            isPlaying = false
            stopProgressUpdates()
        } else {
            // 如果进度在末尾，从头开始播放
            if (binding.sbProgress.progress >= binding.sbProgress.max) {
                // 到达末尾时重置
                resetPlayback(mp)
                mp.start()
            } else {
                mp.start()
            }
            isPlaying = true
            startProgressUpdates()
        }
        updatePlayPauseIcon()
    }


    private fun resetPlayback(mp: MediaPlayer) {
        mp.seekTo(0)
        binding.sbProgress.progress = 0
        updateTimeLabel()
        binding.waveformView.setProgress(0f)
    }

    /**
     * 跳转到指定进度（毫秒）
     */
    private fun seekToPosition(progressMs: Int) {
        val mp = mediaPlayer ?: return
        try {
            if (mp.duration > 0) {
                mp.seekTo(progressMs.coerceIn(0, mp.duration))
            }
        } catch (e: Exception) {
            JL_Log.e(TAG, "seekToPosition", "Seek 失败: ${e.message}")
        }
    }

    /**
     * 定时更新播放进度（SeekBar + 波形 + 时间标签 + 字幕定位）
     */
    private fun updatePlaybackProgress() {
        val mp = mediaPlayer ?: return
        try {
            if (mp.isPlaying) {
                val pos = mp.currentPosition
                binding.sbProgress.progress = pos
                updateTimeLabel()
                val max = binding.sbProgress.max
                val pct = if (max > 0) pos.toFloat() / max else 0f
                binding.waveformView.setProgress(pct, fromPlayback = true)
                viewModel.syncToPosition(pos.toLong())
            }
        } catch (e: Exception) {
            JL_Log.e(TAG, "updatePlaybackProgress", "更新进度失败: ${e.message}")
        }
    }

    private fun startProgressUpdates() {
        mainHandler.removeCallbacks(progressRunnable)
        mainHandler.post(progressRunnable)
    }

    private fun stopProgressUpdates() {
        mainHandler.removeCallbacks(progressRunnable)
    }

    /**
     * 释放 MediaPlayer 资源
     */
    private fun releasePlayer() {
        stopProgressUpdates()
        mediaPlayer?.apply {
            if (isPlaying) stop()
            release()
        }
        mediaPlayer = null
        isPlaying = false
    }

    // ═══════════════════════════════════════
    // 音轨加载（渐进式波形渲染）
    // ═══════════════════════════════════════

    /**
     * 加载音轨，先显示默认波形，再用 AudioDecoder 渐进渲染
     */
    private fun loadAudioTrack() {
        val audioFile = recordInfo?.audioFile
        if (audioFile == null || !audioFile.exists()) {
            JL_Log.w(TAG, "loadAudioTrack", "音频文件不存在")
            return
        }

        cachedAmplitudes?.let {
            binding.waveformView.setAmplitudes(it)
            return
        }

        // 防止重复解码
        if (isDecoding) {
            JL_Log.d(TAG, "loadAudioTrack", "解码进行中，跳过重复加载")
            return
        }

        // ── 先显示默认波形 ──
        val duration = recordInfo!!.duration
        val estimateCount = (duration / 100).toInt().coerceAtLeast(1)
        val liveAmps = MutableList(estimateCount) { 0.1f }
        binding.waveformView.setAmplitudes(liveAmps)

        isDecoding = true
        val decoder = AudioDecoder().also { audioDecoder = it }
        lifecycleScope.launch(Dispatchers.IO) {
            decodeJob?.cancel()
            decodeJob = coroutineContext[Job]
            try {
                val pendingUpdates = mutableListOf<Pair<Int, Float>>()

                val result = decoder.extractWaveform(
                    filePath = audioFile.absolutePath,
                    ampsPerSecond = 10,
                    listener = { index, level ->
                        // ── 更新本地参考数据 ──
                        if (index < liveAmps.size) {
                            liveAmps[index] = level
                        } else {
                            while (liveAmps.size <= index) liveAmps.add(0.1f)
                            liveAmps[index] = level
                        }
                        // ── 批量投递主线程，只 invalidate 对应页面的单条 bar ──
                        pendingUpdates.add(index to level)
                        if (pendingUpdates.size >= 50) {
                            val batch = pendingUpdates.toList()
                            pendingUpdates.clear()
                            postToMain(batch) { b ->
                                for ((i, v) in b) {
                                    binding.waveformView.updateAmplitude(i, v)
                                }
                            }
                        }
                    }
                )
                // ── 尾批 + 最终结果 ──
                if (pendingUpdates.isNotEmpty()) {
                    val batch = pendingUpdates.toList()
                    postToMain(batch) { b ->
                        for ((i, v) in b) {
                            binding.waveformView.updateAmplitude(i, v)
                        }
                    }
                }
                result?.let {
                    cachedAmplitudes = it.amplitudes
                    withContext(Dispatchers.Main) {
                        binding.waveformView.setAmplitudes(it.amplitudes)
                        JL_Log.d(
                            TAG, "loadAudioTrack",
                            "波形提取完成: ${it.amplitudes.size} 点, 时长=${it.info.durationMs}ms"
                        )
                    }
                }
            } catch (e: Exception) {
                JL_Log.e(TAG, "loadAudioTrack", "音轨加载失败: ${e.message}")
            } finally {
                isDecoding = false
                decodeJob = null
                audioDecoder = null
            }
        }
    }

    /** 安全的 post 到主线程，fragment 已销毁时跳过 */
    private inline fun <T> postToMain(data: T, crossinline block: (T) -> Unit) {
        if (isAdded) {
            mainHandler.post { block(data) }
        }
    }

    // ═══════════════════════════════════════
    // UI 辅助
    // ═══════════════════════════════════════

    private fun updatePlayPauseIcon() {
        binding.btnPlayPause.setImageResource(
            if (isPlaying) R.drawable.ic_recod_pause
            else R.drawable.ic_recod_play
        )
    }

    private fun updateTimeLabel() {
        val max = binding.sbProgress.max
        val currentMs = if (max > 0) binding.sbProgress.progress.toLong() * totalMs / max else 0L
        val min = currentMs / 60000
        val sec = (currentMs % 60000) / 1000
        binding.tvCurrentTime.text = String.format(Locale.ENGLISH, "%02d:%02d", min, sec)
    }

    /** 总时长（毫秒），从 SeekBar 最大值反推 */
    private val totalMs: Long
        get() = binding.sbProgress.max.toLong()

    // ═══════════════════════════════════════
    // 弹窗
    // ═══════════════════════════════════════

    private fun showAIRecordTranscriptionDialog() {
        // 默认值每次打开时按**这条录音自己**的状态算（未转写=自动+关翻译，转写过=沿用库里的选择），
        // 不缓存「上次提交的选择」——缓存下来会让「重开弹窗」显示上一次的配置而不是这条录音的配置
        val info = recordInfo ?: return
        // 转写依赖 AI 云服务，鉴权缺失/过期时先引导扫码
        ensureAIAuth(AIAuthGate.Purpose.TRANSCRIBE) {
            AIRecordTranscriptionDialog.Builder(
                defaultSourceLanguage = info.transcribeSourceLanguage,
                defaultTranslateEnabled = info.transcribeWithTranslation,
                defaultTargetLanguage = info.transcribeTargetLanguage,
                transferMode = AIRecordTranscriptionDialog.TRANSFER_MODE_STREAM,
                submitTranscription = { dialog, sourceLanguage, targetLanguage, isTranslateEnabled ->
                    JL_Log.d(
                        TAG, "showAIRecordTranscriptionDialog",
                        "sourceLanguage=$sourceLanguage, targetLanguage=$targetLanguage, isTranslateEnabled=$isTranslateEnabled"
                    )
                    val param =
                        TranscribeAudioParam.Builder()
                            .sourceLanguage(sourceLanguage)
                            .targetLanguage(targetLanguage)
                            .translateEnabled(isTranslateEnabled)
                            .build()
                    val listener = object : AIRecordManager.TranscribeListener {
                        override fun onCompleted(record: RecordInfo?, subtitleFile: File?) {
                            onTranscribeFinished(
                                dialog, TranscribeResult.Outcome.SUCCESS, readLatestRecord(record)
                            )
                            RecordFileManager.getInstance().notifyRecordInfoListChange()
                        }

                        override fun onNoSpeech(record: RecordInfo?) {
                            JL_Log.i(TAG, "onNoSpeech", "未识别到说话人: ${record?.displayName}")
                            onTranscribeFinished(
                                dialog, TranscribeResult.Outcome.NO_SPEECH, readLatestRecord(record)
                            )
                            RecordFileManager.getInstance().notifyRecordInfoListChange()
                        }

                        override fun onError(record: RecordInfo?, code: Int, message: String?) {
                            // 转写失败：隐藏弹窗并提示
                            JL_Log.d(TAG, "onError", "code=$code, message=$message")
                            onTranscribeFinished(dialog, TranscribeResult.Outcome.FAILED)
                        }
                    }
                    AIRecordManager.getInstance().transcribeAudio(param, recordInfo, listener)
                },
                cancelTranscription = { _ ->
                    AIRecordManager.getInstance().cancelAll()
                }
            ).build()
                .show(childFragmentManager, AIRecordTranscriptionDialog::class.simpleName)
        }
    }

    /**
     * 转写结束（成功 / 没识别到说话人 / 失败）统一处理。
     * 注意：转写回调在 AIRecordManager 工作线程触发，需切回主线程再操作 UI。
     *
     * [latestRecord] 是转写收尾后回读的记录，用它覆盖页面持有的快照，否则首次转写后字幕路径与
     * hasTranscription 都还是旧的。
     */
    private fun onTranscribeFinished(
        dialog: AIRecordTranscriptionDialog,
        outcome: TranscribeResult.Outcome,
        latestRecord: RecordInfo? = null
    ) {
        if (!isAdded) return
        requireActivity().runOnUiThread {
            if (!isAdded) return@runOnUiThread
            if (latestRecord != null) recordInfo = latestRecord
            dialog.dismissAllowingStateLoss()
            when (outcome) {
                TranscribeResult.Outcome.SUCCESS -> {
                    // 翻译失败时不能只说「转写成功」：字幕里没有译文，用户看到的是「重转了却没变化」
                    showSuccess(
                        getString(
                            if (recordInfo?.translationFailed == true) {
                                R.string.transcribe_success_translate_failed
                            } else {
                                R.string.transcribe_success
                            }
                        )
                    )
                    // 进页面时按 hasTranscription 在「波形」和「字幕」之间二选一，转写把状态改了，
                    // 这里必须跟着切：只加载字幕不切视图的话，列表有数据、容器仍是 GONE，等于没显示
                    showTranscriptView()
                }

                // 没识别到说话人：收尾已把字幕文件删掉、记录还原成未转写。**不能留在字幕视图上** ——
                // 重转前若正看着旧字幕，那批内容对应的文件已经没了，留着就是给用户看一份不存在的转写。
                TranscribeResult.Outcome.NO_SPEECH -> {
                    showTips(getString(R.string.transcribe_no_speech))
                    viewModel.clearSubtitleList()
                    showWaveformView()
                }

                TranscribeResult.Outcome.FAILED -> showError(getString(R.string.transcribe_failed))
            }
        }
    }

    /**
     * 按身份回读一次当前记录（转写收尾后刷新页面快照用）
     *
     * 回调带的是**发起转写时**的快照：那时字幕还没生成、transcribeResultCode 也没写回，直接拿它收尾
     * 会「提示成功、字幕区却空着」（loadSubtitleFile 对 null 是静默跳过）。本回调在 AIRecordManager
     * 的转写线程（非主线程），直接读库不会卡 UI。回读不到（记录被删）时回落快照，让页面至少还能收尾。
     */
    private fun readLatestRecord(record: RecordInfo?): RecordInfo? = record?.let {
        RecordFileManager.getInstance().getRecord(it.deviceAddress, it.deviceFileName)
    } ?: record

    private fun showReTranscriptDialog() {
        TipsDialog2.Builder()
            .title(getString(R.string.ai_transcribe))
            .content(getString(R.string.retry_transcribe_tips), false)
            .confirmBtn(getString(R.string.retry_transcribe)) { _, _ ->
                showAIRecordTranscriptionDialog()
            }.apply {
                cancelable = true
            }.build().show(childFragmentManager, TipsDialog::class.simpleName)
    }

    private fun showMorePopupWindow(anchorView: View) {
        // 加载 PopupWindow 的布局
        val popupView = requireContext().getView(R.layout.popup_menu_more)

        // 测量 PopupView 尺寸
        popupView.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val popupWidth = popupView.measuredWidth
        val popupHeight = popupView.measuredHeight

        // 创建 PopupWindow
        val popupWindow = PopupWindow(
            popupView,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        )
        // 设置背景（必须设置才能使点击外部消失生效）
        popupWindow.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        popupWindow.isOutsideTouchable = true
        popupWindow.isFocusable = true

        // 绑定按钮点击事件
        popupView.findViewById<View>(R.id.ll_export)
            .setOnClickListener {
                // 导出文件
                popupWindow.dismiss()
                showExportDialog()
            }

        popupView.findViewById<View>(R.id.ll_rename)
            .setOnClickListener {
                // 重命名 功能
                popupWindow.dismiss()
                showRenameDialog()
            }

        popupView.findViewById<View>(R.id.ll_delete)
            .setOnClickListener {
                //删除文件
                showDeleteTipDialog()
                popupWindow.dismiss()
            }

        // 计算偏移量，使 PopupWindow 右对齐 anchorView
        val xOffset = -(popupWidth - anchorView.width)
        popupWindow.showAsDropDown(anchorView, 0, 0)
    }

    fun showDeleteTipDialog() {
        TipsDialog2.Builder()
            .title(getString(R.string.remove_record))
            .content(getString(R.string.remove_record_tips))
            .confirmBtn(getString(R.string.remove_file)) { _, _ ->
                // 删目录 + 删库行都是阻塞 IO，放主线程会卡 UI；
                // 也不能挂在本页生命周期上 —— back() 之后协程会被取消，留下半个目录
                recordInfo?.let { RecordFileManager.getInstance().deleteRecordAsync(it) }
                back()
            }.cancelBtn(getString(R.string.cancel)) { _, _ ->
            }
            .build().show(childFragmentManager, TipsDialog::class.simpleName)
    }

    fun showRenameDialog() {
        InputTextDialog.show(
            fragmentManager = childFragmentManager,
            title = getString(R.string.rename),
            hint = getString(R.string.rename_hint),     // placeholder
            prefillText = recordInfo?.displayName ?: "", // 预填值
            maxLength = 20,
            mode = TruncateMode.CHAR_LENGTH,
            onConfirm = { _, newText ->
                recordInfo?.let { record ->
                    // 改名 = 改本地文件名（音频与字幕一起改）+ 改库里的展示名。
                    // 文件 IO 与写库都不能在主线程，也不能挂在页面生命周期上（见 updateRecordDisplayNameAsync）
                    RecordFileManager.getInstance()
                        .updateRecordDisplayNameAsync(record, newText) { updated ->
                            // 回调在 executor 线程；view?.post 在页面已销毁时自然丢弃
                            view?.post {
                                if (updated != null) {
                                    recordInfo = updated
                                    binding.tvFileName.text = updated.displayName
                                } else {
                                    // 名称为空 / 含非法字符 / 与已有录音重名
                                    showError(getString(R.string.op_failed))
                                }
                            }
                        }
                }
            }
        )
    }

    fun showExportDialog() {
        val record = recordInfo ?: return
        // 按文件实际情况决定选项：未转写时没有字幕文件，摆出「文档」只会导出空文档、
        // 摆出「音频+文档」只会得到只含音频的包，两项都必须在有字幕时才给
        val hasAudio = record.audioFile?.exists() == true
        val hasDocument = record.hasTranscription
        val types = buildSet {
            if (hasAudio) add(ExportType.AUDIO)
            if (hasDocument) add(ExportType.DOCUMENT)
            // zip 是音频与文档的打包，缺一都会打出半截包
            if (hasAudio && hasDocument) add(ExportType.ZIP)
        }
        if (types.isEmpty()) {
            showError(getString(R.string.op_failed))
            return
        }
        ExportFileDialog.Builder(
            exportTypes = types,
            onExport = { exportType ->
                when (exportType) {
                    ExportType.AUDIO -> exportAudioFile()
                    ExportType.DOCUMENT -> exportDocumentFile()
                    ExportType.ZIP -> exportZipFile()
                }
            }, cancel = {
            })
            .build().show(childFragmentManager, ExportFileDialog::class.simpleName)
    }

    /**
     * 导出音频文件
     */
    private fun exportAudioFile() {
        val audioFile = recordInfo?.audioFile
        if (audioFile == null || !audioFile.exists()) {
            showError(getString(R.string.op_failed))
            return
        }
        showLoading()
        val record = recordInfo!!
        lifecycleScope.launch(Dispatchers.IO) {
            // 后台复制到导出目录（自定义文件名）
            val target =
                copyToExportCache(audioFile, buildExportName(record.displayName, audioFile))
            withContext(Dispatchers.Main) {
                dismissLoading()
                if (target == null) {
                    showError(getString(R.string.op_failed))
                } else {
                    shareFile(target, "audio/*")
                }
            }
        }
    }

    /**
     * 导出文档（Word）
     */
    private fun exportDocumentFile() {
        val subtitleFile = recordInfo?.subtitleFile
        if (subtitleFile == null
            || !subtitleFile.exists()
            || recordInfo?.hasTranscription != true
        ) {
            showError(getString(R.string.op_failed))
            return
        }
        showLoading()
        val record = recordInfo!!
        lifecycleScope.launch(Dispatchers.IO) {
            // 后台解析字幕并转换为 Word 文档（文件 IO + zip 打包，耗时）
            val docxFile = SubtitleUtil.convertWord(record, SubtitleUtil.parse(subtitleFile))
            withContext(Dispatchers.Main) {
                dismissLoading()
                if (docxFile == null) {
                    showError(getString(R.string.op_failed))
                } else {
                    shareFile(
                        docxFile,
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                    )
                }
            }
        }
    }

    /**
     * 导出音频文件和文档（zip）
     */
    private fun exportZipFile() {
        val audioFile = recordInfo?.audioFile
        if (audioFile == null || !audioFile.exists()) {
            showError(getString(R.string.op_failed))
            return
        }
        showLoading()
        val record = recordInfo!!
        val subtitleFile = record.subtitleFile
        lifecycleScope.launch(Dispatchers.IO) {
            // 后台生成 Word 文档并打包 zip（文件 IO + zip 打包，耗时）
            var docxFile: File? = null
            if (record.hasTranscription && subtitleFile != null && subtitleFile.exists()) {
                docxFile = SubtitleUtil.convertWord(record, SubtitleUtil.parse(subtitleFile))
            }
            val zipFile = buildZipFile(record.displayName, audioFile, docxFile)
            withContext(Dispatchers.Main) {
                dismissLoading()
                if (zipFile == null) {
                    showError(getString(R.string.op_failed))
                } else {
                    shareFile(zipFile, "application/zip")
                }
            }
        }
    }

    /**
     * 通过系统分享面板导出单个文件（必须在主线程调用）
     *
     * @param file     已准备好的待分享文件
     * @param mimeType MIME 类型
     */
    private fun shareFile(file: File, mimeType: String) {
        val context = requireContext()
        val uri = FileUtil.getUriByFile(context, file) ?: run {
            showError(getString(R.string.op_failed))
            return
        }

        val intent = Intent().apply {
            action = Intent.ACTION_SEND
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newRawUri(null, uri)
        }

        // 预授权所有匹配的接收方，解决 createChooser 不传递 FLAG_GRANT_* 的问题
        val resInfoList = context.packageManager.queryIntentActivities(intent, 0)
        for (resInfo in resInfoList) {
            context.grantUriPermission(
                resInfo.activityInfo.packageName,
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }

        val chooser = Intent.createChooser(intent, getString(R.string.export))
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(chooser)
    }

    /**
     * 构造导出文件名：{displayName}.{源文件扩展名}
     */
    private fun buildExportName(displayName: String, srcFile: File): String {
        val ext = srcFile.extension
        return if (ext.isNotEmpty()) "$displayName.$ext" else displayName
    }

    /**
     * 把源文件复制到 cacheDir/export 目录，使用指定文件名（IO 线程调用）
     */
    private fun copyToExportCache(srcFile: File, exportName: String): File? {
        return try {
            val exportDir = File(requireContext().cacheDir, "export")
            if (!exportDir.exists() && !exportDir.mkdirs()) return null
            val target = File(exportDir, exportName)
            srcFile.copyTo(target, overwrite = true)
            target
        } catch (e: Exception) {
            JL_Log.e(TAG, "copyToExportCache", "复制导出文件失败: ${e.message}")
            null
        }
    }

    /**
     * 将音频文件和 Word 文档打包为 zip，放在 cacheDir/export 目录
     *
     * @param displayName 录音显示名称（作为 zip 名和音频文件名前缀）
     * @param audioFile   音频文件
     * @param docxFile    Word 文档（可选）
     * @return 打包后的 zip 文件，失败返回 null
     */
    private fun buildZipFile(displayName: String, audioFile: File, docxFile: File?): File? {
        return try {
            val exportDir = File(requireContext().cacheDir, "export")
            if (!exportDir.exists() && !exportDir.mkdirs()) return null
            val zipFile = File(exportDir, "$displayName.zip")

            ZipOutputStream(zipFile.outputStream()).use { zos ->
                // 音频文件
                zos.putNextEntry(ZipEntry(buildExportName(displayName, audioFile)))
                audioFile.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()

                // Word 文档（可选，文件名已由 convertWord 生成为 {displayName}.docx）
                if (docxFile != null && docxFile.exists()) {
                    zos.putNextEntry(ZipEntry(docxFile.name))
                    docxFile.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            zipFile
        } catch (e: Exception) {
            JL_Log.e(TAG, "buildZipFile", "打包 zip 失败: ${e.message}")
            null
        }
    }
}
