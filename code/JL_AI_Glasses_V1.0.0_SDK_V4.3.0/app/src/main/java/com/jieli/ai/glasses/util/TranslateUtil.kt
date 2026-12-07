package com.jieli.ai.glasses.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.TelephonyManager
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.utils.CommonUtil
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * TranslateUtil
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译功能工具类
 * @since 2025/8/5
 */
object TranslateUtil {
    private val SIMPLE_DATE_FORMAT = SimpleDateFormat("yyyyMMddHHmmss", Locale.ENGLISH)
    private val RECORD_DATE_FORMAT = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ENGLISH)

    private val SESSION_DATE_FORMAT = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.ENGLISH)
    private val YEAR_DATE_FORMAT = SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH)
    private val MONTH_DATE_FORMAT = SimpleDateFormat("yyyy-MM", Locale.ENGLISH)

    const val PCM_SUFFIX: String = ".pcm"
    const val WAV_SUFFIX: String = ".wav"
    const val OPUS_SUFFIX: String = ".opus"
    const val JLA_SUFFIX: String = ".jla"

    fun currentTime(): Long = Calendar.getInstance().getTimeInMillis()

    fun formatTime(time: Long): String {
        val calendar = Calendar.getInstance()
        calendar.setTimeInMillis(time)
        return SIMPLE_DATE_FORMAT.format(calendar.getTime())
    }

    fun formatSessionTime(time: Long): String {
        val calendar = Calendar.getInstance()
        calendar.setTimeInMillis(time)
        return RECORD_DATE_FORMAT.format(calendar.getTime())
    }

    fun formatSessionRecordTime(time: Long): String {
        val calendar = Calendar.getInstance()
        calendar.setTimeInMillis(time)
        return SESSION_DATE_FORMAT.format(calendar.getTime())
    }

    val dateString: String
        get() = SIMPLE_DATE_FORMAT.format(Calendar.getInstance().getTime())

    fun formatYearDateString(time: Long): String {
        val calendar = Calendar.getInstance()
        calendar.setTimeInMillis(time)
        return YEAR_DATE_FORMAT.format(calendar.getTime())
    }

    fun dateString2Time(dateFormat: String): Date? {
        if (dateFormat.isEmpty() || !dateFormat.contains("-")) return null
        try {
            return YEAR_DATE_FORMAT.parse(dateFormat)
        } catch (_: Exception) {

        }
        return null
    }

    fun getDateFormYMD(year: Int, month: Int, day: Int): Date {
        val calendar = Calendar.getInstance()
        calendar.set(year, month - 1, day)
        return calendar.time
    }


    fun formatMonthDateString(date: Date): String {
        return MONTH_DATE_FORMAT.format(date)
    }

    fun isSameDay(date1: Date?, date2: Date?): Boolean {
        if (null == date1 || null == date2) return false
        val calendar1 = Calendar.getInstance()
        calendar1.setTime(date1)
        val calendar2 = Calendar.getInstance()
        calendar2.setTime(date2)
        return calendar1.get(Calendar.YEAR) == calendar2.get(Calendar.YEAR) && calendar1.get(
            Calendar.MONTH
        ) == calendar2.get(Calendar.MONTH) && calendar1.get(Calendar.DAY_OF_MONTH) == calendar2.get(
            Calendar.DAY_OF_MONTH
        )
    }

    fun isSameMonth(date1: Date?, date2: Date?): Boolean {
        if (null == date1 || null == date2) return false
        val calendar1 = Calendar.getInstance()
        calendar1.setTime(date1)
        val calendar2 = Calendar.getInstance()
        calendar2.setTime(date2)
        return calendar1.get(Calendar.YEAR) == calendar2.get(Calendar.YEAR) &&
                calendar1.get(Calendar.MONTH) == calendar2.get(Calendar.MONTH)
    }

    fun getDayStartTime(date: Date): Long {
        val calendar = Calendar.getInstance()
        calendar.setTime(date)
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        return calendar.getTimeInMillis()
    }

    fun getDayEndTime(date: Date): Long {
        val calendar = Calendar.getInstance()
        calendar.setTime(date)
        calendar.set(Calendar.HOUR_OF_DAY, 23)
        calendar.set(Calendar.MINUTE, 59)
        calendar.set(Calendar.SECOND, 59)
        return calendar.getTimeInMillis()
    }

    /**
     * 获取指定时间往前一个月的开始时间戳
     *
     * @param endTime 结束时间戳
     * @return long 一个月前的开始时间戳
     */
    fun getBeforeMonthTime(endTime: Long): Long {
        val calendar = Calendar.getInstance()
        calendar.setTimeInMillis(endTime)
        calendar.add(Calendar.MONTH, -1)
        return calendar.getTimeInMillis()
    }

    fun formatDuration(duration: Int): String {
        val hour = duration / 3600
        val min = duration / 60 % 60
        val sec = duration % 60
        return CommonUtil.formatString("%02d:%02d:%02d", hour, min, sec)
    }

    fun formatDurationToHm(duration: Int): String {
        val min = duration / 60 % 60
        val sec = duration % 60
        return CommonUtil.formatString("%02d:%02d", min, sec)
    }

    /**
     * 获取映射后的模式
     *
     * @param mode TranslationMode 翻译模式信息
     * @return int 映射后的模式
     */
    fun getTranslationMode(mode: TranslationMode?): Int {
        if (null == mode) return -1
        return if (mode.mode == TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO) TranslationMode.MODE_CALL_TRANSLATION else mode.mode
    }

    /**
     * 判断手机是否处于电话状态
     *
     * @param context Context 上下文
     * @return boolean 结果
     */
    fun isPhoneInCall(context: Context): Boolean {
        val tm =
            context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager? ?: return false
        // 检查权限
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
                // 如果没有权限，无法准确判断通话状态
                // 可以根据应用逻辑决定返回值，这里返回false作为安全选择
                return false
            }
        }
        val callState = tm.getCallState()
        return callState == TelephonyManager.CALL_STATE_OFFHOOK
        /*|| callState == TelephonyManager.CALL_STATE_RINGING*/
    }
}
