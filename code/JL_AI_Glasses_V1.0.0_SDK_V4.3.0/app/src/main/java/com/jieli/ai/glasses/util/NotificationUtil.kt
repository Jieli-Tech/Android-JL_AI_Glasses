package com.jieli.ai.glasses.util

import android.app.ActivityManager
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.text.TextUtils
import androidx.activity.result.ActivityResultLauncher
import androidx.core.app.NotificationManagerCompat
import com.jieli.ai.glasses.data.model.device.DeviceSettings
import com.jieli.ai.glasses.service.ForegroundService
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.bluetooth.bean.message.MessageInfo
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import java.util.regex.Pattern

/**
 * NotificationUtil
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/28 19:05
 * note: 通知栏处理类
 */
object NotificationUtil {

    const val TAG = "NotificationUtil"

    /* ------------------------------------------------------------- *
     * 应用包名
     * ------------------------------------------------------------- */
    /**
     * 系统短信包名
     */
    const val PACKET_NAME_SMS = "com.android.mms"

    /**
     * 系统电话包名
     */
    const val PACKET_NAME_TELEPHONE = "com.android.phone"

    /**
     * 微信包名
     */
    const val PACKET_NAME_WECHAT = "com.tencent.mm"

    /**
     * QQ包名
     */
    const val PACKET_NAME_QQ = "com.tencent.mobileqq"

    /**
     * 钉钉包名
     */
    const val PACKAGE_NAME_DING_TALK = "com.alibaba.android.rimet"

    /**
     * 杰理AI眼镜包名
     */
    const val PACKET_NAME_JL_AI_GLASSES = "com.jieli.ai.glasses"

    /* ------------------------------------------------------------- *
     * 常量定义
     * ------------------------------------------------------------- */

    private const val ENABLED_NOTIFICATION_LISTENERS = "enabled_notification_listeners"

    const val ACTION_NOTIFICATION_LISTENER_SETTINGS =
        "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"

    /**
     * 通知服务是否已启用？
     * 验证通知监听器服务是否已启用。
     * 参考链接: https://github.com/kpbird/NotificationListenerService-Example/blob/master/NLSExample/src/main/java/com/kpbird/nlsexample/NLService.java
     *
     * @param context 上下文
     * @return 结果
     */
    fun isNotificationServiceEnabled(context: Context): Boolean {
        val flag =
            Settings.Secure.getString(context.contentResolver, ENABLED_NOTIFICATION_LISTENERS)
        if (flag.isNullOrEmpty()) return false
        flag.split(":").forEach {
            val cn = ComponentName.unflattenFromString(it)
            if (cn != null && cn.packageName == context.packageName) {
                return true
            }
        }
        return false
    }

    /**
     * 判断应用是否具有通知权限
     *
     * @param context 上下文
     * @return 结果
     */
    fun isNotificationEnable(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled()


    /**
     * 监听通知栏服务是否开启
     *
     * @return boolean 结果
     */
    @Suppress("DEPRECATION")
    fun isNotificationMonitorRunning(
        context: Context, componentName: ComponentName = ComponentName(
            context,
            ForegroundService::class.java
        )
    ): Boolean {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val runningServices = manager.getRunningServices(Int.MAX_VALUE) ?: return false
        for (service in runningServices) {
            if (service.service == componentName) {
                if (service.pid == Process.myPid()) {
                    return true
                }
            }
        }
        return false
    }

    /**
     * 是否允许同步应用
     *
     * @param mac 设备mac
     * @param packageName 应用包名
     * @return 结果
     */
    fun isAllowNotificationApp(mac: String?, packageName: String?): Boolean {
        if (null == packageName || null == mac) return false
        val settings: DeviceSettings? = ConfigKit.getInstance().getDeviceSettings(mac)
        if (null == settings || !settings.isSyncMessage) return false
        return settings.isValidApp(packageName)
    }


    /**
     * 开启通知监听服务界面
     *
     * @param context 上下文
     * @param launcher 请求
     */
    fun openNotificationListenerSettings(
        context: Context,
        launcher: ActivityResultLauncher<Intent>? = null
    ) {
        val intent = Intent(ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launcher?.launch(intent) ?: run {
            context.startActivity(intent)
        }
    }


    /**
     * 跳转到应用通知设置界面
     *
     * @param context 上下文
     * @param launcher 请求
     */
    fun openNotificationEnableSettings(
        context: Context,
        launcher: ActivityResultLauncher<Intent>? = null
    ) {
        val intent = Intent()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            intent.setAction(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        } else {
            intent.setAction(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            val uri = Uri.fromParts("package", context.packageName, null)
            intent.setData(uri)
        }
        launcher?.launch(intent) ?: run {
            context.startActivity(intent)
        }
    }


    /**
     * 通知包名转应用标识
     */
    fun packetName2AppFlag(packetName: String): Int = when (packetName) {
        PACKET_NAME_SMS -> MessageInfo.FLAG_SMS
        PACKET_NAME_WECHAT -> MessageInfo.FLAG_WECHAT
        PACKET_NAME_QQ -> MessageInfo.FLAG_QQ
        PACKAGE_NAME_DING_TALK -> MessageInfo.FLAG_DING_TALK
        else -> MessageInfo.FLAG_DEFAULT
    }

    /**
     * 转换为消息信息
     *
     * @param sbn 状态栏通知
     */
    fun convertMessageInfo(sbn: StatusBarNotification): MessageInfo? {
        val packageName = sbn.packageName
        val notification = sbn.notification
        val bundle = notification.extras ?: return null
        val title = bundle.getCharSequence(Notification.EXTRA_TITLE) //通知title
        val content = bundle.getCharSequence(Notification.EXTRA_TEXT) //通知内容
        var bigText: CharSequence? = null //长文本
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            bigText = bundle.getCharSequence(Notification.EXTRA_BIG_TEXT)
        }
        val subContent = bundle.getCharSequence(Notification.EXTRA_SUB_TEXT) //通知内容子内容
        val externalContent = bundle.getCharSequence(Notification.EXTRA_INFO_TEXT) //额外信息
        val tickerText = notification.tickerText
        val time = notification.`when`
        val flags = notification.flags
        var contentStr: String? = getStr(content)
        val bigString: String? = getStr(bigText)
        if (contentStr == null) {
            contentStr = bigString
        } else {
            if (null != bigString && bigString.length > contentStr.length) {
                contentStr = bigString
            }
        }
        if (contentStr == null) {
            contentStr = getStr(tickerText)
        }
        var category: String? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            category = notification.category
        }
        JL_Log.i(
            TAG, "convertMessageInfo", CommonUtil.formatString(
                "packageName : %s, title : %s," +
                        "\ncontent : %s\nsubContent : %s,\nexternalContent : %s\n, bigText: %s," +
                        "\ntickerText : %s\ntime : %s,\tcategory : %s,\tflags : %d",
                packageName,
                title,
                content,
                subContent,
                externalContent,
                bigText,
                tickerText,
                time,
                category,
                flags
            )
        )
        if (TextUtils.isEmpty(contentStr)) return null
        if (category == null || category == Notification.CATEGORY_MESSAGE) { //只关心通知信息
            contentStr = formatContent(packageName, contentStr ?: "")
            return MessageInfo(
                packageName, packetName2AppFlag(packageName),
                getStr(title), contentStr, time
            )
        }
        return null
    }

    private fun getStr(charSequence: CharSequence?): String? {
        if (charSequence == null) return null
        return charSequence.toString()
    }

    private fun formatContent(packageName: String?, content: String): String {
        var content = content
        if (null == packageName) return content
        if (PACKET_NAME_WECHAT == packageName) {
            val pattern = "(\\[)(.+?)(\\])(.+?):"
            val r = Pattern.compile(pattern)
            val m = r.matcher(content)
            if (m.find()) {
                val sub = m.group()
                content = content.substring(sub.length)
            }
        }
        return content
    }
}