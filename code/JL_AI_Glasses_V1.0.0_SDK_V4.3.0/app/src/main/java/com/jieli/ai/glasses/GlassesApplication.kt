package com.jieli.ai.glasses

import android.app.Application
import android.content.Context
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.tool.device.RcspLinkGuard
import com.jieli.ai.glasses.tool.http.HttpManager
import com.jieli.ai.glasses.tool.http.UserConfigKit
import com.jieli.ai.glasses.tool.record.manager.RecordFileManager
import com.jieli.ai.glasses.tool.usb.UsbManager
import com.jieli.ai.glasses.tool.view.ActivityManager
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.login.LoginFragment
import com.jieli.ai.glasses.util.CrashLogUtil
import com.jieli.ai.glasses.util.CompatDiagUtil
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.bluetooth.bean.BluetoothOption
import com.jieli.bluetooth.constant.BluetoothConstant
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.utils.JL_Log
import com.king.wechat.qrcode.WeChatQRCodeDetector
import org.opencv.OpenCV
import java.io.File


/**
 * GlassesApplication
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/16
 * note: 应用主入口
 */
class GlassesApplication : Application() {


    companion object {

        /**
         * WeChatQRCode 模型缓存目录名（与库内 `MODEL_DIR` 一致）
         *
         * 库优先放在外部存储，外部不可用时退回 `filesDir/models`，App 侧必须先把这个
         * 兜底目录建出来（见 [initWeChatQrDetector]）。
         */
        private const val QR_MODEL_DIR = "models"

        lateinit var application: GlassesApplication
            private set
    }

    private var isShowLogin = false
    override fun onCreate() {
        super.onCreate()
        application = this

        ActivityManager.init(this)

        // 已经登录过（本地有 UID）的用户从进程启动就开日志：这类用户必然进过主界面、同意过隐私
        // 政策，而启动页/自动登录恰恰是最容易出问题又最难查的一段——日志原本要等 MainActivity
        // 的 initSDK 才开，启动页的问题只能靠 logcat，缓冲区一冲就没了。
        // 首次安装、退出登录后本地没有 UID，仍然保持「进了主界面才开日志」的原口径。
        //
        // 注意：enableLog 会顺带装上 SDK 的 CrashHandler（configureLog 内部会调 CrashHandler.init），
        // 所以 CrashLogUtil.install **不能**跟着提前——它必须排在 RCSPController.init 之后才能包住
        // 最终那个处理器（见 initSDK）。
        if (UserConfigKit.getInstance().getUserInfo().isValid) {
            enableLog(this)
        }

        HttpManager.init(this)
    }

    override fun onTerminate() {
        super.onTerminate()
        //关闭日志输出
        JL_Log.configureLog(this, false, false)
    }


    fun initSDK() {
        enableLog(this)
        initBluetoothCore(this)
        //崩溃兜底必须装在 SDK 初始化之后：SDK 的 CrashHandler 会吞掉未捕获异常并直接结束进程，
        //包一层才能把崩溃栈同步落盘(见 CrashLogUtil)
        CrashLogUtil.install(this)

        //USB 设备文件同步的监听要跟着 App 走，不能挂在相册页上；必须在 RCSPController.init 之后
        UsbManager.getInstance(this).init()
        //RCSP 静默链路兜底：连续超时说明链路已死，自动断开重连一次（蓝牙关闭后的假连接现场）
        RcspLinkGuard.init()

        // 仅 debug: 打印上次退出原因(含 Android 17 内存限制器的 MemoryLimiter 标记) +
        // 开启隐式 URI 授权检测。必须在 enableLog 之后, 否则日志打不出来。
        CompatDiagUtil.logRecentExitReasons(this)
        CompatDiagUtil.enableImplicitUriPermissionGrantCheck()

        //初始化OpenCV
        OpenCV.initOpenCV()
        //初始化WeChatQRCodeDetector
        initWeChatQrDetector()
        JL_Log.d("GlassesApplication", "APP Version : ${ViewUtil.getAppVersionName(applicationContext)}(${ViewUtil.getAppVersion(applicationContext)})")
    }

    fun enableLog(context: Context, isLog: Boolean = BuildConfig.DEBUG) {
        //日志路径的「外部不可用 → 内部 files/logcat」兜底已下沉到 SDK 的 JL_Log.createFilePath，
        //这里不再接管 setLogOutput：统一由 SDK 自己的文件线程写，避免两套写入者
        JL_Log.configureLog(context, isLog, isLog)
        val storageAvailable = FileUtil.isExternalStorageAvailable(context)
        com.jieli.jl_bt_ota.util.JL_Log.setLog(isLog)
        //OTA 库没有自己的落盘路径，把它的日志转给主 JL_Log 的 SDK 文件线程
        com.jieli.jl_bt_ota.util.JL_Log.setLogOutput { log ->
            JL_Log.addLogOutput(log)
        }
        JL_Log.i(
            "GlassesApplication", "enableLog",
            "external storage available=$storageAvailable, log=$isLog, " +
                    "dir=${JL_Log.getSaveLogPath(context)}"
        )
    }

    private fun initBluetoothCore(context: Context) {
        val option = BluetoothOption.createDefaultOption().apply {
            isUseMultiDevice = false
            isSkipNoNameDev = true
            isUseDeviceAuth = true
            isNeedChangeBleMtu = true
            mtu = BluetoothConstant.BLE_MTU_MAX
            bleScanMode = BluetoothConstant.SCAN_MODE_LOW_LATENCY
        }
        RCSPController.init(context, option)
    }

    /**
     * 初始化微信二维码检测器
     *
     * 库的模型目录优先外部存储，外部不可用时退回 `filesDir/models`；但它**只拼路径、
     * 不创建目录**，随后复制模型抛出的 `FileNotFoundException` 又被库内 catch 吞掉
     * （只打一条 LogX.e），检测器对象会一直保持 null —— 现场表现为相机扫码每一帧都
     * 抛 NPE、任何二维码都识别不了（Pixel 7 Pro 实测）。
     *
     * 所以这里先建好内部兜底目录，初始化后校验一次，失败则重试并留下日志。
     */
    private fun initWeChatQrDetector() {
        val fallbackDir = File(filesDir, QR_MODEL_DIR)
        fallbackDir.mkdirs()
        JL_Log.i(
            "GlassesApplication", "initWeChatQrDetector",
            "model dir=${fallbackDir.absolutePath}, exists=${fallbackDir.exists()}, " +
                    "externalAvailable=${FileUtil.isExternalStorageAvailable(this)}"
        )
        WeChatQRCodeDetector.init(this)
        if (isWeChatQrDetectorReady()) return
        JL_Log.e(
            "GlassesApplication", "initWeChatQrDetector",
            "detector init failed, retry after ensuring model dir"
        )
        fallbackDir.mkdirs()
        WeChatQRCodeDetector.init(this)
        if (!isWeChatQrDetectorReady()) {
            JL_Log.e(
                "GlassesApplication", "initWeChatQrDetector",
                "detector still unavailable, model files cannot be written"
            )
        }
    }

    /**
     * 库内检测器是否创建成功
     *
     * 库没有暴露初始化结果（内部失败只打 LogX），只能反射读 `sWeChatQRCode`。
     * 反射失败时返回 true：字段改名不代表检测器不可用，不能据此误报。
     */
    private fun isWeChatQrDetectorReady(): Boolean {
        return try {
            val field = WeChatQRCodeDetector::class.java.getDeclaredField("sWeChatQRCode")
            field.isAccessible = true
            field.get(null) != null
        } catch (e: Exception) {
            true
        }
    }

    /**
     * 是否正在退出登录(登录态失效)
     *
     * 给 MainActivity.onDestroy 判断「本次销毁是不是真的退出」用：退出登录要顺带结束进程，
     * 而内存回收、系统移除 task 引起的销毁不该杀进程。
     */
    fun isExitLogin(): Boolean = isShowLogin

    fun exitLogin() {
        if (isShowLogin) {
            return
        }
        isShowLogin = true
        //退出登录必须清干净用户态数据：不清的话换个账号登录会看到上一个账号的用户名/头像，
        //AI 鉴权 key 也还是上一任的。放在 popAllActivity 之前——MainActivity 销毁时可能直接
        //exitProcess，落盘要赶在那之前完成（这两个 clear 内部都走 commit）。
        UserConfigKit.getInstance().clearUserInfo()
        ConfigKit.getInstance().clearAIAuthMessage()
        //清掉上一个账号的录音用户目录：换账号后若在根就绪前发生查询，旧目录会参与
        //「无效记录清理」，把新账号/其他账号的库行按错路径删掉
        RecordFileManager.getInstance().refreshUserDirectory(null)
        ActivityManager.getInstance().popAllActivity()
        // 实现跳转到登录界面的逻辑
        CommonActivity.startActivity(this, LoginFragment::class.java.canonicalName)
    }
}