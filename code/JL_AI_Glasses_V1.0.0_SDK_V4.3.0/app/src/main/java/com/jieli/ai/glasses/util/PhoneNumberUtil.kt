package com.jieli.ai.glasses.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.TelephonyManager
import java.util.regex.Pattern

/**
 * PhoneNumberUtil
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/6 14:09
 * note: 手机号码工具类
 */
object PhoneNumberUtil {

    /**
     * 中国大陆
     */
    const val REGION_CODE_CN = "CN"

    /**
     * 中国香港
     */
    const val REGION_CODE_HK = "HK"

    /**
     * 中国台湾
     */
    const val REGION_CODE_TW = "TW"

    /**
     * 美国/加拿大
     */
    const val REGION_CODE_US = "US"

    /**
     * 英国
     */
    const val REGION_CODE_GB = "GB"

    /**
     * 印度
     */
    const val REGION_CODE_IN = "IN"

    /**
     * 日本
     */
    const val REGION_CODE_JP = "JP"

    /**
     * 法国
     */
    const val REGION_CODE_FR = "FR"

    /**
     * 土耳其
     */
    const val REGION_CODE_TR = "TR"

    /**
     * 正则表达式映射表
     */
    private val PATTERN_MAP = hashMapOf(
        Pair(REGION_CODE_CN, Pattern.compile("^(\\+?86)?1[3-9]\\d{9}$")),
        Pair(REGION_CODE_HK, Pattern.compile("^(\\+?852)?[569]\\d{7}$")),
        Pair(REGION_CODE_TW, Pattern.compile("^(\\+?886|0)?9\\d{8}$")),
        Pair(REGION_CODE_US, Pattern.compile("^(\\+?1)?[2-9]\\d{2}[2-9]\\d{6}$")),
        Pair(REGION_CODE_GB, Pattern.compile("^(\\+?44|0)7\\d{9}$")),
        Pair(REGION_CODE_IN, Pattern.compile("^(\\+?91)?[6-9]\\d{9}$")),
        Pair(REGION_CODE_JP, Pattern.compile("^(\\+?81)?[789]0\\d{8}$")),
        Pair(REGION_CODE_FR, Pattern.compile("^(\\+?33|0)[67]\\d{8}$")),
        Pair(REGION_CODE_TR, Pattern.compile("^(\\+?90|0)?5\\d{9}$"))
    )

    /**
     * 校验手机号码是否匹配指定地区的格式
     *
     * @param phoneNumber 手机号码
     * @param regionCode 地区代码
     * @return 是否有效手机号码
     */
    fun isValid(phoneNumber: String, regionCode: String = REGION_CODE_CN): Boolean {
        val pattern = PATTERN_MAP[regionCode] ?: return false
        val cleanString = clean(phoneNumber)
        return pattern.matcher(cleanString).matches()
    }

    private fun clean(phoneNumber: String): String = phoneNumber.replace("[\\s\\-()\\.]", "")


    fun isValidSmsCode(code: String): Boolean {
        // 验证码为6位数字
        val regex = Regex("^\\d{6}$")
        // 如果是4位验证码，使用：val regex = Regex("^\\d{4}$")
        return regex.matches(code)
    }

    /**
     * 手机号脱敏: 13800138000 -> 138******00  134567890 -> 134****90
     */
    /**
     * 手机号脱敏: 13800138000 -> 138******00  134567890 -> 134****90
     */
    fun maskPhoneNumber(phone: String): String {
        if (phone.isEmpty()) return phone

        return when {
            // 11位手机号: 保留前3位和后2位
            phone.length >= 11 -> {
                val prefix = phone.substring(0, 3)
                val suffix = phone.substring(phone.length - 4)
                val maskLength = phone.length - 5
                "$prefix${"*".repeat(maskLength)}$suffix"
            }
            // 9位手机号: 保留前3位和后2位 (如示例中的134674690)
            phone.length >= 9 -> {
                val prefix = phone.substring(0, 3)
                val suffix = phone.substring(phone.length - 2)
                val maskLength = phone.length - 5
                "$prefix${"*".repeat(maskLength)}$suffix"
            }
            // 其他长度: 保留前3位和后2位(如果长度允许)
            phone.length > 5 -> {
                val prefix = phone.substring(0, 3)
                val suffix = phone.substring(phone.length - 2)
                val maskLength = phone.length - 5
                "$prefix${"*".repeat(maskLength)}$suffix"
            }
            // 长度<=5: 全部用*替换
            else -> "*".repeat(phone.length)
        }
    }

    private val regionToCountryCode = mapOf(
        REGION_CODE_CN to "+86",
        REGION_CODE_HK to "+852",
        REGION_CODE_TW to "+886",
        REGION_CODE_US to "+1",
        REGION_CODE_GB to "+44",
        REGION_CODE_IN to "+91",
        REGION_CODE_JP to "+81",
        REGION_CODE_FR to "+33",
        REGION_CODE_TR to "+90"
    )

    /**
     * 根据地区代码获取国家区号
     */
    fun getCountryCode(regionCode: String = REGION_CODE_CN): String {
        return regionToCountryCode[regionCode.uppercase()] ?: ""
    }


    /**
     * 判断手机是否处于电话状态
     *
     * @param context Context 上下文
     * @return boolean 结果
     */
    @Suppress("DEPRECATION")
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