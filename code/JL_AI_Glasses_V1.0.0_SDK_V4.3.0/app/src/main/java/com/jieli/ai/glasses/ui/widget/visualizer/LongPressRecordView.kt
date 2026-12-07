package com.jieli.ai.glasses.ui.widget.visualizer

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.PopupWindow
import androidx.core.content.ContextCompat
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.databinding.ViewLongPressRecordBinding
import com.jieli.ai.glasses.ui.widget.visualizer.record.data.IdleState
import com.jieli.ai.glasses.ui.widget.visualizer.record.data.StartState
import com.jieli.ai.glasses.ui.widget.visualizer.record.data.WorkingState
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.ai.glasses.util.TranslateUtil
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.ai.glasses.util.getView
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.hide
import com.jieli.ai.glasses.util.show
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.JL_Log
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException

/**
 * LongPressRecordView
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 长按录音
 * @since 2025/8/4
 */
class LongPressRecordView @SuppressLint("ClickableViewAccessibility") constructor(
    /** 上下文 */
    private val context: Context,
    /** 设备地址 */
    private val mac: String,
    /** UI控制 */
    private val binding: ViewLongPressRecordBinding
) : View.OnTouchListener {

    /**
     * 工作状态
     */
    private var state = -1

    /**
     * 弹出提示
     */
    private var popupWindow: PopupWindow? = null

    /**
     * 按下的Y值
     */
    private var initY = 0f

    /**
     * 是否取消录音
     */
    private var isCancelRecord = false

    /**
     * 录音文件路径
     */
    private var recordFilePath: String? = null

    /**
     * 文件输出流
     */
    private var fout: FileOutputStream? = null

    /**
     * 录音事件监听器
     */
    var listener: OnRecordEventListener? = null

    /**
     * 是否允许操作
     */
    private var isOperationEnabled = true

    /**
     * UI处理
     */
    private val uiHandler = Handler(Looper.getMainLooper()) { msg: Message? ->
        if (MSG_LONG_PRESS_EVENT == msg!!.what) {
            handleLongPressEvent()
        }
        true
    }

    init {
        binding.tvText.setFocusable(false)
        binding.viewRecord.setFocusable(false)
        binding.getRoot().setOnTouchListener(this)
        updateState(STATE_IDLE)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(v: View?, event: MotionEvent?): Boolean {
        if (null == event || !isOperationEnabled) return false
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                JL_Log.d(TAG, "onTouch", "ACTION_DOWN")
                initY = event.y
                uiHandler.removeMessages(MSG_LONG_PRESS_EVENT)
                uiHandler.sendEmptyMessageDelayed(MSG_LONG_PRESS_EVENT, LONG_PRESS_INTERVAL)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (state == STATE_IDLE) return true
                if (isCancelRecord(event.y)) {
                    updateState(STATE_CANCEL)
                } else {
                    updateState(STATE_RECORDING)
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (uiHandler.hasMessages(MSG_LONG_PRESS_EVENT)) {
                    uiHandler.removeMessages(MSG_LONG_PRESS_EVENT)
                }
                if (state != STATE_IDLE) {
                    isCancelRecord = state == STATE_CANCEL && isCancelRecord(event.y)
                    JL_Log.d(TAG, "onTouch", "(ACTION_UP) ---> isCancelRecord : $isCancelRecord")
                    if (binding.viewRecord.isRecording()) {
                        binding.viewRecord.release()
                    } else {
                        updateState(STATE_IDLE)
                    }
                }
                return true
            }
        }
        return false
    }

    private fun isCancelRecord(y: Float): Boolean {
        return initY != 0f && (y - initY < CANCEL_MOVE_DISTANCE)
    }

    /**
     * 设置是否允许操作
     *
     * @param enable true：允许操作；false：禁止操作（设备录音时禁止操作）
     */
    fun setOperationEnabled(enable: Boolean) {
        if (isOperationEnabled == enable) return
        isOperationEnabled = enable
        if (enable) {
            binding.clMain.alpha = 1f
            return
        }
        // 禁止操作：取消长按事件并复位录音
        uiHandler.removeMessages(MSG_LONG_PRESS_EVENT)
        if (state != STATE_IDLE) {
            closeRecordFile()
            recordFilePath?.let { FileUtil.deleteFile(File(it)) }
            recordFilePath = null
            if (binding.viewRecord.isRecording()) {
                binding.viewRecord.release()
            }
            updateState(STATE_IDLE)
        }
        binding.clMain.alpha = 0.4f
    }

    private fun updateState(state: Int) {
        if (this.state == state) return
        JL_Log.d(TAG, "updateState", "state = " + state + ", cache state : " + this.state)
        this.state = state
        when (state) {
            STATE_IDLE -> {
                initY = 0f
                isCancelRecord = false
                recordFilePath = null
                dismissTips()
                binding.clMain.setBackgroundResource(R.drawable.bg_c8_light_blue_shape)
                binding.viewRecord.gone()
                binding.tvText.let {
                    it.show()
                    it.setTextColor(
                        ContextCompat.getColor(
                            context,
                            R.color.blue_3D9AFF
                        )
                    )
                    it.text = context.getString(R.string.hold_to_speak)
                }
            }

            STATE_RECORDING -> {
                binding.clMain.setBackgroundResource(R.drawable.bg_c8_blue_shape)
                binding.tvText.text = ""
                binding.tvText.gone()
                binding.viewRecord.show()
                showTips()
            }

            STATE_CANCEL -> {
                dismissTips()
                binding.clMain.setBackgroundResource(R.drawable.bg_c8_red_shape)
                binding.viewRecord.hide()
                binding.tvText.let {
                    it.show()
                    it.setTextColor(ContextCompat.getColor(context, R.color.white))
                    it.text = context.getString(R.string.release_cancel)
                }
            }
        }
        listener?.onStateChange(state)
    }

    private fun handleLongPressEvent() {
        if (binding.viewRecord.isRecording()) return
        updateState(STATE_RECORDING)
        binding.viewRecord.startRecord({ state ->
            when (state) {
                is StartState -> {
                    //创建文件
                    createRecordFile()
                }

                is WorkingState -> {
                    //写入文件数据
                    writeDataToFile(state.data)
                }

                is IdleState -> {
                    //判断是否取消语音
                    closeRecordFile()
                    if (state.code != ErrorCode.ERR_NONE || isCancelRecord) {
                        recordFilePath?.let {
                            FileUtil.deleteFile(File(it))
                        }
                        recordFilePath = null
                    }
                    uiHandler.post {
                        val filePath = recordFilePath
                        if (FileUtil.isFileExist(filePath)) {
                            JL_Log.d(TAG, "handleLongPressEvent", "onRecordFile : $filePath")
                            listener?.onRecordFile(filePath)
                        }
                        updateState(STATE_IDLE)
                    }
                }

            }
        })
    }

    private fun showTips() {
        if (null == popupWindow) {
            popupWindow = PopupWindow(
                context.getView(R.layout.view_recording_tips),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
        }
        popupWindow?.let {
            if (!it.isShowing) {
                val location = IntArray(2)
                binding.clMain.getLocationOnScreen(location)
                val parentStart = location[0]
                val parentTop = location[1]
                val contentView = it.contentView
                contentView.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
                it.showAtLocation(
                    binding.clMain, Gravity.NO_GRAVITY,
                    parentStart + (binding.clMain.width - contentView.measuredWidth) / 2,
                    (parentTop - contentView.measuredHeight - ViewUtil.dp2px(context, 10))
                )
            }
        }
    }

    private fun dismissTips() {
        popupWindow?.let {
            if (it.isShowing) {
                it.dismiss()
            }
        }
        popupWindow = null
    }

    private fun createRecordFile() {
        closeRecordFile()
        recordFilePath = "${
            FileUtil.createFunctionFolder(
                context,
                mac,
                Constants.DIR_RECORD
            )
        }${File.separator}rec_${TranslateUtil.dateString}.pcm"
        try {
            fout = FileOutputStream(recordFilePath)
        } catch (e: FileNotFoundException) {
            e.printStackTrace()
            fout = null
            recordFilePath = null
        }
    }

    private fun closeRecordFile() {
        fout?.let {
            try {
                it.close()
            } catch (_: IOException) {
            }
        }
        fout = null
    }

    private fun writeDataToFile(pcmData: ByteArray?): Boolean {
        if (null == pcmData) return false
        fout?.let {
            try {
                it.write(pcmData)
                return true
            } catch (_: IOException) {
            }
        }
        return false
    }

    interface OnRecordEventListener {
        fun onStateChange(state: Int)

        fun onRecordFile(filePath: String?)
    }

    companion object {
        private val TAG: String = LongPressRecordView::class.java.getSimpleName()

        /**
         * 空闲状态
         */
        const val STATE_IDLE: Int = 0

        /**
         * 录音状态
         */
        const val STATE_RECORDING: Int = 1

        /**
         * 取消录音状态
         */
        const val STATE_CANCEL: Int = 2

        private const val LONG_PRESS_INTERVAL = 500L

        private const val CANCEL_MOVE_DISTANCE = -100

        private const val MSG_LONG_PRESS_EVENT = 0x65D2
    }
}
