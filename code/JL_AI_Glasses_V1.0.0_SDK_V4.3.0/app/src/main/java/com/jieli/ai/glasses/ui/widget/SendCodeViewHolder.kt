package com.jieli.ai.glasses.ui.widget

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.widget.addTextChangedListener
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.ai.glasses.databinding.ViewInputSmsCodeBinding
import com.jieli.ai.glasses.util.PhoneNumberUtil
import com.jieli.ai.glasses.util.ToastUtil
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.show
import com.jieli.bluetooth.utils.JL_Log
import java.util.Locale
import java.util.function.Consumer

/**
 * SendCodeViewHolder
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/14 14:51
 * note: 输入短信验证码框业务实现
 */
class SendCodeViewHolder(
    private val context: Context,
    private val binding: ViewInputSmsCodeBinding,
    private val hint: String,
    var phoneNumber: String?,
    private val sendCode: (phoneNumber: String, callback: Consumer<OpResult<Int>>) -> Unit
) {

    companion object {

        const val MSG_COUNT_TIME = 0x1024

    }

    enum class State {
        /**
         * 空闲状态
         */
        IDLE,

        /**
         * 等待输入状态
         */
        WAITING,

        /**
         * 超时状态
         */
        TIMEOUT,
    }

    /**
     * 状态
     */
    private var state: State = State.IDLE
    private var timeout: Int = 60000

    /**
     * 倒计时结束时刻（[SystemClock.elapsedRealtime]，单位毫秒）
     *
     * 以「结束时刻」而不是「剩余毫秒数计数器」驱动倒计时：
     * App 退到后台时进程可能被系统冻结，Handler 消息不会按时投递，
     * 计数器式倒计时会停在原地；基于结束时刻则能在解冻后自动校正。
     */
    private var countdownEndTime = 0L

    private val uiHandler = Handler(Looper.getMainLooper()) {
        if (it.what == MSG_COUNT_TIME) {
            updateTime()
            return@Handler true
        }
        return@Handler true
    }

    init {
        binding.etInputCode.hint = hint
        binding.btnClearCode.setOnClickListener {
            binding.etInputCode.text?.clear()
        }
        binding.etInputCode.addTextChangedListener { editable ->
            val code = editable?.toString()?.trim() ?: ""
            if (code.isEmpty()) {
                binding.viewLine.gone()
                binding.btnClearCode.gone()
            } else {
                binding.viewLine.show()
                binding.btnClearCode.show()
            }
        }
        binding.btnReSend.setOnClickListener {
            if (state == State.IDLE || state == State.TIMEOUT) {
                val phone = phoneNumber
                if (phone.isNullOrEmpty()) {
                    showTips(context.getString(R.string.tips_phone_number_empty))
                    return@setOnClickListener
                }
                if (!PhoneNumberUtil.isValid(phone)) {
                    showTips(context.getString(R.string.phone_number_error))
                    return@setOnClickListener
                }
                sendCode.invoke(phone) {
                    if (it.isSuccess()) {
                        timeout = it.data ?: 60000
                        updateState(State.WAITING)
                        return@invoke
                    }
                    updateState(State.IDLE)
                }
            }
        }
        updateState(State.IDLE)
    }

    private fun updateState(state: State) {
        if (this.state == state) return
        this.state = state
        when (state) {
            State.IDLE -> {
                uiHandler.removeMessages(MSG_COUNT_TIME)
                binding.etInputCode.text?.clear()
                binding.btnReSend.isEnabled = true
                binding.btnReSend.isClickable = true
                binding.btnReSend.setTextColor(ContextCompat.getColor(context, R.color.blue_204DFD))
                binding.btnReSend.text = context.getString(R.string.send_sms_code)
            }

            State.WAITING -> {
                binding.btnReSend.isEnabled = false
                binding.btnReSend.isClickable = false
                binding.btnReSend.setTextColor(ContextCompat.getColor(context, R.color.gray_B5B5B5))
                // 以结束时刻为基准，避免退到后台被冻结后倒计时停在原地
                countdownEndTime = SystemClock.elapsedRealtime() + timeout
                updateTime()
            }

            State.TIMEOUT -> {
                uiHandler.removeMessages(MSG_COUNT_TIME)
                binding.btnReSend.isEnabled = true
                binding.btnReSend.isClickable = true
                binding.btnReSend.setTextColor(ContextCompat.getColor(context, R.color.blue_204DFD))
                binding.btnReSend.text = context.getString(R.string.send_sms_code)
            }
        }
    }

    /**
     * 按当前时间立即校正一次倒计时显示。
     *
     * App 退到后台期间进程可能被冻结导致倒计时不推进，回到前台时主动校正一次，
     * 避免界面停在冻结前的剩余秒数上、要等下一个 tick 才刷新。
     */
    fun refreshCountdown() {
        if (state != State.WAITING) return
        updateTime()
    }

    /**
     * 计算剩余倒计时秒数（向上取整，最小为 0）
     */
    private fun getRemainingSeconds(): Int {
        val remainMs = countdownEndTime - SystemClock.elapsedRealtime()
        return if (remainMs <= 0) 0 else ((remainMs + 999) / 1000).toInt()
    }

    private fun updateTime() {
        val remaining = getRemainingSeconds()
        if (remaining <= 0) {
            updateState(State.TIMEOUT)
            return
        }
        if (this.state == State.WAITING) {
            binding.btnReSend.text = String.format(
                Locale.ENGLISH, "%s (%ds) ",
                context.getString(R.string.send_code_again), remaining
            )
            scheduleNextTick()
        }
    }

    /**
     * 安排下一次刷新。
     *
     * 对齐到下一个整秒边界，避免回调耗时导致读秒越走越慢（60 轮累积会明显偏慢）。
     */
    private fun scheduleNextTick() {
        uiHandler.removeMessages(MSG_COUNT_TIME)
        val remainMs = countdownEndTime - SystemClock.elapsedRealtime()
        if (remainMs <= 0) {
            // 已到点，下一轮直接结算
            uiHandler.sendEmptyMessage(MSG_COUNT_TIME)
            return
        }
        val offset = remainMs % 1000L
        uiHandler.sendEmptyMessageDelayed(MSG_COUNT_TIME, if (offset == 0L) 1000L else offset)
    }

    private fun showTips(tips: String) {
        ToastUtil.showTips(context, tips)
        JL_Log.w("SendCodeViewHolder", "showTips", tips)
    }
}