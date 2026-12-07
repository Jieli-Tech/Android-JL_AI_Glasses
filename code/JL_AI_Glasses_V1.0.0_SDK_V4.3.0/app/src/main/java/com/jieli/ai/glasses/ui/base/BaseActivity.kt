package com.jieli.ai.glasses.ui.base

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.addCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIAuthGate
import com.jieli.ai.glasses.ui.qrcode.QRCodeScanActivity
import com.jieli.ai.glasses.ui.widget.dialog.LoadingDialog
import com.jieli.ai.glasses.ui.widget.dialog.PermissionTipsDialog
import com.jieli.ai.glasses.ui.widget.dialog.TipsDialog
import com.jieli.ai.glasses.util.PermissionUtil
import com.jieli.ai.glasses.util.ToastUtil
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.ai.glasses.util.WebUrlUtil
import com.jieli.bluetooth.utils.JL_Log
import com.king.camera.scan.CameraScan
import java.lang.ref.WeakReference

/**
 * @author zqjasonZhong
 * @since 2023/3/9
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 基类Activity
 */
abstract class BaseActivity : AppCompatActivity() {
    protected val TAG = javaClass.simpleName

    companion object {
        /** 「市场里找到没」追问框的 tag */
        private const val APP_UPDATE_MARKET_ASK_TAG = "AppUpdateMarketAsk"

        /**
         * 当前处于前台的界面实例
         *
         * 用于没有 UI 上下文的调用方(如设备按键触发的 AI对话)拉起 AI 鉴权引导，
         * 只持有弱引用，避免泄漏。
         */
        private var topRef: WeakReference<BaseActivity>? = null

        /**
         * 取当前前台界面，App 退到后台或界面已销毁时返回 null
         */
        @JvmStatic
        fun top(): BaseActivity? = topRef?.get()?.takeIf {
            it.isValid && it.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }

        /**
         * 待处理的日历权限申请
         *
         * AI 对话的日程工具是**用到时才发现**没授权的（见 [requestCalendarPermission]），而那时
         * 用户可能整机在后台 —— 后台拉起系统权限弹窗会被系统拦掉。所以这里先记一笔账，等有界面回到
         * 前台（onResume）再补弹，用户才不会遇到「明明授权了却什么都没发生」。
         */
        private var pendingCalendarPermission = false

        /**
         * 请求日历权限（由 AIChatManager 在日程工具发现未授权时调用）
         *
         * 采用「**按需申请**」而不是「进页面/连上设备就预先要」：日历权限只服务 AI 对话里的日程工具，
         * 绝大多数用户不会用到，一进 App 就弹一个和当前操作无关的权限窗，用户更容易点拒绝 —— 而拒
         * 一次之后就很难再要回来。
         *
         * 有前台界面就立刻弹；App 在后台则只记账，等界面回到前台再弹。
         */
        @JvmStatic
        fun requestCalendarPermission() {
            val activity = top()
            if (null == activity) {
                // App 在后台: 弹不出来(系统会拦), 先记账, 等界面回到前台再弹
                pendingCalendarPermission = true
                return
            }
            activity.requestCalendarPermissionNow()
        }
    }


    /**
     * 自定义返回拦截器
     */
    var onBackPressedIntercept: (() -> Boolean)? = null

    /**
     * 加载弹窗
     *
     */
    private var loadingDialog: LoadingDialog? = null

    /**
     * 权限提示弹窗
     */
    private var permissionTipsDialog: PermissionTipsDialog? = null

    val isValid = !isFinishing && !isDestroyed

    /**
     * AI 鉴权引导弹窗(缺失/过期时提示用户扫码)
     */
    private var aiAuthDialog: TipsDialog? = null

    /**
     * 扫码通过后要继续执行的动作，只有在用户点确认后才赋值
     */
    private var aiAuthPending: (() -> Unit)? = null

    /**
     * 本次扫码对应的用途，用于校验扫到的认证信息是否覆盖该功能
     */
    private var aiAuthPurpose: AIAuthGate.Purpose? = null

    private val qrScanLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val purpose = aiAuthPurpose
            val pending = aiAuthPending
            aiAuthPurpose = null
            aiAuthPending = null
            val granted = null != purpose && result.resultCode == RESULT_OK
                    && AIAuthGate.handleScanResult(
                result.data?.getStringExtra(CameraScan.SCAN_RESULT), purpose
            )
            if (granted) {
                showTips(getString(R.string.add_auth_message_success))
                pending?.invoke()
            } else {
                showTips(getString(R.string.scan_code_tips))
            }
        }

    private val cameraPermissionLauncher: ActivityResultLauncher<String> =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            dismissPermissionTipsDialog()
            if (granted) {
                // 相机权限获取后立即拉起扫码页
                qrScanLauncher.launch(Intent(this, QRCodeScanActivity::class.java))
            } else {
                // 权限被拒，结束本次引导，由用户重新触发功能入口
                aiAuthPurpose = null
                aiAuthPending = null
                dismissAIAuthDialog()
                showTips(getString(R.string.camera_permission_denied_tips))
            }
        }

    /**
     * 日历权限申请（读、写一起要）
     *
     * 两个一起要而不是分两次：日程工具是「先查可写日历、再往里插事件/按窗口删」，少任何一个都做不成，
     * 分两次弹只会让用户多点一次。
     */
    private val calendarPermissionLauncher: ActivityResultLauncher<Array<String>> =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            dismissPermissionTipsDialog()
            if (result.values.all { it }) {
                // 授权即完成: 日历权限没有「下一步动作」要接 —— 它只服务于 AI 对话里的日程工具,
                // 用户此刻并没有在录日程。下一句「提醒我…」就能正常写进日历了。
                return@registerForActivityResult
            }
            // 拒绝了也能用 App: 只是日程工具会说一句「还没给我日历权限」。这里只做提示, 不阻断任何流程
            showTips(getString(R.string.tips_permission_denied, getString(R.string.calendar_permission)))
        }

    /**
     * 跳应用市场后、用户返回时的接收口（见 [openAppUpdate]）
     *
     * 用 ActivityResultLauncher 而不是 onResume：onResume 在切后台回来、弹别的对话框等场景也会触发，
     * 分不清"是不是刚从市场回来"；这个回调只在被启动的那个 Activity 结束时来一次。
     */
    private val appUpdateMarketLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            showAppUpdateMarketAsk()
        }

    /** 跳应用市场时记下的下载页地址（用户回答"没找到"时打开） */
    private var appUpdateDownloadPageUrl: String = ""

    /** 下载页地址缺失时的直装链接兜底 */
    private var appUpdateDownloadUrl: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this) {
            onBackPressed()
        }
        //递归注册: 业务弹窗多数挂在 childFragmentManager 上
        supportFragmentManager.registerFragmentLifecycleCallbacks(dialogLifecycleCallback, true)
    }

    override fun onResume() {
        super.onResume()
        topRef = WeakReference(this)
        // 后台期间攒下的日历权限申请(见 requestCalendarPermission): 回到前台补弹
        consumePendingCalendarPermission()
    }

    override fun onPause() {
        super.onPause()
        if (topRef?.get() === this) {
            topRef = null
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        //页面关闭的归因线索: 区分「用户关的」和「系统/配置变化收掉的」
        JL_Log.i(
            TAG, "onDestroy",
            "isFinishing : $isFinishing, isChangingConfigurations : $isChangingConfigurations"
        )
        if (topRef?.get() === this) {
            topRef = null
        }
        dismissLoading()
        dismissPermissionTipsDialog()
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    @SuppressLint("GestureBackNavigation")
    override fun onBackPressed() {
        if (onBackPressedIntercept?.invoke() == true) {
            return
        }
        super.onBackPressed()
    }

    override fun finish() {
        //页面被谁关掉的必须留痕: 否则日志里只剩系统侧一条 finish 记录, 看不出触发方
        JL_Log.d(TAG, "finish", callerStack())
        super.finish()
    }

    @Suppress("DEPRECATION")
    fun replaceFragment(
        containerId: Int,
        fragmentName: String?,
        bundle: Bundle? = null,
        isReplace: Boolean = false
    ): Boolean {
        if (fragmentName.isNullOrEmpty()) return false
        val fragment = supportFragmentManager.findFragmentByTag(fragmentName) ?: try {
            Class.forName(fragmentName).newInstance() as Fragment
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
        fragment?.let {
            val transaction = supportFragmentManager.beginTransaction()
            if (null != bundle) {
                it.arguments = bundle
            }
            if (isReplace) {
                //兼容Android 7.0以下，清除Fragment不完全的问题
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
                    for (f in supportFragmentManager.fragments) {
                        transaction.remove(f)
                    }
                }
                transaction.replace(containerId, it)
            } else {
                for (f in supportFragmentManager.fragments) {
                    transaction.hide(f)
                }
                if (!it.isAdded) {
                    transaction.add(containerId, it, fragmentName)
                    transaction.addToBackStack(null)
                }
                transaction.show(it)
            }
            transaction.commitAllowingStateLoss()
            return true
        }
        return false
    }

    protected fun removeFragment(fragment: Fragment?) {
        fragment?.let {
            val transaction = supportFragmentManager.beginTransaction()
            transaction.remove(it)
            if (supportFragmentManager.fragments.size >= 2) {
                for ((index, f) in supportFragmentManager.fragments.withIndex()) {
                    if (index == supportFragmentManager.fragments.size - 1 || f == fragment) continue
                    transaction.hide(f)
                }
            }
            transaction.commitAllowingStateLoss()
        }
    }

    protected fun showLoading(content: String? = null, isCancelable: Boolean = true) {
        dismissLoading()
        LoadingDialog.Builder().text(content).apply {
            cancelable = isCancelable
        }.build().also {
            loadingDialog = it
            it.show(supportFragmentManager, LoadingDialog::class.java.simpleName)
        }
    }

    protected fun dismissLoading() {
        loadingDialog?.let {
            if(it.isShow){
                it.dismiss()
            }
        }
        loadingDialog = null
    }

    protected fun showPermissionTipsDialog(content: String) {
        dismissPermissionTipsDialog()
        PermissionTipsDialog.Builder().tips(content)
            .build().also {
                permissionTipsDialog = it
                it.show(supportFragmentManager, PermissionTipsDialog::class.java.simpleName)
            }
    }

    protected fun dismissPermissionTipsDialog() {
        permissionTipsDialog?.let {
            if (it.isShow) {
                it.dismiss()
            }
        }
        permissionTipsDialog = null
    }

    /**
     * 取当前调用栈里 App 自己的帧(最多 6 层)
     *
     * 只留 com.jieli.ai.glasses 的帧: 系统帧对定位没价值, 还会把日志撑长
     */
    private fun callerStack(): String {
        return Throwable().stackTrace
            .filter { it.className.startsWith("com.jieli.ai.glasses") }
            .drop(1)
            .take(6)
            .joinToString(" <- ") { "${it.fileName}:${it.lineNumber} ${it.methodName}" }
    }

    /**
     * 立刻拉起日历权限申请（仅在有前台界面时调用，见 [requestCalendarPermission]）
     */
    private fun requestCalendarPermissionNow() {
        if (PermissionUtil.hasCalendarPermission(this)) return
        // 先弹一句说明再要系统权限: 用户刚说完「提醒我…」就看到系统弹窗, 这一步告诉他为什么
        showPermissionTipsDialog(getString(R.string.calendar_permission_desc))
        calendarPermissionLauncher.launch(
            arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        )
    }

    /**
     * 消费「待处理的日历权限申请」—— 回到前台时补弹
     *
     * 标记在**发起申请之前**清掉: 系统权限弹窗本身会引起 onPause/onResume, 不清掉会反复弹。
     */
    private fun consumePendingCalendarPermission() {
        if (!pendingCalendarPermission) return
        pendingCalendarPermission = false
        requestCalendarPermissionNow()
    }

    /* ===================================================
     * AI 鉴权拦截
     * =================================================== */

    /**
     * AI 服务鉴权拦截
     *
     * 鉴权有效时直接执行 [onGranted]；缺失或过期时弹出扫码认证引导，
     * 扫码成功并落库后再执行 [onGranted]。翻译、录音转写、AI对话等所有依赖
     * AI 云服务的能力入口都应经此方法，保证提示 UI 一致。
     *
     * 注意：扫码结果通过本界面的 [qrScanLauncher] 回投，界面重建会丢失 [aiAuthPending]，
     * 此时用户需要重新触发功能入口。
     *
     * @param purpose 当前用途，决定需要哪些认证分片
     * @param onGranted 鉴权通过后要继续执行的动作；会在提示弹窗关闭前执行，
     *                  其中只能用 commitAllowingStateLoss (现有的 Dialog 均已满足)
     */
    fun ensureAIAuth(purpose: AIAuthGate.Purpose, onGranted: () -> Unit) {
        if (!isValid) return
        val state = AIAuthGate.state(purpose)
        if (state == AIAuthGate.State.VALID) {
            onGranted()
            return
        }
        // 已在引导中(提示弹窗展示中或扫码页已拉起)，避免覆盖待执行的动作
        if (aiAuthDialog?.isShow == true || null != aiAuthPending) return
        dismissAIAuthDialog()
        val dialog = TipsDialog.Builder()
            .content(getString(AIAuthGate.contentRes(state)))
            .cancelBtn { _, _ -> }
            .confirmBtn { _, _ ->
                aiAuthPurpose = purpose
                aiAuthPending = onGranted
                requestCameraAndScan()
            }.build()
        aiAuthDialog = dialog
        dialog.show(supportFragmentManager, TipsDialog::class.java.simpleName)
    }

    /**
     * 拉起扫码页(必要时先申请相机权限)
     */
    private fun requestCameraAndScan() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            qrScanLauncher.launch(Intent(this, QRCodeScanActivity::class.java))
            return
        }
        showPermissionTipsDialog(getString(R.string.camera_permission_desc))
        // 已授权时该 launcher 会同步回调，因此 aiAuthPending 必须由调用方提前赋值
        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    private fun dismissAIAuthDialog() {
        aiAuthDialog?.let {
            if (it.isShow) {
                it.dismiss()
            }
        }
        aiAuthDialog = null
    }

    protected fun showTips(tips: String) {
        if (tips.isEmpty()) return
        ToastUtil.showTips(this, tips)
        JL_Log.d(TAG, tips)
    }

    /**
     * 跳转更新
     *
     * 跳应用市场，用户返回后追问"找到没"；设备上**没有市场客户端**时退到下载页。
     *
     * 为什么要追问：App **探测不了"市场里有没有这个应用"** —— `market://` 打得开只说明设备装了市场
     * 客户端，店里没上架时 Android 连错都不报，用户只会看到一句"找不到该应用"。让用户回答比猜可靠。
     *
     * @param downloadPageUrl 应用下载页地址（安装落地页，不含 API Key）
     * @param downloadUrl 下载页地址缺失时的直装链接兜底
     */
    fun openAppUpdate(downloadPageUrl: String, downloadUrl: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))
        // 先问一句"设备上有没有 App 能处理 market://"：launch() **不会**为"没有市场客户端"抛异常
        // （ActivityResultRegistry 会把 ActivityNotFoundException 吞掉、直接回一个 RESULT_CANCELED），
        // 不先判就会在没市场的设备上白弹一次"找到没"
        if (!canResolveMarket(intent)) {
            JL_Log.w(TAG, "openAppUpdate", "no app can handle market://, open download page.")
            openAppUpdateDownloadPage(downloadPageUrl, downloadUrl)
            return
        }
        appUpdateDownloadPageUrl = downloadPageUrl
        appUpdateDownloadUrl = downloadUrl
        try {
            appUpdateMarketLauncher.launch(intent)
        } catch (e: Exception) {
            JL_Log.w(TAG, "openAppUpdate", "launch market failed. ${e.message}")
            openAppUpdateDownloadPage(downloadPageUrl, downloadUrl)
        }
    }

    /**
     * 设备上有没有能处理 `market://` 的应用
     *
     * `resolveActivity` 自 API 33 起被标记废弃（换成带 `ResolveInfoFlags` 的重载），但那套要 minSdk 33，
     * 这里保留老写法。
     */
    @Suppress("DEPRECATION")
    private fun canResolveMarket(intent: Intent): Boolean =
        intent.resolveActivity(packageManager) != null

    /**
     * 从应用市场回来后追问「找到了吗」
     *
     * 允许返回键/点外部取消（TipsDialog 的 cancelable）—— 取消只是"不回答"，什么都不做。
     */
    private fun showAppUpdateMarketAsk() {
        TipsDialog.Builder()
            .apply { cancelable = true }
            .title(getString(R.string.app_new_version))
            .content(getString(R.string.update_market_found_ask, getString(R.string.app_name)))
            .confirmBtn(getString(R.string.update_market_not_found)) { _, _ ->
                openAppUpdateDownloadPage(appUpdateDownloadPageUrl, appUpdateDownloadUrl)
            }
            .cancelBtn(getString(R.string.update_market_found)) { _, _ ->
                // 找到了：用户在市场里装，这边收工
            }
            .build()
            .show(supportFragmentManager, APP_UPDATE_MARKET_ASK_TAG)
    }

    /**
     * 打开应用下载页
     *
     * 优先用安装落地页（给人看的网页，不含 API Key），缺这个字段时退到直装链接。
     */
    private fun openAppUpdateDownloadPage(downloadPageUrl: String, downloadUrl: String) {
        val uri = WebUrlUtil.toWebUri(downloadPageUrl.takeIf { it.isNotBlank() } ?: downloadUrl)
        if (null == uri) {
            // 服务端连落地页和直装地址都没给：用户侧表现为"点了没反应"，排查时先看这一行
            JL_Log.w(TAG, "openAppUpdateDownloadPage", "no url to open.")
            return
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, uri)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            // 打出实际打开的地址：「浏览器没跳到下载页」时要能一眼看出开的到底是哪个链接
            JL_Log.i(TAG, "openAppUpdateDownloadPage", "open $uri")
        } catch (e: Exception) {
            JL_Log.w(TAG, "openAppUpdateDownloadPage", "open failed. url=$uri, ${e.message}")
        }
    }

    protected fun setWindowStatus(isFullScreen: Boolean = false) {
        setWindowStatus(R.id.main, isFullScreen)
    }

    protected fun setWindowStatus(id: Int, isFullScreen: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            ViewUtil.setImmersiveStateBar(window, true)
        } else {
            ViewCompat.setOnApplyWindowInsetsListener(
                findViewById(id)
            ) { v, insets ->
                val statusBarInsets =
                    insets.getInsets(WindowInsetsCompat.Type.statusBars())
                v.setPadding(
                    statusBarInsets.left,
                    if (isFullScreen) 0 else statusBarInsets.top,
                    statusBarInsets.right,
                    statusBarInsets.bottom
                )
                insets
            }
        }
    }

    /**
     * 弹窗生命周期埋点
     *
     * 弹窗既不走 Activity 生命周期、也没有窗口级的应用日志, 出问题时日志里只剩系统侧的窗口增删
     * 记录, 还原不出「用户当时在做什么」。这里统一记一笔(含子 FragmentManager)。
     */
    private val dialogLifecycleCallback = object : FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentCreated(
            fm: FragmentManager,
            f: Fragment,
            savedInstanceState: Bundle?
        ) {
            if (f !is DialogFragment) return
            JL_Log.d(TAG, "onFragmentCreated", "dialog : ${f.javaClass.name}, tag : ${f.tag}")
        }

        override fun onFragmentDestroyed(fm: FragmentManager, f: Fragment) {
            if (f !is DialogFragment) return
            JL_Log.d(TAG, "onFragmentDestroyed", "dialog : ${f.javaClass.name}, tag : ${f.tag}")
        }
    }
}