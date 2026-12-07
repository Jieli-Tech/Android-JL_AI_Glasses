package com.jieli.ai.glasses.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.PowerManager
import permissions.dispatcher.PermissionUtils

/**
 * PermissionUtil
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/20
 * note: 权限工具类
 */
object PermissionUtil {

    /**
     * 蓝牙连接权限是否授予
     *
     * @param context 上下文
     * @return 结果
     */
    fun isConnectBtPermissionGrant(context: Context?): Boolean {
        if (null == context) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return PermissionUtils.hasSelfPermissions(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        }
        return true
    }

    /**
     * 蓝牙搜索权限是否授予
     *
     * @param context 上下文
     * @return 结果
     */
    fun isScanBtPermissionGrant(context: Context?): Boolean {
        if (null == context) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return PermissionUtils.hasSelfPermissions(context, Manifest.permission.BLUETOOTH_SCAN)
        }
        return true
    }

    /**
     * 蓝牙扫描是否还依赖定位权限/定位服务
     *
     * Android 12+ 在 manifest 里给 BLUETOOTH_SCAN 声明了 `neverForLocation`，扫描只依赖
     * BLUETOOTH_SCAN，与定位权限/定位服务无关。继续按旧规则检查会让「只授予大致位置」
     * 或关闭定位的机型误报「授权失败 / 请开启 GPS」，而实际扫描能力并不受影响。
     */
    fun isBtScanNeedsLocation(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S

    fun isLocationPermissionGrant(context: Context?): Boolean {
        if (null == context) return false
        return PermissionUtils.hasSelfPermissions(context, Manifest.permission.ACCESS_FINE_LOCATION)
                || PermissionUtils.hasSelfPermissions(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
    }

    /**
     * 设备是否支持GPS硬件
     *
     * 部分 Wi-Fi 平板没有 GPS 模块，只有网络定位；此时 GPS provider 并不存在，
     * [LocationManager.isProviderEnabled] 查它恒返回 false。
     *
     * @param context 上下文
     * @return 结果
     */
    fun isSupportGps(context: Context?): Boolean {
        if (null == context) return false
        return context.packageManager.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS)
    }

    /**
     * 定位服务总开关是否开启
     *
     * @param context 上下文
     * @return 结果
     */
    fun isLocationServiceEnable(context: Context?): Boolean {
        if (null == context) return false
        val locManager =
            context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager? ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return locManager.isLocationEnabled
        }
        //API 28 以下没有 isLocationEnabled()，退化为「任一 provider 可用」
        return locManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                || locManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
    }

    /**
     * 检查GPS位置功能是否使能
     *
     * 蓝牙搜索依赖定位服务，定位服务未开启会导致搜索不到蓝牙设备。
     * 无 GPS 硬件的设备(只有网络定位的平板)只要求定位服务开启即可 —— 否则用户把定位开了也永远过不了这道检查。
     *
     * @param context 上下文
     * @return 结果
     */
    fun checkGpsProviderEnable(context: Context?): Boolean {
        if (context == null) return false
        if (!isSupportGps(context)) return isLocationServiceEnable(context)
        val locManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager?
        return locManager != null && locManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
    }

    /**
     * 应用是否具有读取外部存储器权限
     *
     * @param context Context 上下文
     * @return Boolean 结果
     */
    fun hasReadStoragePermission(context: Context): Boolean {
        return PermissionUtils.hasSelfPermissions(
            context,
            Manifest.permission.READ_EXTERNAL_STORAGE
        )
    }

    /**
     * 应用是否具有写入外部存储器权限
     *
     * @param context Context 上下文
     * @return Boolean 结果
     */
    fun hasWriteStoragePermission(context: Context): Boolean {
        return PermissionUtils.hasSelfPermissions(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        )
    }

    /**
     * 应用是否具有读取日历权限
     *
     * 只做**检查**, 不发起申请 —— 申请入口在 UI 层(见 GlassesFragment.tryToRequestCalendarPermission),
     * 工具线程只检查不弹窗: AI 对话由设备按键触发, 用户说话时手机可能整个在后台, 后台拉起系统
     * 权限弹窗会被系统直接拦掉, 还会打断当前这一轮对话。
     *
     * @param context Context 上下文
     * @return Boolean 结果
     */
    fun hasReadCalendarPermission(context: Context?): Boolean {
        if (null == context) return false
        return PermissionUtils.hasSelfPermissions(context, Manifest.permission.READ_CALENDAR)
    }

    /**
     * 应用是否具有写入日历权限
     *
     * @param context Context 上下文
     * @return Boolean 结果
     */
    fun hasWriteCalendarPermission(context: Context?): Boolean {
        if (null == context) return false
        return PermissionUtils.hasSelfPermissions(context, Manifest.permission.WRITE_CALENDAR)
    }

    /**
     * 日历读写权限是否都已授予
     *
     * 单个操作只需其一(查日历要 READ, 写事件要 WRITE), 但日程工具是「先查可写日历、再往里插事件」,
     * 所以两个都要有才认为可用 —— 只判其一会出现「能查到日历、插事件时抛 SecurityException」这种
     * 查不出原因的失败。
     *
     * @param context Context 上下文
     * @return Boolean 结果
     */
    fun hasCalendarPermission(context: Context?): Boolean =
        hasReadCalendarPermission(context) && hasWriteCalendarPermission(context)

    /**
     * 检查当前应用是否被忽略了电量优化
     *
     * @param context 上下文
     * @return 忽略结果
     */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager? ?: return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }
}