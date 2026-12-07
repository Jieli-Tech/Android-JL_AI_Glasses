package com.jieli.ai.glasses.util

import android.content.Context
import android.os.Build
import android.util.Log
import com.jieli.bluetooth.utils.JL_Log
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.exitProcess

/**
 * CrashLogUtil
 *
 * @author zqjasonZhong
 * @since 2026/10/12
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 未捕获异常兜底：先把崩溃栈同步落盘 + 进 logcat，再交回上层处理器
 *
 * SDK 的 CrashHandler 捕获异常后只把栈写进 App 日志文件（走 JL_Log 的异步队列），
 * 紧接着就 killProcess + System.exit(0)。结果是「闪退」在系统侧只剩一条
 * ApplicationExitInfo(reason=SIGNALED, desc=exit_self)，logcat 里没有 FATAL EXCEPTION，
 * 栈还可能因为进程被杀而来不及落盘 —— 拿到日志也无从下手。
 *
 * 这里在 SDK 之上再包一层：
 * 1. 栈同步写独立文件并 fsync（进程随后就被杀，不 fsync 会丢）；
 * 2. 走 android.util.Log 再打一遍，release 包关掉 JL_Log 控制台输出后也能在 logcat 留痕；
 * 3. 落盘后交回原处理器，退出行为与改动前完全一致。
 */
object CrashLogUtil {

    private const val TAG = "CrashLogUtil"

    /**
     * 外部存储不可用时崩溃日志的兜底目录名（挂在内部 `filesDir` 下）
     *
     * 「日志文件」页也会扫这个目录，否则现场最关键的崩溃栈反而看不到。
     */
    const val DIR_CRASH = "crash"

    /**
     * 崩溃日志文件名前缀
     */
    private const val FILE_PREFIX = "crash_app_"

    private val timeFormat = SimpleDateFormat("yyyyMMddHHmmss.SSS", Locale.ENGLISH)

    /**
     * 上层已安装的处理器（SDK 的 CrashHandler）
     */
    private var delegate: Thread.UncaughtExceptionHandler? = null

    private var appContext: Context? = null

    private var isInstalled = false

    /**
     * 安装兜底处理器
     *
     * 必须在 SDK 初始化（RCSPController.init → CrashHandler.init）之后调用，否则包不住 SDK 的处理器。
     * 重复调用无副作用。
     */
    fun install(context: Context) {
        if (isInstalled) return
        isInstalled = true
        appContext = context.applicationContext
        delegate = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(handler)
    }

    private fun handleException(thread: Thread, throwable: Throwable) {
        val content = buildCrashInfo(thread, throwable)
        // 用系统 Log 而不是 JL_Log：崩溃路径要尽量少依赖（JL_Log 落盘走异步队列），
        // 且 release 包下 JL_Log 的控制台输出是关的，只有 Log.e 能进 logcat
        Log.e(TAG, content)
        writeCrashFile(content)
        val target = delegate
        if (target != null) {
            target.uncaughtException(thread, throwable)
        } else {
            // 正常到不了这里：系统在 RuntimeInit 里装了默认处理器，SDK 又把它换成了自己的。
            // 真出现（处理器被外部置空）就按结束进程处理，避免异常被吞后进程半死不活。
            exitProcess(0)
        }
    }

    private fun buildCrashInfo(thread: Thread, throwable: Throwable): String {
        val writer = StringWriter()
        PrintWriter(writer).use { printer ->
            printer.println("time : ${timeFormat.format(Date())}")
            printer.println("thread : ${thread.name}")
            printer.println(
                "device : ${Build.MANUFACTURER} ${Build.MODEL}, " +
                        "Android ${Build.VERSION.RELEASE}(API ${Build.VERSION.SDK_INT})"
            )
            printer.println("--------------- stack ----------------")
            throwable.printStackTrace(printer)
        }
        return writer.toString()
    }

    private fun writeCrashFile(content: String) {
        val context = appContext ?: return
        val dir = resolveCrashDir(context) ?: return
        try {
            val file = File(dir, FILE_PREFIX + timeFormat.format(Date()) + ".txt")
            FileOutputStream(file, true).use { output ->
                output.write(content.toByteArray())
                output.flush()
                // 紧接着 SDK 处理器就会杀进程，不 fsync 崩溃栈会跟着进程一起丢
                output.fd.sync()
            }
        } catch (e: Exception) {
            Log.e(TAG, "writeCrashFile failed : ${e.message}")
        }
    }

    private fun resolveCrashDir(context: Context): File? {
        // 优先放 JL_Log 的日志目录：测试同学在「日志文件」页能直接看到并下载这个文件
        val dir = JL_Log.getSaveLogPath(context)?.let { File(it) }
            // 外部存储不可用时（vold 重启等）退回内部目录，保证一定写得下来
            ?: File(context.filesDir, DIR_CRASH)
        if (!dir.exists() && !dir.mkdirs()) return null
        return dir
    }

    /**
     * 兜底处理器
     */
    private val handler = Thread.UncaughtExceptionHandler { thread, throwable ->
        handleException(thread, throwable)
    }
}
