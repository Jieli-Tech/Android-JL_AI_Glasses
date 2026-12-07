package com.jieli.ai.glasses.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.tool.view.ActivityManager
import com.jieli.ai.glasses.ui.MainActivity
import com.jieli.ai.glasses.util.NotificationUtil
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.impl.rcsp.charging_case.ChargingCaseOpImpl
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.JL_Log


/**
 * ForegroundService
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/15
 * note: 前台服务
 */
class ForegroundService : NotificationListenerService() {

    companion object {

        private const val TAG = "ForegroundService"

        /** 通知服务状态检查间隔（毫秒） */
        private const val CHECK_NOTIFICATION_INTERVAL = 3000L

        /** 前台服务通知渠道ID */
        const val CHANNEL_ID = "foreground_service"

        /** 前台服务通知ID */
        private const val FOREGROUND_NOTIFICATION_ID = 1

        /** 主动开始检测通知服务状态的Action */
        const val ACTION_CHECK_NOTIFICATION_SERVICE =
            "com.jieli.ai.glasses.action.CHECK_NOTIFICATION_SERVICE"

        /**
         * 停止前台服务
         *
         * @param context 上下文
         */
        @JvmStatic
        fun stop(context: Context) {
            val intent = Intent(context, ForegroundService::class.java)
            context.stopService(intent)
        }

        /**
         * 发送开始检测通知服务状态的消息
         *
         * @param context 上下文
         */
        @JvmStatic
        fun startCheckNotificationService(context: Context) {
            val intent = Intent(context, ForegroundService::class.java).apply {
                action = ACTION_CHECK_NOTIFICATION_SERVICE
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                e.printStackTrace()
                JL_Log.w(TAG, "startCheckNotificationService", "Exception : ${e.message}")
            }
        }
    }

    private val binder = LocalBinder()

    private val handler = Handler(Looper.getMainLooper())

    /** 定时检查通知服务是否启动的任务 */
    private val checkNotificationRunnable =
        Runnable { ensureNotificationListenerService(CHECK_NOTIFICATION_INTERVAL) }

    /**
     * RCSP控制器
     */
    var rcspController: RCSPController? = null
        private set

    inner class LocalBinder : Binder() {
        fun getService(): ForegroundService = this@ForegroundService
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        initRcspController()
        startForeground(FOREGROUND_NOTIFICATION_ID, buildForegroundNotification())
    }

    override fun onDestroy() {
        super.onDestroy()
        release()
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 仅在接收到开始检测通知服务状态的消息时，才启动定时检测
        if (intent?.action == ACTION_CHECK_NOTIFICATION_SERVICE) {
            ensureNotificationListenerService(CHECK_NOTIFICATION_INTERVAL)
        }
        return START_STICKY
    }


    override fun onListenerConnected() {
        super.onListenerConnected()
        JL_Log.i(TAG, "onListenerConnected", "Notification listening service is connected.")
        // 服务已连接，移除定时检查消息
        handler.removeCallbacks(checkNotificationRunnable)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        JL_Log.w(
            TAG,
            "onListenerDisconnected",
            "The notification listening service has been disconnected. Please try to rebind."
        )
        ensureNotificationListenerService()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn?.let {
            handleNotification(it, true)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn?.let {
            handleNotification(it, false)
        }
    }


    override fun onTimeout(startId: Int) {
        release()
        super.onTimeout(startId)
    }

    private fun release() {
        destroyRcspController()
        handler.removeCallbacks(checkNotificationRunnable)
        handler.removeCallbacksAndMessages(null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            stopForeground(true);
        }
        stopSelf()
    }

    /**
     * 更新前台通知栏内容
     *
     * @param title 标题，为 null 时不更新标题
     * @param content 内容，为 null 时不更新内容
     * @param targetClass 点击通知跳转的目标 Activity，为 null 时自动获取当前栈顶 Activity，无栈顶时默认使用 MainActivity
     */
    fun updateNotification(
        title: String? = null,
        content: String? = null,
        targetClass: Class<out Activity>? = ActivityManager.getInstance()
            .currentActivity?.javaClass
    ) {
        val notification = buildForegroundNotification(
            title = title ?: getString(R.string.app_name),
            content = content ?: getString(R.string.tips_app_running),
            targetClass = targetClass
        )
        val manager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            getSystemService(NotificationManager::class.java)
        } else {
            getSystemService(NOTIFICATION_SERVICE) as? NotificationManager
        }
        manager?.notify(FOREGROUND_NOTIFICATION_ID, notification)
    }


    private fun initRcspController() {
        if (!RCSPController.isInit()) return
        rcspController = RCSPController.getInstance()
    }

    private fun destroyRcspController() {
        if (!RCSPController.isInit()) return
        rcspController = null
    }

    /**
     * 确保通知监听服务已启用
     * - 不满足检测条件（无通知权限或无历史记录）：停止检测
     * - 已启用：仅维持定时检查
     * - 未启用：尝试重新绑定并启动定时检查
     */
    private fun ensureNotificationListenerService(delay: Long = 0L) {
        // 无通知权限或无历史记录时，不检测通知服务状态
        if (!shouldCheckNotificationService()) {
            handler.removeCallbacks(checkNotificationRunnable)
            return
        }
        val componentName = ComponentName(this, ForegroundService::class.java)
        if (NotificationUtil.isNotificationMonitorRunning(this, componentName)) {
            //服务已打开
            JL_Log.d(TAG, "ensureNotificationListenerService", "Service is running.")
            return
        }
        // 尝试重新绑定通知监听服务
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            requestRebind(componentName)
        } else {
            packageManager.setComponentEnabledSetting(
                componentName,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
            packageManager.setComponentEnabledSetting(
                componentName,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
        }

        // 启动定时检查通知服务状态
        handler.removeCallbacks(checkNotificationRunnable)
        handler.postDelayed(checkNotificationRunnable, delay)
    }

    /**
     * 是否需要检测通知服务状态
     * 需同时满足以下条件：
     * 1. 已授予通知权限
     * 2. 存在历史记录
     */
    private fun shouldCheckNotificationService(): Boolean {
        if (!NotificationUtil.isNotificationEnable(this@ForegroundService)
            || !NotificationUtil.isNotificationServiceEnabled(this@ForegroundService)) {
            JL_Log.d(
                TAG,
                "shouldCheckNotificationService",
                "Notification permission not granted, skip checking notification service."
            )
            return false
        }
        if (rcspController?.historyBluetoothDeviceList.isNullOrEmpty()) {
            JL_Log.d(
                TAG,
                "shouldCheckNotificationService",
                "No history record, skip checking notification service."
            )
            return false
        }
        return true
    }

    private fun handleNotification(sbn: StatusBarNotification, isPosted: Boolean) {
        val messageInfo = NotificationUtil.convertMessageInfo(sbn) ?: return
        val rcspOp = rcspController?.rcspOp ?: return
        rcspController?.usingDevice?.let { device ->
            rcspController?.getDeviceInfo(device)?.let { deviceInfo ->
                val mac = deviceInfo.edrAddr ?: device.address
                if (!NotificationUtil.isAllowNotificationApp(
                        mac, messageInfo.appPackageName
                    )
                ) return
                val chargingCaseOpImpl = ChargingCaseOpImpl.instance(rcspOp)
                val callback = object : OnRcspActionCallback<Boolean> {
                    override fun onSuccess(
                        device: BluetoothDevice?,
                        message: Boolean?
                    ) {
                        JL_Log.d(
                            TAG,
                            "handleNotification",
                            "device : ${
                                BluetoothUtil.printBtDeviceInfo(
                                    this@ForegroundService,
                                    device
                                )
                            }, isPosted : $isPosted, $messageInfo"
                        )
                    }

                    override fun onError(
                        device: BluetoothDevice?,
                        error: BaseError?
                    ) {
                        JL_Log.w(
                            TAG,
                            "handleNotification",
                            "device : ${
                                BluetoothUtil.printBtDeviceInfo(
                                    this@ForegroundService,
                                    device
                                )
                            }, isPosted : $isPosted, $messageInfo, \n error : $error"
                        )
                    }
                }
                if (isPosted) {
                    chargingCaseOpImpl.pushMessageInfo(device, messageInfo, callback)
                } else {
                    chargingCaseOpImpl.removeMessageInfo(device, messageInfo, callback)
                }
            }
        }
    }

    /**
     * 创建通知渠道
     */
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.post_notifications_permission),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.tips_post_notifications_permission)
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    /**
     * 构建前台服务通知
     *
     * @param title 标题，默认使用应用名
     * @param content 内容，默认使用运行提示
     * @param targetClass 点击通知后跳转的目标 Activity，为 null 时默认使用 MainActivity
     * @return 通知
     */
    private fun buildForegroundNotification(
        title: String = getString(R.string.app_name),
        content: String = getString(R.string.tips_app_running),
        targetClass: Class<out Activity>? = null
    ): Notification {
        val activityClass = targetClass ?: MainActivity::class.java
        val intent = Intent(this, activityClass).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            flags
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(content)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()
    }


}
