package com.jieli.ai.glasses.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * NetworkUtil
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * note: 网络状态工具类
 *
 * 只回答「此刻有没有一条能上网的通路」，**不回答**「这条路好不好走」—— 弱网由调用方按请求失败
 * 来判定（见 `ChatClient.handleNetworkFailure`）。需要 `ACCESS_NETWORK_STATE` 权限。
 */
object NetworkUtil {

    /**
     * 被认为「能上网」的传输类型
     *
     * 有 [NetworkCapabilities.NET_CAPABILITY_INTERNET] 却没有任何一种传输，属于系统状态异常，
     * 一并当作没有可用网络处理。
     */
    private val INTERNET_TRANSPORTS = listOf(
        NetworkCapabilities.TRANSPORT_WIFI,
        NetworkCapabilities.TRANSPORT_CELLULAR,
        NetworkCapabilities.TRANSPORT_ETHERNET,
        NetworkCapabilities.TRANSPORT_VPN
    )

    /**
     * 当前是否存在可用的网络通路
     *
     * 判据刻意**不含** [NetworkCapabilities.NET_CAPABILITY_VALIDATED]：VALIDATED 要等系统把联网
     * 自检（含门户认证探测）跑完才置位，Wi-Fi↔蜂窝切换、刚连上网络、部分 OEM 的省电策略下都会
     * 长时间为 false。拿它当「有没有网」的开关，会把「刚恢复的网络」误判成「没有网」，让本该重试
     * 的场景被直接收尾。
     *
     * 需要区分「连着但出不去」时用 [isNetworkValidated] 作补充信号（仅用于提示文案）。
     *
     * @param context 上下文
     * @return 结果（取不到系统服务 / 无权限时按「无可用网络」收口）
     */
    fun hasAvailableNetwork(context: Context?): Boolean {
        val capabilities = getNetworkCapabilities(context) ?: return false
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        return INTERNET_TRANSPORTS.any { capabilities.hasTransport(it) }
    }

    /**
     * 当前网络是否已被系统验证过可以上网
     *
     * 有通路但没验证过，多半是「连着 WiFi 但出不去」（拔了路由器上行网线、连上假热点）。
     * **不要**拿它当重试/收尾的开关，原因见 [hasAvailableNetwork]。
     *
     * @param context 上下文
     * @return 结果
     */
    fun isNetworkValidated(context: Context?): Boolean {
        val capabilities = getNetworkCapabilities(context) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /**
     * 取当前活动网络的 capabilities
     *
     * @param context 上下文
     * @return 结果，取不到时返回 null（调用方按「无可用网络」处理）
     */
    private fun getNetworkCapabilities(context: Context?): NetworkCapabilities? {
        if (null == context) return null
        return try {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return null
            val network = manager.activeNetwork ?: return null
            manager.getNetworkCapabilities(network)
        } catch (e: SecurityException) {
            // 个别定制 ROM 即便声明了 ACCESS_NETWORK_STATE 也会拒 —— 与「取不到」同一收口
            null
        }
    }
}
