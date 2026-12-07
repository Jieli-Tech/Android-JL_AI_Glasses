package com.jieli.ai.glasses.util

import android.annotation.SuppressLint
import android.os.Build
import android.text.TextUtils

/**
 * HarmonyUtils
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/4/7
 * note: 鸿蒙系统工具类
 */
object HarmonyUtils {
    /**
     * 是否为任意版本鸿蒙系统（包含老款带 Android 兼容层的鸿蒙 4.x 及以下）
     */
    val isHarmonyOs: Boolean
        get() {
            try {
                val buildExClass =
                    Class.forName("com.huawei.system.BuildEx")
                val osBrand =
                    buildExClass.getMethod("getOsBrand").invoke(buildExClass)
                return "Harmony".equals(osBrand?.toString() ?: "", ignoreCase = true)
            } catch (_: Throwable) {
                return false
            }
        }

    /**
     * 是否为纯血鸿蒙 HarmonyOS NEXT（无 Android 兼容层，5.x 及以上）
     */
    val isHarmonyOSNext: Boolean
        get() {
            // 1. 先判断是否为华为或荣耀品牌
            val isHuaweiBrand = "HUAWEI".equals(Build.BRAND, ignoreCase = true)
                    || "HONOR".equals(Build.BRAND, ignoreCase = true)
            if (!isHuaweiBrand) {
                return false
            }
            // 2. 核心判断：Build.DISPLAY 以 "System" 开头则为纯血鸿蒙
            return Build.DISPLAY != null && Build.DISPLAY.startsWith("System")
        }

    /**
     * 获取鸿蒙版本号（如 "5.0.0"）
     * 非鸿蒙设备返回空字符串 ""
     */
    val harmonyVersion: String?
        get() = getSystemProp("hw_sc.build.platform.version", "")


    /**
     * 获取鸿蒙显示版本号（Build.DISPLAY）
     */
    val harmonyDisplayVersion: String
        get() = if (Build.DISPLAY != null) Build.DISPLAY else ""

    /**
     * 读取系统底层属性
     */
    @SuppressLint("PrivateApi")
    private fun getSystemProp(key: String, defaultValue: String): String? {
        try {
            val spClass = Class.forName("android.os.SystemProperties")
            val method = spClass.getDeclaredMethod("get", String::class.java)
            val value = method.invoke(spClass, key) as String?
            if (!TextUtils.isEmpty(value)) {
                return value
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        }
        return defaultValue
    }
}
