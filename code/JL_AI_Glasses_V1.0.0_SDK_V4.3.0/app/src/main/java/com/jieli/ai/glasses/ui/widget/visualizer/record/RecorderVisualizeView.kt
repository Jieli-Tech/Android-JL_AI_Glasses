package com.jieli.ai.glasses.ui.widget.visualizer.record

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import androidx.core.content.ContextCompat
import com.jieli.ai.glasses.ui.widget.visualizer.VisualizeView
import com.jieli.ai.glasses.ui.widget.visualizer.record.data.IdleState
import com.jieli.ai.glasses.ui.widget.visualizer.record.data.StartState
import com.jieli.ai.glasses.ui.widget.visualizer.record.data.WorkingState
import be.tarsos.dsp.util.fft.FFT
import com.jieli.bluetooth.constant.ErrorCode
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.hypot

/**
 * RecorderVisualizeView
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/11
 * note: 录音可视化控件 - 集成 AudioRecord 录音 + FFT 频谱分析 + 波形渲染
 */
class RecorderVisualizeView : VisualizeView {

    companion object {
        /** 采样率 */
        const val SAMPLE_RATE = 16000
        /** 声道数 */
        const val CHANNEL_NUM = AudioFormat.CHANNEL_IN_MONO
        /** 编码格式 */
        const val ENCODING_FORMAT = AudioFormat.ENCODING_PCM_16BIT

        /** byte[] 转 short[] (小端序) */
        fun bytesToShorts(bytes: ByteArray): ShortArray {
            if (bytes.size < 2) return ShortArray(0)
            val shorts = ShortArray(bytes.size / 2)
            for (i in shorts.indices) {
                val index = i * 2
                shorts[i] = ((bytes[index].toInt() and 0xFF) or ((bytes[index + 1].toInt() shl 8))).toShort()
            }
            return shorts
        }
    }

    /** 录音机 */
    private var audioRecord: AudioRecord? = null
    /** 执行线程池 */
    private var threadPool: ExecutorService? = null
    /** 降噪算法 */
    private var noiseSuppressor: NoiseSuppressor? = null
    /** UI线程Handler */
    private val uiHandler = Handler(Looper.getMainLooper())

    constructor(context: Context) : super(context)
    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)
    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) : super(
        context,
        attrs,
        defStyleAttr
    )

    override fun release() {
        releaseAudioRecord()
        releaseThreadPool()
        super.release()
    }

    /** 是否正在录音 */
    fun isRecording(): Boolean {
        return audioRecord != null
                && audioRecord?.state == AudioRecord.STATE_INITIALIZED
                && audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING
    }

    /** 开始录音并可视化 */
    @SuppressLint("MissingPermission")
    fun startRecord(callback: OnRecordStateCallback?) {
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            callback?.onChange(
                IdleState(
                    ErrorCode.SUB_ERR_NO_PERMISSION,
                    "Lack of permissions. ${Manifest.permission.RECORD_AUDIO}"
                )
            )
            return
        }
        try {
            release()
            threadPool = Executors.newSingleThreadExecutor()
            val bufferSize =
                AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_NUM, ENCODING_FORMAT)
            audioRecord = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE, CHANNEL_NUM, ENCODING_FORMAT, bufferSize
            )
            audioRecord?.startRecording()

            // 检查是否支持降噪
            if (NoiseSuppressor.isAvailable()) {
                audioRecord?.audioSessionId?.let {
                    noiseSuppressor = NoiseSuppressor.create(it)
                    noiseSuppressor?.setEnabled(true)
                }
            }

            callback?.onChange(StartState(SAMPLE_RATE, CHANNEL_NUM, ENCODING_FORMAT))
            threadPool?.submit { processAudio(callback) }
        } catch (e: Exception) {
            e.printStackTrace()
            callback?.onChange(IdleState(ErrorCode.SUB_ERR_IO_EXCEPTION, "IO Exception : ${e.message}"))
        }
    }

    private fun processAudio(callback: OnRecordStateCallback?) {
        val bufferSize =
            AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_NUM, ENCODING_FORMAT)
        val audioBuffer = ByteArray(bufferSize)

        try {
            while (isRecording()) {
                val readSize = audioRecord!!.read(audioBuffer, 0, audioBuffer.size)
                if (readSize <= 0) continue

                val data = audioBuffer.copyOfRange(0, readSize)
                callback?.onChange(WorkingState(data))

                val audioData = bytesToShorts(data)
                val fftInput = FloatArray(audioData.size)
                for (i in audioData.indices) {
                    fftInput[i] = audioData[i] / 32768.0f
                }

                val fft = FFT(audioData.size)
                fft.forwardTransform(fftInput)

                val magnitudes = FloatArray(fftInput.size / 2)
                for (k in magnitudes.indices) {
                    val i = k * 2
                    magnitudes[k] = hypot(
                        fftInput[i].toDouble(),
                        fftInput[i + 1].toDouble()
                    ).toFloat() * 3f
                }
                uiHandler.post { setRawAudioBytes(magnitudes) }
            }
            callback?.onChange(IdleState(ErrorCode.ERR_NONE, "Stop Recoding."))
        } catch (e: Exception) {
            e.printStackTrace()
            callback?.onChange(IdleState(ErrorCode.SUB_ERR_IO_EXCEPTION, "IO Exception : $e"))
        }
        release()
    }

    private fun releaseAudioRecord() {
        noiseSuppressor?.let {
            it.setEnabled(false)
            it.release()
            noiseSuppressor = null
        }
        audioRecord?.let {
            if (isRecording()) {
                it.stop()
            }
            it.release()
            audioRecord = null
        }
    }

    private fun releaseThreadPool() {
        threadPool?.let {
            it.shutdownNow()
            threadPool = null
        }
    }
}
