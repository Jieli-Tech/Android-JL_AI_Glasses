package com.jieli.ai.glasses.tool.usb

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager as AndroidUsbManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import androidx.core.content.ContextCompat
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.tool.usb.bean.UsbFileInfo
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.ai.glasses.util.MediaStoreUtil
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.device.pc_slave.PCSlaveOnlineState
import com.jieli.bluetooth.constant.AttrAndFunCode
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspCallback
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspEventListener
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.JL_Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.jahnen.libaums.core.UsbMassStorageDevice
import me.jahnen.libaums.core.fs.FileSystem
import me.jahnen.libaums.core.fs.UsbFile
import me.jahnen.libaums.core.fs.UsbFileStreamFactory
import me.jahnen.libaums.core.usb.UsbCommunication
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.util.Locale

/**
 * UsbManager
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/9/28 14:43
 * note: USB 设备文件同步管理器（单例）
 *
 * 设备进入 PC 从机模式并插上 OTG 后，眼镜会以 U 盘的形式暴露录像/照片。本类负责：
 * 监听 USB 上下线与 RCSP 的 PC 从机状态 → 建立 USB 通讯并算出未同步的文件 → 等用户勾选 → 执行同步；
 * 一旦离开「PC 从机模式 + USB 在线」就关闭通讯、清掉缓存。
 *
 * 对外报两个**互相独立**的状态，别混用：
 * - [galleryUsbReadableMLD]：相册页口径，能不能读盘（要求 PC 从机模式）；
 * - [usbOnlineMLD]：眼镜页口径，那盏「USB 在线」灯（不要求模式）。
 *
 * 两者都从同一批原始输入（固件上报的主机在位 + 系统侧的 USB 在位）出发，但加工规则不同，
 * 各自有独立的判据函数 [canBeActive] / [isUsbOnline]。
 *
 * 这些能力原先散在 GalleryVM（libaums 拷贝、冲突握手）与 GalleryFragment（USB 广播、权限申请、
 * VID/PID 匹配）里，被页面生命周期绑死——页面不在就感知不到 USB，MainActivity 还得反过来按索引
 * 强转回 Fragment 读状态。收成单例后相册页退化为纯展示层。
 *
 * **线程约定**：RCSP 回调与 BroadcastReceiver.onReceive 都在主线程投递，因此除 [isUsbActive]、
 * [isSyncing] 两个供跨线程读取的 `@Volatile` 标志外，所有状态字段只在主线程读写；IO 协程只通过
 * [mainHandler] 把结果投回主线程，不直接碰这些字段。
 *
 * 注意类名与 `android.hardware.usb.UsbManager` 撞名，本文件内用 import 别名区分；别为了「消歧」
 * 把它改名——它在 `tool/usb/` 下的这个名字才是对外语义。
 */
class UsbManager private constructor(private val context: Context) {

    companion object {

        private const val TAG = "UsbManager"

        /**
         * USB 权限申请结果的广播（需与 [tryToRequestPermission] 里的 Intent action 一致）
         */
        private const val ACTION_USB_PERMISSION = "com.jieli.ai.glasses.USB_PERMISSION"

        private const val MANIFEST_FILE_NAME = ".sync_manifest.json"

        /**
         * 拷贝缓冲区：1MB 直接内存，兼顾吞吐与「拔盘后多久能停下」
         */
        private const val COPY_BUFFER_SIZE = 1024 * 1024

        /**
         * 同步完成/失败后回到空闲的延时
         *
         * 状态是粘性的，不回退的话页面重建会反复弹出同一个「已完成」提示。
         */
        private const val IDLE_RESET_DELAY_MS = 2_000L

        /**
         * 等固件通知 PC 从机在线状态的超时
         *
         * 眼镜页的灯只认固件上报的在线状态，而固件在 U 盘上下线后未必主动推（实测拔线后可能一直停在
         * 「在线」）。系统侧看到匹配的 U 盘上下线后等这么久，没等到推送就主动查一次。
         * 设备正常回显在 400ms 内（实测下发到回显 386ms），取值要盖得住 USB 重新枚举。
         */
        private const val ONLINE_STATE_SYNC_TIMEOUT_MS = 3_000L

        /**
         * 拔盘后重查在线状态的时间点（相对拔盘时刻）
         *
         * 固件退出 PC 从机模式时只推 `CUR_MODE_TYPE`、**不推** `PC_SLAVE_ONLINE_STATE`，而且它自己那个
         * 值也要过一阵才变 0。只在广播后查一次会停在旧值上，表现为眼镜页的 U 盘图标一直亮、必须切一次
         * Tab 才灭（切 Tab 会实时查一次）。
         *
         * 只兜 20s：再往后固件仍报在线的话，问题在设备侧（现场见过 89s 才变 0），App 这边
         * 反复问也没有意义，等固件在退出从机/拔盘时补推离线状态。
         */
        private val DETACH_RESYNC_AT_MS = longArrayOf(3_000L, 8_000L, 15_000L, 20_000L)

        /**
         * 等系统把 U 盘卷挂载完的上限
         *
         * vold 只在 FAT 带脏位时跑 fsck，时长取决于盘的容量与脏的程度：现场见过 >6s 还没完的
         * （17:39 那次 6s 超时后误报「读取设备文件失败」，重新插拔后 2.4s 就挂好了），更早还见过
         * 跑 16s 以上的。宁可让「查询中」多转几秒，也不能把正常盘误判成读取失败。
         */
        private const val VOLUME_SETTLE_TIMEOUT_MS = 30_000L

        /**
         * 一直看不到新的可移动卷时，等多久就按「系统不暴露卷」放行
         *
         * vold 建卷约 1s（实测插上到 disk add 1s），取值盖得住它；再久就是拿不到信息，
         * 不能因为这个门禁把导入卡死。
         */
        private const val VOLUME_DISCOVERY_GRACE_MS = 2_000L

        /**
         * 轮询系统卷状态与「已挂载后仍稳定」的观察时长
         *
         * 后者用于排除挂载过程中的瞬时状态，别一看到 MOUNTED 就立刻下手；取值只留观察一次
         * 轮询的余量，别让用户在已经很慢的 fsck 之后再白等一截。
         */
        private const val VOLUME_POLL_INTERVAL_MS = 100L
        private const val VOLUME_SETTLE_STABLE_MS = 200L

        /**
         * 卷检查超时后自动重试的间隔
         *
         * 现场（2026-10-30 华为 nova6）：vold 对盘跑 fsck 用了 30s+，门禁超时放弃后**4 秒**卷就
         * mounted 了，用户手动点一次重试 207ms 就通过。既然只差几秒，就别把这件事丢给用户。
         * 只重试一轮：两轮仍等不到就是 vold 真卡住了，继续转圈没有意义。
         */
        private const val VOLUME_CHECK_RETRY_DELAY_MS = 2_000L

        /**
         * 打开设备失败后的重试次数与间隔
         *
         * 华为 nova6/nova7 现场实测：init 连续 6.8s（libaums 自己的重试节奏）后抛
         * `MAX_RECOVERY_ATTEMPTS`，而这期间系统**没有**发 DETACH——内核 usb-storage 还占着接口，
         * App 的 SCSI 命令与系统挂载/媒体扫描的 I/O 争用同一端点。等一会儿重来往往就能过，
         * 直接报「读取失败」只会让用户以为必须拔插。
         *
         * 次数不宜多：一次失败固定耗 6.8s，重试两次最坏会让「查询中」转 20s 以上。
         */
        private const val DEVICE_INIT_RETRY_LIMIT = 2
        private const val DEVICE_INIT_RETRY_DELAY_MS = 1_000L

        /**
         * 查询循环里隔多少个文件自查一次取消
         *
         * 每个候选文件都要读一次文件头，属于阻塞 USB IO；不查的话拔盘后仍会对着空设备逐个撞超时
         * （现场留下 1004 条 `device is closed`）。
         */
        private const val CANCEL_CHECK_INTERVAL = 64

        /**
         * 读文件头判类型要用的字节数
         *
         * 最远要到 offset 8~11：avi/webp 都是 `RIFF` 容器，得靠 offset 8 的子类型才分得开，
         * ISO BMFF（mp4/mov/3gp）的 `ftyp` 则在 offset 4。
         */
        private const val MEDIA_HEADER_SIZE = 12

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: UsbManager? = null

        fun isInit(): Boolean = instance != null

        /**
         * 当前是否正在同步
         *
         * 供 MainActivity 拦截 Tab 切换用；实例未创建时按「没有同步」处理。
         * 只在 [UsbSyncState.Syncing] 期间为 true —— 等用户勾选的那段时间不算，允许切走。
         */
        fun isSyncing(): Boolean = instance?.isSyncing == true

        fun getInstance(context: Context): UsbManager =
            instance ?: synchronized(UsbManager::class) {
                instance ?: UsbManager(context.applicationContext).also { instance = it }
            }

        /**
         * 构造同步错误
         *
         * 统一走 SDK 的 [ErrorCode] 子码，描述由 `code2Msg` 自动填。收敛成一个入口是为了让
         * 「哪种失败对应哪个子码」一眼可见，别在各调用点各写各的。
         */
        /**
         * 手机外部存储不可用（App 自定义子码）
         *
         * SDK 的 [ErrorCode] 没有对应项，借用 IO 异常会在相册页显示成「读取失败」，
         * 把「手机存储不可用」说成「设备文件读不出来」。用一个只在 App 内部流转的
         * 负数子码，让界面能给出准确文案。
         */
        const val SUB_ERR_STORAGE_UNAVAILABLE = -10001

        private fun fail(subCode: Int, code: Int = ErrorCode.ERR_FILE_OP): BaseError =
            BaseError(code, subCode)

        private fun failStorageUnavailable(): BaseError =
            BaseError(ErrorCode.ERR_FILE_OP, SUB_ERR_STORAGE_UNAVAILABLE, "external storage unavailable")
    }

    /**
     * 同步状态（粘性，相册页重建后据此恢复现场）
     */
    private val _syncStateMLD = MutableLiveData<UsbSyncState>(UsbSyncState.Idle)
    val syncStateMLD: LiveData<UsbSyncState> = _syncStateMLD

    /**
     * **相册页口径**：能不能读盘（PC 从机模式 + 固件报主机在位 + 枚举到 VID/PID 匹配的 U 盘）
     *
     * 判据是**现枚举**的结果，所以「能不能读」永远和系统实际情况一致。相册页据此显示 USB 栏、
     * 决定下拉与 Import 能不能用。
     *
     * 与眼镜页那盏灯的 [usbOnlineMLD] 是**两套独立口径**，别互相借用：这边要求设备处于 PC 从机
     * 模式（蓝牙模式下根本读不到盘），那边恰恰不能要求。
     */
    private val _galleryUsbReadableMLD = MutableLiveData(false)
    val galleryUsbReadableMLD: LiveData<Boolean> = _galleryUsbReadableMLD

    /**
     * **眼镜页口径**：USB 在线那盏灯（固件报主机在位 + 本机认到过那个盘）
     *
     * 刻意**不含设备模式**。切出相册页会把设备切回蓝牙模式，但线还插着、固件也照旧上报在线
     * （实测切回蓝牙模式后仍推 `PC_SLAVE_ONLINE_STATE=1`），此时眼镜页的灯不该灭——它表达的是
     * 「可以用 U 盘导文件」，用户看到灯亮就会去相册页。
     *
     * 但**必须叠上「本机认到过那个盘」**：固件那个值只说明 USB 口有连接，眼镜作 host 插 U 盘、
     * 或用 USB 线连别的手机，它同样报在线，而那时本机根本读不到盘。注意这与「当下能不能枚举到」
     * 不同——设备退出 PC 从机模式后系统侧就看不到了，所以用「曾经认到过」而不是现枚举。
     *
     * 判据见 [isUsbOnline]，与 [galleryUsbReadableMLD] 是两套独立口径。
     */
    private val _usbOnlineMLD = MutableLiveData(false)
    val usbOnlineMLD: LiveData<Boolean> = _usbOnlineMLD

    @Volatile
    var isSyncing: Boolean = false
        private set

    /**
     * 懒取而不是在构造时取
     *
     * `RCSPController.getInstance()` 在 `RCSPController.init` 之前会抛异常，而 [getInstance] 可能被
     * 更早的代码（比如解除配对时的缓存复位）调到；推迟到真正用的时候再取，构造就永远安全。
     */
    private val rcspController: RCSPController by lazy { RCSPController.getInstance()!! }

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * 单例与 App 同生命周期，不需要取消；子任务各自可取消
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var isInited = false

    /**
     * 是否已建立 USB 通讯（主线程写，IO 协程读，故 @Volatile）
     */
    @Volatile
    private var isUsbActive = false

    /**
     * 本轮激活是否由用户手动点 Import 触发
     *
     * 手动触发时「没有未同步文件」要给用户明确反馈，自动触发时应当安静——同一个查询走两种收尾。
     */
    private var isManualQuery = false

    /**
     * 固件上报的「USB 主机在位」（原始值）
     *
     * 两个页面的口径都从它出发，但**加工方式不同**：眼镜页还要叠上「本机是否认到过这个盘」
     * （见 [isUsbOnline]），相册页要叠上「设备处于 PC 从机模式」（见 [canBeActive]）。所以这里存
     * 原始值、不按模式加工。
     *
     * 只按「设备在不在/连没连」清零：切出相册页会把设备切回蓝牙模式，但线还插着、固件也照旧上报在线。
     */
    private var isUsbHostOnline = false

    /**
     * 本机是否**曾经**枚举到眼镜那个盘（VID/PID 匹配）
     *
     * 固件报的「USB 主机在位」只说明眼镜的 USB 口被**某台**主机连着——插 U 盘（眼镜作 host）、
     * 或用 USB 线连别的手机（主机不是本机）都会报在线，而这两种情况本机根本读不到盘。只有本机
     * 枚举到过这个盘，才能确认 USB 主机就是本机。
     *
     * **不因 USB 断开而清**：设备退出 PC 从机模式会让系统发 DETACH，但线还插着、固件也照旧报
     * 在线，清了就会把灯误灭（曾经就是这么错的）。只在固件报离线 / 蓝牙断开 / 切换设备时清，
     * 见 [clearUsbOnlineState]。
     */
    private var hasEnumeratedTarget = false

    /**
     * 拔盘重查走到第几档（对应 [DETACH_RESYNC_AT_MS]）
     */
    private var detachResyncStep = 0

    /**
     * 本次 USB 上线时刻系统里已有的可移动卷 ID
     *
     * 用差集把「这次插上的眼镜盘」从 SD 卡等旧卷里筛出来，否则会拿一个早就挂好的卷当就绪。
     * 必须赶在 vold 建卷之前取，所以挂在 ATTACH 广播里；冷启动拿不到 ATTACH 时为空集，
     * 差集里会多出已挂载的卷，门禁只是多等一个稳定窗口，不会误判。
     */
    private var usbVolumeBaseline: Set<String> = emptySet()

    /**
     * 本次激活是否已经成功占用过盘
     *
     * 占用之后 vold 会把系统卷销毁（内核 usb-storage 已被摘掉），后续刷新查询再等「新出现的卷」
     * 只会白等 [VOLUME_DISCOVERY_GRACE_MS]——实测下拉重查/点 Import 每次多卡 2s。此时 fsck
     * 窗口早就过去了，门禁可以直接跳过。
     */
    private var volumeClaimed = false

    /**
     * 本次激活是否已因「卷检查超时」自动重试过一轮
     *
     * 只给一轮：vold 的 fsck 慢是一回事，彻底卡住是另一回事，后者不能让「查询中」无限转下去。
     * 新一次激活（[onBecameActive]）时复位。
     */
    private var volumeCheckRetried = false

    /**
     * 待用户勾选的文件（主线程独占）
     */
    private var pendingFiles: List<UsbFileInfo> = emptyList()

    /**
     * 文件名 -> 设备端句柄，仅拷贝时用
     *
     * 句柄在设备关闭后即失效，所以每次激活都重建，[onBecameInactive] 里清空。
     */
    private val sourceMap = mutableMapOf<String, UsbFile>()

    private var activeDevice: UsbMassStorageDevice? = null

    private var fileSystem: FileSystem? = null

    private var localDir: File? = null

    private var manifest: SyncManifest? = null

    private var queryJob: Job? = null

    private var syncJob: Job? = null

    /**
     * 相册页当前是否可见
     *
     * 由相册页在 onResume/onPause 推过来，而不是反过来去查页面——`tool/` 不该依赖 `ui/`。
     */
    private var isGalleryVisible = false

    /**
     * 是否有一次被推迟的权限申请
     *
     * 申请权限会拉起系统的授权界面，App 在后台时发起会被系统拦截，因此推迟到相册页可见时再发。
     */
    private var pendingPermissionRequest = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_USB_PERMISSION -> {
                    val granted =
                        intent.getBooleanExtra(AndroidUsbManager.EXTRA_PERMISSION_GRANTED, false)
                    JL_Log.i(TAG, "onReceive", "usb permission granted=$granted")
                    if (granted) {
                        pendingPermissionRequest = false
                        activeDevice?.let { startQuery(it, manual = isManualQuery) }
                    } else {
                        pendingPermissionRequest = false
                        publish(UsbSyncState.Failed(fail(ErrorCode.SUB_ERR_NO_PERMISSION, ErrorCode.ERR_COMMON)))
                    }
                }

                //上下线只影响相册口径的现枚举结果（能不能读盘）；眼镜灯另外记一笔「本机认到过」
                AndroidUsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    JL_Log.i(TAG, "onReceive", "usb device attached")
                    //盘又插回来了，上一轮的拔盘补查作废
                    mainHandler.removeCallbacks(detachResyncRunnable)
                    markTargetEnumerated(intent)
                    armVolumeBaseline(intent)
                    reevaluate()
                    scheduleOnlineStateSync(intent)
                }

                AndroidUsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    JL_Log.w(TAG, "onReceive", "usb device detached")
                    reevaluate()
                    scheduleDetachResync(intent)
                }
            }
        }
    }

    private val rcspEventListener = object : OnRcspEventListener() {

        override fun onPCSlaveOnlineStateChange(
            device: BluetoothDevice?,
            state: PCSlaveOnlineState?
        ) {
            super.onPCSlaveOnlineStateChange(device, state)
            if (!isUsingDevice(device)) return
            JL_Log.i(TAG, "onPCSlaveOnlineStateChange", "state=$state")
            //固件自己把状态报上来了，[scheduleOnlineStateSync] 起的兜底同步不必再跑
            mainHandler.removeCallbacks(forceSyncOnlineStateRunnable)
            applyUsbHostOnline(state?.isOnline == true)
            reevaluate()
        }

        override fun onDeviceModeChange(device: BluetoothDevice?, mode: Int) {
            super.onDeviceModeChange(device, mode)
            if (!isUsingDevice(device)) return
            JL_Log.i(TAG, "onDeviceModeChange", "mode=$mode")
            //模式刚变化时设备信息里的在线状态可能还没跟上，主动刷一次
            refreshUsbHostState()
        }
    }

    private val rcspCallback = object : OnRcspCallback() {

        override fun onConnectStateChange(device: BluetoothDevice?, status: Int) {
            super.onConnectStateChange(device, status)
            if (!isUsingDevice(device)) return
            if (status == StateCode.CONNECTION_OK) {
                refreshUsbHostState()
            } else {
                //蓝牙断开：USB 通讯必须一起收掉，否则会留下悬空的 U 盘句柄
                clearUsbOnlineState()
                reevaluate()
            }
        }

        override fun onRcspInit(device: BluetoothDevice?, code: Int) {
            super.onRcspInit(device, code)
            if (!isUsingDevice(device)) return
            refreshUsbHostState()
        }

        override fun onSwitchConnectedDevice(device: BluetoothDevice?) {
            super.onSwitchConnectedDevice(device)
            clearUsbOnlineState()
            reevaluate()
            refreshUsbHostState()
        }
    }

    /**
     * 把 [UsbSyncState.Completed] 收回 [UsbSyncState.Idle]
     *
     * 「已完成」是转瞬即逝的收尾提示，而状态是粘性的，不收回去页面每次重建都会重放一遍提示。
     * [UsbSyncState.Failed] **不**回收：它需要带着「重试」入口留在界面上，等用户处理。
     */
    private val idleResetRunnable = Runnable {
        if (_syncStateMLD.value is UsbSyncState.Completed) {
            publish(UsbSyncState.Idle)
        }
    }

    /**
     * 「固件没跟上」的强制同步（见 [ONLINE_STATE_SYNC_TIMEOUT_MS]）
     *
     * 由 [scheduleOnlineStateSync] 上膛，固件自己推了状态（[onPCSlaveOnlineStateChange]）就撤掉。
     */
    private val forceSyncOnlineStateRunnable = Runnable {
        JL_Log.w(
            TAG, "forceSyncOnlineState",
            "no PC slave state update in ${ONLINE_STATE_SYNC_TIMEOUT_MS}ms, sync it."
        )
        syncOnlineStateFromDevice()
    }

    /**
     * 拔盘后的补查（见 [DETACH_RESYNC_AT_MS]）
     *
     * 每档只做一件事：仍然认为在线就再问一次设备。设备回离线后 [isUsbHostOnline] 变 false，
     * 后面几档直接收工，不会再打扰它。
     */
    private val detachResyncRunnable: Runnable = object : Runnable {
        override fun run() {
            if (!isUsbHostOnline) return
            JL_Log.d(TAG, "detachResync", "re-query online state, step=$detachResyncStep")
            syncOnlineStateFromDevice()
            detachResyncStep++
            if (detachResyncStep < DETACH_RESYNC_AT_MS.size) {
                mainHandler.postDelayed(
                    this,
                    DETACH_RESYNC_AT_MS[detachResyncStep] - DETACH_RESYNC_AT_MS[detachResyncStep - 1]
                )
            }
        }
    }

    /**
     * 初始化：注册 USB 广播与 RCSP 监听
     *
     * 必须在 `RCSPController.init` 之后调用（构造函数里的 `getInstance()!!` 会抛异常）。
     * 由 `GlassesApplication.initSDK()` 调用，而 `initSDK()` 在每次 `MainActivity.onCreate` 都会跑，
     * 所以本方法必须幂等。
     */
    fun init() {
        if (isInited) return
        isInited = true
        registerUsbReceiver()
        rcspController.registerOnRcspCallback(rcspCallback)
        rcspController.registerOnRcspEventListener(rcspEventListener)
        //冷启动兜底：设备可能在本 App 启动前就到位了，不会再有任何变化回调，主动同步一次在线状态
        refreshUsbHostState()
    }

    /**
     * 相册页可见性变化（由相册页在 onResume/onPause 推送）
     *
     * 用于补发之前因 App 在后台而推迟的权限申请，顺带借这个低频时机重新判定一次——
     * 设备/线材在页面不可见期间插拔过、而广播又漏投时，这里是唯一的自愈机会。
     */
    fun setGalleryVisible(visible: Boolean) {
        mainHandler.post {
            isGalleryVisible = visible
            if (visible && pendingPermissionRequest && isUsbActive) {
                tryToRequestPermission()
            }
            //reevaluate 会碰 rcspController，必须等 init() 之后（RCSPController.init 之前取实例会抛）
            if (visible && isInited) reevaluate()
        }
    }

    /**
     * 主动核实「设备端 USB 主机在位」（OTG 是否插着）后回调
     *
     * 相册页进出这类一次性决策必须用实时值：设备信息里的在线状态是设备上次上报的缓存，而设备在
     * 蓝牙模式下不回报离线，缓存会一直停在 true。相册页进出是低频动作，多一次查询换正确性划算。
     *
     * 注意它回答的是「OTG 主机在位」，与「U 盘可用」不是一回事——后者还要看模式与系统枚举，
     * 见 [canBeActive]。
     *
     * @param callback 结果在主线程回调；设备未连接或查询失败一律回调 false
     */
    fun checkPcSlaveHostOnline(callback: (Boolean) -> Unit) {
        assertMainThread()
        val device = rcspController.usingDevice
        if (device == null || !rcspController.isDeviceConnected(device)) {
            callback(false)
            return
        }
        rcspController.syncOnlineState(device, object : OnRcspActionCallback<Boolean> {
            override fun onSuccess(device: BluetoothDevice?, message: Boolean?) {
                val online = device != null &&
                        rcspController.getDeviceInfo(device)?.pcSlaveOnlineState?.isOnline == true
                callback(online)
            }

            override fun onError(device: BluetoothDevice?, error: BaseError?) {
                JL_Log.e(TAG, "checkPcSlaveHostOnline", "fail to sync online state: $error")
                callback(false)
            }
        })
    }

    /**
     * 请求同步（顶部 Import 按钮）
     *
     * 重新枚举设备文件并走「等用户勾选」的流程；若已有查询/同步在跑则忽略，避免重复枚举与重复弹窗。
     * 若上次查询的结果还在等用户勾选，直接重新展示那份列表，不必再读一次盘。
     */
    fun requestSync() {
        assertMainThread()
        if (queryJob?.isActive == true || syncJob?.isActive == true) {
            JL_Log.w(TAG, "requestSync", "previous job still running, ignore")
            return
        }
        val current = _syncStateMLD.value
        if (current is UsbSyncState.AwaitingSelection) {
            publish(current)
            return
        }
        val device = activeDevice
        if (!isUsbActive || device == null) {
            //上一轮失败时 [onQueryFailed] 已经把激活态收掉（closeDevice + isUsbActive=false），
            //不重新枚举激活的话，重试按钮永远只能得到「存储离线」。刻意只在用户手动点击时重来：
            //失败后自动重来会在同一块盘上无限打转（现场 3 次 init 全失败，拔插一次才好）。
            val reenumerated = findTargetDevice()
            if (reenumerated == null) {
                JL_Log.w(TAG, "requestSync", "usb is not active, ignore")
                publish(UsbSyncState.Failed(fail(ErrorCode.SUB_ERR_STORAGE_OFFLINE)))
                return
            }
            JL_Log.i(TAG, "requestSync", "reactivate usb device for manual retry")
            //手动触发要保留 manual=true，否则查询成功后按「自动查询」安静收尾，用户点了按钮却
            //什么反馈都没有
            isManualQuery = true
            volumeCheckRetried = false
            onBecameActive(reenumerated)
            return
        }
        if (!hasUsbPermission(device)) {
            //手动点击时允许重新申请一次
            pendingPermissionRequest = true
            tryToRequestPermission()
            return
        }
        startQuery(device, manual = true)
    }

    /**
     * 执行同步（多选弹窗确认后调用）
     *
     * @param files 用户勾选的文件，必须是 [UsbSyncState.AwaitingSelection] 里给出过的
     */
    fun syncFiles(files: List<UsbFileInfo>) {
        assertMainThread()
        if (syncJob?.isActive == true) {
            JL_Log.w(TAG, "syncFiles", "sync already running, ignore")
            return
        }
        val fs = fileSystem
        val dir = localDir
        val mf = manifest
        if (!isUsbActive || fs == null || dir == null || mf == null) {
            JL_Log.w(TAG, "syncFiles", "usb is not active, ignore")
            publish(UsbSyncState.Failed(fail(ErrorCode.SUB_ERR_STORAGE_OFFLINE)))
            return
        }
        //只认本次查询给出过的文件，避免调用方塞进任意文件名
        val sources = files.mapNotNull { info -> sourceMap[info.name]?.let { info to it } }
        if (sources.isEmpty()) {
            publish(UsbSyncState.Completed(emptyList()))
            return
        }
        isSyncing = true
        publish(UsbSyncState.Syncing(0, sources.size))
        //参数快照：IO 协程不再读主线程状态
        syncJob = scope.launch { syncToLocal(fs, dir, mf, sources) }
    }

    /**
     * 取消当前操作
     *
     * 同步中则中止拷贝（残缺文件由拷贝流程自己删掉），等用户勾选则收起弹窗；两种情况都回到空闲。
     * 不会删除已同步好的文件，也不会动清单。
     */
    fun cancelSync() {
        assertMainThread()
        JL_Log.i(TAG, "cancelSync", "isSyncing=$isSyncing, state=${_syncStateMLD.value}")
        syncJob?.cancel()
        syncJob = null
        isSyncing = false
        pendingFiles = emptyList()
        publish(UsbSyncState.Idle)
    }

    /**
     * 设备变化（解除配对 / 切换设备）时复位
     *
     * 清单文件随设备目录由 `DeviceDataCleaner` 清掉，但内存里的待同步列表、句柄与目录是上一台
     * 设备的，必须一起丢掉，否则下一台设备会继承上一台的缓存。
     */
    fun resetForDeviceChange() {
        mainHandler.post {
            cancelSync()
            pendingPermissionRequest = false
            isManualQuery = false
            //上一台设备排下的兜底同步别落到新设备头上
            mainHandler.removeCallbacks(forceSyncOnlineStateRunnable)
            //上一台设备的 USB 状态一并归零，别让新设备继承「本机认到过」
            clearUsbOnlineState()
        }
    }

    private fun assertMainThread() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            //状态字段是主线程独占的，越线程写会静默产生错乱，这里主动暴露出来
            throw IllegalStateException("UsbManager state must be touched on the main thread")
        }
    }

    private fun publish(state: UsbSyncState) {
        assertMainThread()
        if (state !is UsbSyncState.Syncing) {
            isSyncing = false
        }
        _syncStateMLD.value = state
        mainHandler.removeCallbacks(idleResetRunnable)
        if (state is UsbSyncState.Completed) {
            mainHandler.postDelayed(idleResetRunnable, IDLE_RESET_DELAY_MS)
        }
    }

    /**
     * 重新判定是否该建立/关闭 USB 通讯
     *
     * 所有输入（USB 上下线、PC 从机状态、蓝牙连接、权限）最终都汇到这里，保证状态迁移只有一条路径。
     * 「盘在不在」由 [findTargetDevice] 现枚举，所以漏掉一次广播不会把状态卡死——下一个输入就能纠正回来。
     *
     * 两个页面的口径在这里各算各的：眼镜页看 [isUsbOnline]，相册页看 [canBeActive] + 枚举，
     * 别把一边的规则混进另一边。
     */
    private fun reevaluate() {
        assertMainThread()
        val device = if (canBeActive()) findTargetDevice() else null
        //枚举到了说明本机确实认到了这个盘，补上「本机认到过」：冷启动/重连时盘可能早就插好，
        //不会有 ATTACH 广播来置它。**只置位不清零**，清零只发生在设备侧报离线时（见 [clearUsbOnlineState]）。
        if (device != null) {
            hasEnumeratedTarget = true
        }
        _usbOnlineMLD.value = isUsbOnline()
        _galleryUsbReadableMLD.value = device != null
        when {
            device == null && isUsbActive -> onBecameInactive()
            device != null && !isUsbActive -> onBecameActive(device)
            //已在激活态：设备句柄不变，什么都不用做（重复 init 会失败）
        }
    }

    /**
     * **眼镜页口径**的判据：固件报 USB 主机在位 + 本机认到过那个盘
     *
     * 刻意**不看设备模式**（理由见 [usbOnlineMLD]）。第二个条件不能省：固件那个值只表达「USB 口
     * 有连接」，眼镜作 host 插 U 盘、或用 USB 线连别的手机都会报，只有本机枚举到过才说明对面就是本机。
     *
     * 也不能改成「当下枚举得到」：设备退出 PC 从机模式时系统侧就什么都看不到了，而线还插着。曾经用
     * USB 上下线广播的 latch 做这件事，但在 DETACH 时清了它，切出相册页就把灯打灭且无法自愈（与
     * [canBeActive] 注释里那段相册侧的历史同源）；现在这个标志不因 DETACH 而清。
     */
    private fun isUsbOnline(): Boolean = isUsbHostOnline && hasEnumeratedTarget

    /**
     * 按设备侧的结论更新在线状态
     *
     * 报离线时把 [hasEnumeratedTarget] 一起清（理由见 [clearUsbOnlineState]）。这条规则出现在多处
     * （固件推送、读缓存、主动查询），收敛在这里免得漏。
     */
    private fun applyUsbHostOnline(online: Boolean) {
        if (online) {
            isUsbHostOnline = true
        } else {
            clearUsbOnlineState()
        }
    }

    /**
     * 设备侧的在线状态归零
     *
     * [hasEnumeratedTarget] 必须跟 [isUsbHostOnline] 一起清：固件都说不在线了，之后眼镜作 host
     * 插 U 盘、或被别的手机连，都不该再让本机这盏灯亮起来。
     *
     * **查询失败不走这里**：一次查询失败不代表线拔了，清了「本机认到过」会让之后固件报在线也点不亮
     * （那之后没有新的 ATTACH 广播来重建它）。
     */
    private fun clearUsbOnlineState() {
        isUsbHostOnline = false
        hasEnumeratedTarget = false
    }

    /**
     * **相册页口径**的判据：是否满足建立 USB 通讯的前提
     *
     * 与改造前 GalleryFragment.checkUsbImportFileEnv 的口径一致：蓝牙连着、设备处于 PC 从机模式、
     * 且固件报 USB 主机在位。**「系统里到底有没有盘」不在这里判**，交给 [findTargetDevice] 的枚举
     * ——它才是唯一可信的来源。曾经把「收没收到 USB 上线广播」存成一个 latch 放进来当门禁，结果广播
     * 一旦漏投（或 attach 发生在接收器注册之前），latch 就永久为 false：设备再怎么上报「PC 从机在线」
     * 也进不了激活态，相册页连 USB 栏都不显示，用户只能看到「读不到 U 盘」，且没有任何手动入口能救。
     */
    private fun canBeActive(): Boolean {
        val device = rcspController.usingDevice ?: return false
        if (!rcspController.isDeviceConnected(device)) return false
        if (rcspController.getWorkMode(device) != AttrAndFunCode.SYS_INFO_FUNCTION_PC_SLAVE.toInt()) {
            return false
        }
        return isUsbHostOnline
    }

    /**
     * 找到与设备信息 VID/PID 匹配的 U 盘
     *
     * 不能像改造前那样直接取 `deviceList[0]`：同时插着多个 U 盘时会拷错设备。VID/PID 为 0 表示
     * 设备信息还没填充，此时不匹配（宁可不同步，也不要拷错盘）。
     *
     * 找不到时的日志刻意带上系统认到的**全部** USB 设备数：这是区分「主机侧压根没枚举到盘」与
     * 「枚举到了但不是 U 盘」的唯一线索——「就是读不到 U 盘」的现场只能靠它定性。
     */
    private fun findTargetDevice(): UsbMassStorageDevice? {
        val device = rcspController.usingDevice ?: return null
        val deviceInfo = rcspController.getDeviceInfo(device) ?: return null
        val vid = deviceInfo.usbVid
        val pid = deviceInfo.usbPid
        if (vid == 0 || pid == 0) {
            JL_Log.w(TAG, "findTargetDevice", "invalid vid/pid, skip. vid=$vid, pid=$pid")
            return null
        }
        val list = findMassStorageDevices()
        val target = list.firstOrNull {
            it.usbDevice.vendorId == vid && it.usbDevice.productId == pid
        }
        if (target == null) {
            JL_Log.w(
                TAG, "findTargetDevice",
                "no matched usb device. validVid=0x${vid.toString(16)}, validPid=0x${pid.toString(16)}" +
                        ", usbDeviceCount=${list.size}, allUsbDeviceCount=${allUsbDeviceCount()}"
            )
        }
        return target
    }

    /**
     * 系统当前认到的 USB 设备总数（不分类型）
     *
     * 0 表示主机侧压根没枚举到任何设备，问题在设备/线材而不在 App 的匹配逻辑。
     */
    private fun allUsbDeviceCount(): Int = try {
        androidUsbManager().deviceList.size
    } catch (e: Exception) {
        JL_Log.e(TAG, "allUsbDeviceCount", "query failed: $e")
        -1
    }

    /**
     * libaums 的 `getMassStorageDevices(Context)` 返回的是数组而不是 List
     */
    private fun findMassStorageDevices(): Array<UsbMassStorageDevice> = try {
        UsbMassStorageDevice.getMassStorageDevices(context)
    } catch (e: Exception) {
        JL_Log.e(TAG, "findMassStorageDevices", "query failed: $e")
        emptyArray()
    }

    private fun onBecameActive(device: UsbMassStorageDevice) {
        assertMainThread()
        JL_Log.i(TAG, "onBecameActive", "usb device : ${describe(device.usbDevice)}")
        isUsbActive = true
        activeDevice = device
        //新一次激活（可能是重新插拔）：上一轮占用的盘已经随断开消失，门禁要重新生效
        volumeClaimed = false
        volumeCheckRetried = false
        if (hasUsbPermission(device)) {
            startQuery(device, manual = isManualQuery)
        } else {
            pendingPermissionRequest = true
            tryToRequestPermission()
        }
    }

    /**
     * 关闭 USB 通讯并清缓存
     *
     * 顺序很重要：先落 [isUsbActive] 再取消任务、关闭设备。正在读盘的那个 1MB 分块读不可中断，
     * 先置标志能让它在返回后按「拔盘」正常收尾，而不是继续傻读；同时**不能**在主线程 join
     * 拷贝协程，否则会 ANR。
     */
    private fun onBecameInactive() {
        assertMainThread()
        //任务还在跑就说明是「中途掉线」（拔盘 / 链路断开），此时要告诉用户；正常收尾（比如同步完
        //切走 Tab）时任务已经结束，安静回到空闲即可
        val wasBusy = isSyncing || queryJob?.isActive == true || syncJob?.isActive == true
        JL_Log.i(TAG, "onBecameInactive", "wasBusy=$wasBusy, pending=${pendingFiles.size}")
        isUsbActive = false
        queryJob?.cancel()
        queryJob = null
        syncJob?.cancel()
        syncJob = null
        isSyncing = false
        closeDevice()
        clearCache()
        publish(
            if (wasBusy) UsbSyncState.Failed(fail(ErrorCode.SUB_ERR_STORAGE_OFFLINE))
            else UsbSyncState.Idle
        )
    }

    private fun closeDevice() {
        activeDevice?.let {
            try {
                it.close()
            } catch (e: Exception) {
                JL_Log.e(TAG, "closeDevice", "fail to close usb device: $e")
            }
        }
        activeDevice = null
    }

    /**
     * 清除缓存
     *
     * 只清内存里的查询结果与句柄：本地已同步的文件、已同步清单、相册目录都不动。
     */
    private fun clearCache() {
        pendingFiles = emptyList()
        sourceMap.clear()
        fileSystem = null
        localDir = null
        manifest = null
        isManualQuery = false
    }

    private fun hasUsbPermission(device: UsbMassStorageDevice): Boolean = try {
        androidUsbManager().hasPermission(device.usbDevice)
    } catch (e: Exception) {
        JL_Log.e(TAG, "hasUsbPermission", "query failed: $e")
        false
    }

    /**
     * 申请 USB 权限
     *
     * 系统授权界面只有在 App 处于前台时才拉得起来，所以后台时只记一笔，等
     * [setGalleryVisible] 报可见时再补发。
     */
    private fun tryToRequestPermission() {
        assertMainThread()
        val device = activeDevice ?: return
        if (!isGalleryVisible) {
            JL_Log.i(TAG, "tryToRequestPermission", "gallery not visible, defer permission request")
            return
        }
        pendingPermissionRequest = false
        try {
            val intent = Intent(ACTION_USB_PERMISSION).setPackage(context.packageName)
            //API 31+ 要求显式声明可变性；这里必须可变——系统要往里面回填授权结果
            val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val pendingIntent = PendingIntent.getBroadcast(context, 0, intent, flags)
            JL_Log.i(TAG, "tryToRequestPermission", "request permission for ${describe(device.usbDevice)}")
            androidUsbManager().requestPermission(device.usbDevice, pendingIntent)
        } catch (e: Exception) {
            JL_Log.e(TAG, "tryToRequestPermission", "fail to request permission: $e")
            publish(UsbSyncState.Failed(fail(ErrorCode.SUB_ERR_NO_PERMISSION, ErrorCode.ERR_COMMON)))
        }
    }

    private fun androidUsbManager(): AndroidUsbManager =
        context.getSystemService(Context.USB_SERVICE) as AndroidUsbManager

    private fun startQuery(device: UsbMassStorageDevice, manual: Boolean) {
        assertMainThread()
        //权限回调、USB 重新上线、用户点导入三条路都汇到这里，已有任务在跑就必须忽略。
        //实测（2026-10-30 华为 nova6）一次导入曾起过两个 queryDeviceFiles：权限广播回调直接
        //startQuery，绕过了 requestSync 的防重，两个协程同时 init 同一台设备，一个报
        //"deviceConnection is null!"、另一个报 MAX_RECOVERY_ATTEMPTS。
        if (queryJob?.isActive == true || syncJob?.isActive == true) {
            JL_Log.w(TAG, "startQuery", "previous job still running, ignore. manual=$manual")
            return
        }
        JL_Log.i(TAG, "startQuery", "manual=$manual, device=${describe(device.usbDevice)}")
        isManualQuery = manual
        pendingFiles = emptyList()
        sourceMap.clear()
        publish(UsbSyncState.Querying)
        //已占用过盘：fsck 窗口已过，系统卷也被 vold 销毁了，再等门禁只会白等一个 discovery grace
        val volumeBaseline = if (volumeClaimed) null else usbVolumeBaseline
        queryJob = scope.launch { queryDeviceFiles(device, manual, volumeBaseline) }
    }

    /**
     * 打开设备并算出未同步的文件（IO 线程）
     *
     * @param volumeBaseline 见 [usbVolumeBaseline]，由 [startQuery] 在主线程取好传入；
     *                       null 表示本次激活已经占用过盘，不需要再等系统挂载
     */
    private suspend fun queryDeviceFiles(
        device: UsbMassStorageDevice,
        manual: Boolean,
        volumeBaseline: Set<String>?,
    ) {
        try {
            //先等系统把盘挂完再抢接口：vold 正在 fsck 时被抽走块设备会 SIGBUS，详见门禁的注释
            if (volumeBaseline != null && !awaitSystemVolumeSettled(volumeBaseline)) {
                post { onQueryBlockedByVolumeCheck() }
                return
            }
            currentCoroutineContext().ensureActive()
            val opened = openDeviceWithRetry(device)
            if (opened == null) {
                post { onQueryFailed(fail(ErrorCode.SUB_ERR_IO_EXCEPTION, ErrorCode.ERR_OTHER)) }
                return
            }
            //占用成功：内核 usb-storage 已被摘掉，本次激活后续查询不必再等门禁
            post { volumeClaimed = true }
            val partitions = opened.partitions
            if (partitions.isEmpty()) {
                post { onQueryFailed(fail(ErrorCode.SUB_ERR_FILE_STORAGE_NOT_MATCH)) }
                return
            }
            //固定用第一个分区，与固件一致
            val fs = partitions[0].fileSystem
            val mediaDir = fs.rootDirectory.listFiles().firstOrNull {
                it.isDirectory && it.name.equals(FileUtil.DIR_DEVICE_MEDIA, ignoreCase = true)
            }
            if (mediaDir == null) {
                JL_Log.w(TAG, "queryDeviceFiles", "not found device media dir")
                post { onQueryFailed(fail(ErrorCode.SUB_ERR_NOT_FOUND_DATA)) }
                return
            }

            val usbFiles = listSyncableMediaFiles(mediaDir)
            JL_Log.i(TAG, "queryDeviceFiles", "device media file count=${usbFiles.size}")

            //目录要解析一次后整个激活周期复用：createFunctionFolder 会按「当前」设备取 mac，
            //中途切设备会导致前后指向不同目录
            val galleryDirPath = FileUtil.createFunctionFolder(context, null, FileUtil.DIR_GALLERY)
            if (galleryDirPath.isEmpty()) {
                // 空路径继续往下走会拿 File("") 当落点：清单与文件都落到进程工作目录，
                // 拷贝必然失败，用户还看不到真实原因
                JL_Log.e(
                    TAG, "queryDeviceFiles",
                    "gallery dir is empty, businessAvailable=${FileUtil.isBusinessStorageAvailable(context)}, " +
                            "externalAvailable=${FileUtil.isExternalStorageAvailable(context)}"
                )
                val error = if (FileUtil.isBusinessStorageAvailable(context)) {
                    fail(ErrorCode.SUB_ERR_NOT_FOUND_DATA)
                } else {
                    failStorageUnavailable()
                }
                post { onQueryFailed(error) }
                return
            }
            val dir = File(galleryDirPath)
            val mf = SyncManifest(File(dir, MANIFEST_FILE_NAME)).also { it.load() }

            // 按修改时间倒序：设备端 listFiles() 给的是 FAT 目录项顺序（既不按名字也不按时间），直接
            // 交给界面会让人以为排序坏了。与相册列表「新的在前」一致，勾选弹窗与拷贝顺序都跟着它走
            val infos = usbFiles.map {
                UsbFileInfo(name = it.name, size = it.length, lastModified = it.lastModified())
            }.sortedByDescending { it.lastModified }
            val unsynced = SyncPlanner.pickUnsyncedAndRecord(infos, dir, mf)
            mf.save()
            JL_Log.i(TAG, "queryDeviceFiles", "unsynced count=${unsynced.size}, manual=$manual")

            val sources = usbFiles.associateBy { it.name }
            post { onQuerySuccess(fs, dir, mf, unsynced, sources, manual) }
        } catch (e: CancellationException) {
            JL_Log.i(TAG, "queryDeviceFiles", "cancelled")
            throw e
        } catch (e: Exception) {
            JL_Log.e(TAG, "queryDeviceFiles", "failed: $e")
            post { onQueryFailed(fail(ErrorCode.SUB_ERR_NOT_FOUND_DATA)) }
        }
    }

    /**
     * 等系统把这轮插入的 U 盘卷挂载完（含 vold 的 fsck）再占用接口
     *
     * 为什么必须等：libaums 的 `claimInterface(iface, true)` 会把内核 usb-storage 从这块盘上摘掉，
     * 块设备随即消失。若此刻 vold 正在对它跑 fsck，vold 会在「卷被移除」路径上 SIGBUS；重启后它
     * 清理 /storage/emulated/0/Android/data，会把持有该目录打开文件的进程（含本 App 的日志文件）
     * 一起 SIGINT——现场表现为 App 无异常栈、无 saved state 地消失。实测「不进相册查询就不崩、
     * 一查询就崩」，这个窗口是 App 唯一控得住的变量。
     *
     * 判据是**差集**：ATTACH 时刻快照之外新出现的可移动卷进入 MOUNTED 并稳定
     * [VOLUME_SETTLE_STABLE_MS]。超时仍能看到它（还卡在 checking）就返回 false，本轮查询放弃；
     * 完全看不到新卷（ROM 不向 App 暴露 U 盘卷）时按原行为放行，不能因为等不到信息把导入卡死。
     *
     * @param baseline 见 [usbVolumeBaseline]；由 [startQuery] 在主线程取好传入
     * @return true 可以占用接口；false 系统还在检查这块盘，应放弃本轮查询
     */
    private suspend fun awaitSystemVolumeSettled(baseline: Set<String>): Boolean {
        val startAt = SystemClock.elapsedRealtime()
        val deadline = startAt + VOLUME_SETTLE_TIMEOUT_MS
        var sawTargetVolume = false
        var mountedAt = 0L
        var lastState = ""
        while (SystemClock.elapsedRealtime() < deadline) {
            val volumes = currentUsbVolumes(baseline)
            val state = volumes.joinToString(",") { "${it.volumeKey()}:${it.state}" }
            if (state != lastState) {
                lastState = state
                JL_Log.i(
                    TAG, "awaitSystemVolumeSettled",
                    "volumes=[$state], elapsed=${SystemClock.elapsedRealtime() - startAt}ms"
                )
            }
            //只认「挂着」和「正在检查」两种：UNMOUNTED/EJECTING 之类与 fsck 无关的旧卷不能把门禁卡住
            val pending = volumes.filter { it.isMounted() || it.isChecking() }
            if (pending.isEmpty()) {
                //既可能是 vold 还没建卷，也可能是这个 ROM 压根不列 U 盘卷：观察一小段仍为空就放行
                if (!sawTargetVolume &&
                    SystemClock.elapsedRealtime() - startAt >= VOLUME_DISCOVERY_GRACE_MS
                ) {
                    JL_Log.w(TAG, "awaitSystemVolumeSettled", "no removable volume visible, skip waiting")
                    return true
                }
                mountedAt = 0L
            } else {
                sawTargetVolume = true
                if (pending.all { it.isMounted() }) {
                    if (mountedAt == 0L) {
                        mountedAt = SystemClock.elapsedRealtime()
                    } else if (SystemClock.elapsedRealtime() - mountedAt >= VOLUME_SETTLE_STABLE_MS) {
                        JL_Log.i(
                            TAG, "awaitSystemVolumeSettled",
                            "ready, state=[$state], elapsed=${SystemClock.elapsedRealtime() - startAt}ms"
                        )
                        return true
                    }
                } else {
                    mountedAt = 0L
                }
            }
            delay(VOLUME_POLL_INTERVAL_MS)
        }
        if (!sawTargetVolume) {
            JL_Log.w(TAG, "awaitSystemVolumeSettled", "timeout without volume, skip waiting")
            return true
        }
        JL_Log.w(TAG, "awaitSystemVolumeSettled", "system volume still not ready, state=[$lastState]")
        return false
    }

    /**
     * 当前系统里可见、且不在基线里的可移动卷
     *
     * 拿不到（ROM 限制/API 异常）时返回空表，与「还没建卷」同样处理。
     */
    private fun currentUsbVolumes(baseline: Set<String>): List<StorageVolume> = try {
        context.getSystemService(StorageManager::class.java)
            ?.storageVolumes
            ?.filter { it.isRemovable && !it.isPrimary && it.volumeKey() !in baseline }
            ?: emptyList()
    } catch (e: Exception) {
        JL_Log.w(TAG, "currentUsbVolumes", "query failed: $e")
        emptyList()
    }

    /**
     * 卷的稳定标识
     *
     * `StorageVolume` 不暴露 `getId()`（那是系统 API），用 FAT 卷 UUID 兜底到用户可见名称；
     * 只要求同一次插拔周期内稳定，不要求跨设备唯一。
     */
    private fun StorageVolume.volumeKey(): String = uuid ?: getDescription(context)

    private fun StorageVolume.isMounted(): Boolean =
        state == Environment.MEDIA_MOUNTED || state == Environment.MEDIA_MOUNTED_READ_ONLY

    /**
     * vold 正在对这块卷做挂载检查（含 fsck）
     *
     * 这就是不能抢接口的窗口：期间块设备被抽走会让 vold SIGBUS。
     */
    private fun StorageVolume.isChecking(): Boolean = state == Environment.MEDIA_CHECKING

    /**
     * 列出设备端可同步的媒体文件
     *
     * 每个候选文件都要读一次文件头（[isSyncableMediaFile] → [readMediaHeader]），上千个文件就是上千
     * 次阻塞 USB 读；拔盘时 `queryJob.cancel()` 只能打断可取消挂起点，bulk transfer 不会立刻返回。
     * 所以隔 [CANCEL_CHECK_INTERVAL] 个自查一次，让「设备已经没了」尽快收场。
     */
    private suspend fun listSyncableMediaFiles(mediaDir: UsbFile): List<UsbFile> {
        val candidates = mediaDir.listFiles()
        val result = ArrayList<UsbFile>(candidates.size)
        for ((index, file) in candidates.withIndex()) {
            if (index % CANCEL_CHECK_INTERVAL == 0) currentCoroutineContext().ensureActive()
            if (isSyncableMediaFile(file)) result.add(file)
        }
        currentCoroutineContext().ensureActive()
        return result
    }

    private fun onQuerySuccess(
        fs: FileSystem,
        dir: File,
        mf: SyncManifest,
        unsynced: List<UsbFileInfo>,
        sources: Map<String, UsbFile>,
        manual: Boolean,
    ) {
        assertMainThread()
        if (!isUsbActive) return //查询期间拔盘/切模式了，结果作废
        fileSystem = fs
        localDir = dir
        manifest = mf
        sourceMap.clear()
        sourceMap.putAll(sources)
        pendingFiles = unsynced
        when {
            unsynced.isNotEmpty() -> publish(UsbSyncState.AwaitingSelection(unsynced))
            //自动触发时「没有新文件」是常态，安静收尾；手动点击才需要给用户一个交代
            manual -> publish(UsbSyncState.Completed(emptyList()))
            else -> publish(UsbSyncState.Idle)
        }
    }

    private fun onQueryFailed(error: BaseError) {
        assertMainThread()
        JL_Log.e(TAG, "onQueryFailed", "error=$error")
        //先判「盘还在不在」再关设备：close() 会释放接口，内核 usb-storage 重新绑定后设备会短暂
        //从系统里消失，关完再判恒为 false，失败提示栏（用户唯一的重试入口）就会被一起收掉。
        val stillEnumerated = findTargetDevice() != null
        closeDevice()
        isUsbActive = false
        //可读口径表达的是「系统里能不能枚举到这个盘」，查询失败不代表枚举不到。盘还在就保持 true，
        //让相册页把失败文案 + 重试按钮留在界面上（否则用户只能拔插）；真拔盘走 onBecameInactive，
        //那边自己会置 false。
        //也别在这里补 reevaluate()：它会把这次失败当成「新激活」立刻重来，现场就成了无限打转。
        _galleryUsbReadableMLD.value = stillEnumerated
        publish(UsbSyncState.Failed(error))
    }

    /**
     * 系统还在对这块盘做挂载检查（vold fsck），本轮查询放弃
     *
     * 刻意不关设备、不清 [isUsbActive]：盘还在、线还插着，等系统检查完就能继续；
     * 走 [onQueryFailed] 那条路径会把相册页的「可读」口径一起打掉。
     *
     * 第一次超时**自动再等一轮**：现场见到的就是「30s 门禁刚过、4s 后卷就挂好」，让用户点重试
     * 纯属浪费。第二轮仍超时才报失败——那时是真卡住了。
     */
    private fun onQueryBlockedByVolumeCheck() {
        assertMainThread()
        JL_Log.w(TAG, "onQueryBlockedByVolumeCheck", "skip query while system is checking the volume")
        if (!volumeCheckRetried && isUsbActive && activeDevice != null) {
            volumeCheckRetried = true
            JL_Log.i(
                TAG, "onQueryBlockedByVolumeCheck",
                "volume still checking, retry in ${VOLUME_CHECK_RETRY_DELAY_MS}ms"
            )
            mainHandler.postDelayed({
                //等这一轮的间隙里拔盘/切模式了就别再起查询
                if (!isUsbActive) return@postDelayed
                val device = activeDevice ?: return@postDelayed
                startQuery(device, manual = isManualQuery)
            }, VOLUME_CHECK_RETRY_DELAY_MS)
            return
        }
        //映射到「读取设备文件失败，请重试」：这里报的不是拔盘，别用 STORAGE_OFFLINE 让用户去拔插
        publish(UsbSyncState.Failed(fail(ErrorCode.SUB_ERR_FILE_STORAGE_NOT_MATCH)))
    }

    /**
     * 打开 USB 设备，失败后隔一会儿重试（IO 线程）
     *
     * 现场（华为 nova6/nova7）失败时系统卷一直挂在 `/mnt/media_rw/DADC-FE67`，说明设备端 U 盘的
     * SCSI 实现没问题、系统 usb-storage 也认了盘，是本机 [UsbMassStorageDevice.init] 抢接口没抢到，
     * 与系统挂载/媒体扫描的 I/O 争用同一端点。同样的时序在别的机型上几秒后系统会发 DETACH（盘被
     * 本机摘走），华为上不会——所以这里不再等系统配合，自己关掉重来。
     *
     * 重试前必须换实例：系统若已经重新枚举过，旧实例持有的 usbDevice 是枚举那一刻的快照，
     * 拿它再 openDevice 必然失败。
     *
     * @return 打开成功的设备（可能是重新枚举后的新实例）；重试用尽返回 null
     */
    private suspend fun openDeviceWithRetry(initial: UsbMassStorageDevice): UsbMassStorageDevice? {
        var device = initial
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val startedAt = SystemClock.elapsedRealtime()
            JL_Log.i(
                TAG, "openDeviceWithRetry",
                "init start. attempt=${attempt + 1}, ${describeDeviceState(device)}"
            )
            try {
                device.init()
                JL_Log.i(
                    TAG, "openDeviceWithRetry",
                    "init success. attempt=${attempt + 1}, " +
                            "cost=${SystemClock.elapsedRealtime() - startedAt}ms"
                )
                return device
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JL_Log.e(
                    TAG, "openDeviceWithRetry",
                    "usb device init failed. attempt=${attempt + 1}/${DEVICE_INIT_RETRY_LIMIT + 1}, " +
                            "cost=${SystemClock.elapsedRealtime() - startedAt}ms, " +
                            "${describeDeviceState(device)}, $e"
                )
                if (attempt >= DEVICE_INIT_RETRY_LIMIT) return null
                attempt++
                releaseFailedDevice(device)
                delay(DEVICE_INIT_RETRY_DELAY_MS)
                val next = selectReenumeratedDevice()
                //same=false 说明系统确实重新枚举过（新包装对象）；deviceId 变化才是物理重新枚举，
                //只是包装对象变了的话接口仍可能是旧连接占着——这两者要分开看
                JL_Log.i(
                    TAG, "openDeviceWithRetry",
                    "reselect. same=${next === device}, next=${next?.let { describeDeviceState(it) }}"
                )
                device = next ?: device
            }
        }
    }

    /**
     * 释放上一轮打开失败的设备
     *
     * libaums 0.10.0 的 `close()` 以 `inited` 为门禁，而 init 失败时它还是 false —— 连接与 claim
     * 都不会释放，同一实例再 init 会一直卡在 `claimInterface` 上。库里没暴露 communication，只能
     * 反射关掉；反射失败（字段被混淆等）不影响重试主流程，所以只记日志。
     */
    private fun releaseFailedDevice(device: UsbMassStorageDevice) {
        JL_Log.i(TAG, "releaseFailedDevice", "before. ${describeDeviceState(device)}")
        try {
            val communication = findField(device, "usbCommunication")?.get(device) as? UsbCommunication
            if (communication == null) {
                JL_Log.w(TAG, "releaseFailedDevice", "no usb communication to release")
            } else {
                communication.close()
            }
        } catch (e: Exception) {
            JL_Log.w(TAG, "releaseFailedDevice", "fail to release usb communication: $e")
        }
        try {
            device.close()
        } catch (e: Exception) {
            JL_Log.w(TAG, "releaseFailedDevice", "fail to close usb device: $e")
        }
        JL_Log.i(TAG, "releaseFailedDevice", "after. ${describeDeviceState(device)}")
    }

    /**
     * 把设备实例的内部状态拼成一行日志
     *
     * 只为定位「华为上第二次 init 为什么 0.6s 就失败」：要区分「旧连接还占着接口」
     * （comm/connection 非空）与「已经释放但系统没重新枚举」（deviceId 没变）。
     * libaums 不暴露这些状态，只能反射；字段被混淆时日志里会体现为 null/err，也便于判断
     * [releaseFailedDevice] 为什么没生效。
     */
    private fun describeDeviceState(device: UsbMassStorageDevice): String {
        val communication = readField(device, "usbCommunication")
        return "inited=${readField(device, "inited")}, " +
                "comm=${communication?.javaClass?.simpleName}, " +
                "connection=${readField(communication, "deviceConnection") != null}, " +
                "closed=${readField(communication, "isClosed")}, " +
                "deviceId=${device.usbDevice.deviceId}"
    }

    private fun readField(target: Any?, name: String): Any? = try {
        target?.let { findField(it, name)?.get(it) }
    } catch (e: Exception) {
        "err:${e.javaClass.simpleName}"
    }

    /**
     * 按字段名找字段，找不到就往父类找
     *
     * `deviceConnection` / `isClosed` 声明在父类 `AndroidUsbCommunication` 上，`getDeclaredField`
     * 拿不到，必须逐级向上。
     */
    private fun findField(target: Any, name: String): java.lang.reflect.Field? {
        var clazz: Class<*>? = target.javaClass
        while (clazz != null) {
            try {
                return clazz.getDeclaredField(name).also { it.isAccessible = true }
            } catch (e: NoSuchFieldException) {
                clazz = clazz.superclass
            } catch (e: Exception) {
                return null
            }
        }
        return null
    }

    /**
     * 取重新枚举后的目标 U 盘，没重新枚举就返回 null，由调用方沿用旧实例
     *
     * 必须回主线程：`findTargetDevice` 读 RCSP 的设备缓存，且 [activeDevice] 的替换要和其它状态
     * 写入串行。不换引用的话，后续 `closeDevice` / 权限判断会一直操作那个已经失效的旧实例。
     */
    private suspend fun selectReenumeratedDevice(): UsbMassStorageDevice? =
        withContext(Dispatchers.Main.immediate) {
            if (!isUsbActive) return@withContext null
            val found = findTargetDevice() ?: return@withContext null
            if (found !== activeDevice) {
                JL_Log.i(TAG, "selectReenumeratedDevice", "target usb device re-enumerated, switch instance")
                activeDevice = found
            }
            found
        }

    /**
     * 把勾选的文件拷到本地（IO 线程）
     *
     * @param sources 文件名与设备端句柄的快照，不读主线程状态
     */
    private suspend fun syncToLocal(
        fs: FileSystem,
        dir: File,
        mf: SyncManifest,
        sources: List<Pair<UsbFileInfo, UsbFile>>,
    ) {
        val copied = mutableListOf<File>()
        var done = 0
        try {
            for ((info, source) in sources) {
                currentCoroutineContext().ensureActive()
                // 用查询时的快照时间戳定位日期目录，并且原样写回本地。若这里改读
                // source.lastModified()，设备端在查询与拷贝之间变了时间就会把文件放进
                // 与清单键不一致的目录，下次查询又会判成未同步。
                val target = GalleryStorage.resolve(dir, info.name, info.lastModified)
                target.parentFile?.mkdirs()
                if (copyOne(fs, source, target, info.lastModified)) {
                    copied.add(target)
                    //同步成功才登记，否则下次还会重新拷
                    mf.record(GalleryStorage.relPath(info.name, info.lastModified), info.size)
                }
                done++
                val progress = done
                post { publish(UsbSyncState.Syncing(progress, sources.size)) }
            }
            if (copied.isNotEmpty()) mf.save()
            post { onSyncFinished(copied) }
        } catch (e: CancellationException) {
            //中途被取消（拔盘 / 退出 PC 从机模式）：已经落盘的那些要登记进清单再走。不登记的话下次查询
            //会走到「本地存在但清单无记录」的保守分支——虽然不会重拷，但「设备端重录了同名文件」的
            //检测会失效（那个分支一律判为已同步）
            if (copied.isNotEmpty()) mf.save()
            JL_Log.i(TAG, "syncToLocal", "cancelled, copied=${copied.size}")
            throw e
        } catch (e: Exception) {
            JL_Log.e(TAG, "syncToLocal", "failed: $e")
            post { onSyncFailed(toSyncError(e)) }
        }
    }

    /**
     * 拷贝单个文件
     *
     * @param originalTime 查询时快照的设备端修改时间；拷完原样写回本地，使本地 mtime 与设备端一致
     *                     （日期目录与界面日期都以它为源）
     * @return 是否成功。单个文件失败（坏文件）只跳过它，不影响后续文件
     */
    private suspend fun copyOne(
        fs: FileSystem,
        source: UsbFile,
        target: File,
        originalTime: Long,
    ): Boolean {
        if (source.isDirectory) return false
        var fileOutputStream: FileOutputStream? = null
        var usbInputStream: InputStream? = null
        try {
            fileOutputStream = FileOutputStream(target)
            //libaums 的 InputStream 转成 NIO Channel，便于用直接内存做大块拷贝
            usbInputStream = UsbFileStreamFactory.createBufferedInputStream(source, fs)
            val sourceChannel = Channels.newChannel(usbInputStream)
            val targetChannel = fileOutputStream.channel
            val buffer = ByteBuffer.allocateDirect(COPY_BUFFER_SIZE)

            while (currentCoroutineContext().isActive && sourceChannel.read(buffer) != -1) {
                buffer.flip()
                while (currentCoroutineContext().isActive && buffer.hasRemaining()) {
                    targetChannel.write(buffer)
                }
                buffer.clear()
            }
            // 循环可能因为「被取消」而不是「读到末尾」退出（拔盘会取消整个同步任务），
            // 此时文件是截断的，绝不能按成功记进清单——ensureActive 会把控制权交给下面的
            // CancellationException 分支去删掉残file
            currentCoroutineContext().ensureActive()
            //强制刷盘，保证多媒体文件完整
            targetChannel.force(true)
            target.setLastModified(originalTime)
            return true
        } catch (e: CancellationException) {
            deleteQuietly(target)
            throw e
        } catch (e: Exception) {
            deleteQuietly(target)
            JL_Log.e(TAG, "copyOne", "failed. file=${target.path}, $e")
            // 拔盘与磁盘写满都不是「这一个文件坏了」：继续循环只会让剩下几千个文件挨个撞同一堵墙
            // （每次都要等 libaums 的重试超时），所以整轮终止，交给 syncToLocal 分类收尾
            if (!isUsbActive) throw IllegalStateException("USB device detached during copy", e)
            if (isNoSpaceError(e)) throw IllegalStateException("No space left on device", e)
            return false
        } finally {
            try {
                usbInputStream?.close()
                fileOutputStream?.close()
            } catch (e: Exception) {
                JL_Log.e(TAG, "copyOne", "fail to close stream: $e")
            }
        }
    }

    /**
     * 把同步过程中的异常归到 SDK 错误码
     *
     * 拔盘与写满都要给用户明确文案（「U盘已拔出」/「存储空间不足」），不能笼统报「传输失败」。
     */
    private fun toSyncError(e: Throwable): BaseError = when {
        isNoSpaceError(e) -> fail(ErrorCode.SUB_ERR_INSUFFICIENT_SPACE)
        !isUsbActive -> fail(ErrorCode.SUB_ERR_STORAGE_OFFLINE)
        else -> fail(ErrorCode.SUB_ERR_WRITE_DATA)
    }

    /**
     * 是否「磁盘写满」
     *
     * API 24 上没有 `ErrnoException` 可用，只能顺着 cause 链看 message——ENOSPC 是 Linux 的 errno 名。
     */
    private fun isNoSpaceError(e: Throwable): Boolean {
        var cause: Throwable? = e
        while (cause != null) {
            val message = cause.message ?: ""
            if (message.contains("ENOSPC") ||
                message.contains("No space left", ignoreCase = true)
            ) {
                return true
            }
            cause = cause.cause
        }
        return false
    }

    private fun deleteQuietly(file: File) {
        if (file.exists() && !file.delete()) {
            JL_Log.w(TAG, "deleteQuietly", "fail to delete ${file.path}")
        }
    }

    private fun onSyncFinished(copied: List<File>) {
        assertMainThread()
        isSyncing = false
        pendingFiles = emptyList()
        //自动保存到系统相册放在这里而不是页面里：同步完成时页面可能已经不在，挂在页面上会静默丢失
        if (copied.isNotEmpty()) autoSaveToMediaStore(copied)
        publish(UsbSyncState.Completed(copied))
    }

    private fun onSyncFailed(error: BaseError) {
        assertMainThread()
        isSyncing = false
        publish(UsbSyncState.Failed(error))
    }

    private fun autoSaveToMediaStore(files: List<File>) {
        if (!ConfigKit.getInstance().isGalleryAutoSaveEnabled()) return
        scope.launch {
            for (file in files) {
                //逐个再确认一次开关：用户中途关掉「自动保存到相册」后，手上这个文件写完就收，
                //后面的不再拷（与批量补录同一个口径）
                if (!ConfigKit.getInstance().isGalleryAutoSaveEnabled()) {
                    JL_Log.i(TAG, "autoSaveToMediaStore", "auto save disabled, stop")
                    return@launch
                }
                try {
                    MediaStoreUtil.saveToMediaStore(file, FileUtil.isVideoType(file.extension))
                } catch (e: Exception) {
                    JL_Log.e(TAG, "autoSaveToMediaStore", "save failed for ${file.path}: $e")
                }
            }
        }
    }

    /**
     * 设备端文件是否属于要同步的媒体类型
     */
    private fun isMediaFile(name: String): Boolean {
        val extension = name.substringAfterLast(".", "")
        return FileUtil.isVideoType(extension) || FileUtil.isImageType(extension)
    }

    /**
     * 设备端这个文件要不要参与同步
     *
     * 四道闸，从便宜到贵：
     * - 目录与隐藏文件（`.` 开头）直接跳过；
     * - 扩展名白名单（[isMediaFile]）：`.tmp` 这类录制中间文件不在白名单里，天然被挡在这里；
     * - 空文件：录制中断会留下 0 字节的残file；
     * - 内容魔数（[isValidMediaContent]）：顶着 `.mp4`/`.jpg` 名字、内容却不是媒体的残file。
     */
    private fun isSyncableMediaFile(file: UsbFile): Boolean {
        if (file.isDirectory) return false
        if (file.name.startsWith(".")) return false
        if (!isMediaFile(file.name)) return false
        if (file.length <= 0) return false
        return isValidMediaContent(file)
    }

    /**
     * 文件内容是不是它扩展名声称的图片/视频
     *
     * 只看扩展名挡不住「录制中断留下的残file」——它们顶着 `.mp4`/`.jpg` 的名字，内容却不是那么回事，
     * 同步进来只会在相册里留一格打不开的缩略图。读文件头比对魔数；读不出来（IO 失败、文件太短）
     * 一律按无效处理。
     */
    private fun isValidMediaContent(file: UsbFile): Boolean {
        val header = readMediaHeader(file) ?: return false
        return matchesMediaMagic(file.name, header)
    }

    /**
     * 读文件头
     *
     * [UsbFile.read] 要求 `offset + capacity <= length`，所以按文件实际长度收窄：文件比
     * [MEDIA_HEADER_SIZE] 短时读到多少算多少，魔数对不齐自然判无效。
     */
    private fun readMediaHeader(file: UsbFile): ByteArray? = try {
        val size = minOf(file.length, MEDIA_HEADER_SIZE.toLong()).toInt()
        if (size <= 0) {
            null
        } else {
            val buffer = ByteBuffer.allocate(size)
            file.read(0, buffer)
            buffer.array()
        }
    } catch (e: Exception) {
        JL_Log.w(TAG, "readMediaHeader", "read header failed: ${file.name}, $e")
        null
    }

    /**
     * 比对魔数
     *
     * 表与 [FileUtil] 支持的扩展名一一对应：图片各有各的签名；视频里 mp4/mov/3gp 是 ISO BMFF（offset 4
     * 处的 `ftyp`），avi 与 webp 共用 `RIFF` 容器（靠 offset 8 的子类型区分），mkv 是 EBML。
     */
    private fun matchesMediaMagic(name: String, header: ByteArray): Boolean =
        when (name.substringAfterLast(".", "").lowercase(Locale.ROOT)) {
            "jpg", "jpeg" -> header.matchesMagicAt(0, 0xFF, 0xD8, 0xFF)
            "png" -> header.matchesMagicAt(0, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
            "gif" -> header.matchesMagicAt(0, 0x47, 0x49, 0x46, 0x38)
            "bmp" -> header.matchesMagicAt(0, 0x42, 0x4D)
            "webp" -> header.matchesMagicAt(0, 0x52, 0x49, 0x46, 0x46) &&
                    header.matchesMagicAt(8, 0x57, 0x45, 0x42, 0x50)
            "mp4", "mov", "3gp" -> header.matchesMagicAt(4, 0x66, 0x74, 0x79, 0x70)
            "avi" -> header.matchesMagicAt(0, 0x52, 0x49, 0x46, 0x46) &&
                    header.matchesMagicAt(8, 0x41, 0x56, 0x49, 0x20)
            "mkv" -> header.matchesMagicAt(0, 0x1A, 0x45, 0xDF, 0xA3)
            else -> false
        }

    /**
     * 从 [offset] 起逐字节比对魔数
     *
     * header 可能短于 `offset + magic.size`（文件太小），越界即判不匹配——用 `size` 兜住，不靠调用方
     * 先判长度。
     */
    private fun ByteArray.matchesMagicAt(offset: Int, vararg magic: Int): Boolean {
        if (offset + magic.size > size) return false
        return magic.indices.all { this[offset + it].toInt() and 0xFF == magic[it] }
    }

    /**
     * 主动刷新「USB 主机在位」状态
     *
     * 设备可能在本 App 启动前就已插好线（App 重启、设备回连），这时不会有变化回调；且冷启/重连后
     * 设备信息可能不携带在线状态，需要主动同步一次（与 MainViewModel 的做法一致）。
     *
     * **不看设备模式**：切出相册页会把设备切回蓝牙模式，而线还在、固件也照旧上报在线，这个真值要留给
     * 眼镜页的灯；能不能读盘由 [canBeActive] 单独判模式。
     */
    private fun refreshUsbHostState() {
        assertMainThread()
        val device = rcspController.usingDevice ?: run {
            clearUsbOnlineState()
            reevaluate()
            return
        }
        if (!rcspController.isDeviceConnected(device)) {
            clearUsbOnlineState()
            reevaluate()
            return
        }
        val state = rcspController.getDeviceInfo(device)?.pcSlaveOnlineState
        if (state != null) {
            applyUsbHostOnline(state.isOnline)
            reevaluate()
            return
        }
        JL_Log.i(TAG, "refreshUsbHostState", "usb host online state is null, sync it.")
        syncOnlineStateFromDevice()
    }

    /**
     * 记下「本机认到了眼镜那个盘」
     *
     * 只在 VID/PID 匹配时记：别的 U 盘插到手机上与本机-眼镜这条链路无关。见 [hasEnumeratedTarget]。
     */
    private fun markTargetEnumerated(intent: Intent?) {
        val usbDevice = intent?.getUsbDeviceExtra() ?: return
        if (isTargetUsbDevice(usbDevice)) {
            hasEnumeratedTarget = true
        }
    }

    /**
     * 记下这块盘插上之前系统里已有的可移动卷
     *
     * 之后新出现的那一个卷才是这次要等的眼镜盘。取早了没关系（基线里没有它），取晚了会把它算进
     * 基线、失去区分能力——所以挂在 ATTACH 广播里而不是等 [startQuery]。
     */
    private fun armVolumeBaseline(intent: Intent?) {
        val usbDevice = intent?.getUsbDeviceExtra() ?: return
        if (!isTargetUsbDevice(usbDevice)) return
        usbVolumeBaseline = removableVolumeIds()
        JL_Log.i(TAG, "armVolumeBaseline", "baseline=$usbVolumeBaseline")
    }

    /**
     * 系统当前可见的可移动卷 ID（不含内部存储主卷）
     *
     * `StorageManager.getStorageVolumes()` 不需要额外权限；拿不到（ROM 限制/API 异常）就返回空集，
     * 由 [awaitSystemVolumeSettled] 按「看不到卷」放行，不能因为拿不到信息就把导入卡死。
     */
    private fun removableVolumeIds(): Set<String> = try {
        context.getSystemService(StorageManager::class.java)
            ?.storageVolumes
            ?.filter { it.isRemovable && !it.isPrimary }
            ?.map { it.volumeKey() }
            ?.toSet()
            ?: emptySet()
    } catch (e: Exception) {
        JL_Log.w(TAG, "removableVolumeIds", "query failed: $e")
        emptySet()
    }

    /**
     * 匹配设备上下线后，给固件留一个通知窗口
     *
     * 眼镜页的灯以固件上报的在线状态为主，而固件在 U 盘上下线后未必主动推（实测拔线后可能一直停在
     * 「在线」）。这里上膛一个超时，到点还没等到 [onPCSlaveOnlineStateChange] 就主动查一次。
     *
     * **只对 VID/PID 匹配的设备计时**：别的 USB 设备插拔与眼镜无关，不该拿它去打扰设备。
     */
    private fun scheduleOnlineStateSync(intent: Intent?) {
        val usbDevice = intent?.getUsbDeviceExtra() ?: return
        if (!isTargetUsbDevice(usbDevice)) return
        mainHandler.removeCallbacks(forceSyncOnlineStateRunnable)
        mainHandler.postDelayed(forceSyncOnlineStateRunnable, ONLINE_STATE_SYNC_TIMEOUT_MS)
    }

    /**
     * 拔盘后按 [DETACH_RESYNC_AT_MS] 补查在线状态
     *
     * 不能复用 [scheduleOnlineStateSync]：那个只查一次，而固件这次要过一阵才把状态置 0 且不会补推，
     * 查早了拿回来的仍是「在线」，灯就一直亮着。
     *
     * **只对 VID/PID 匹配的设备计时**：别的 USB 设备拔插与眼镜无关。
     */
    private fun scheduleDetachResync(intent: Intent?) {
        val usbDevice = intent?.getUsbDeviceExtra() ?: return
        if (!isTargetUsbDevice(usbDevice)) return
        mainHandler.removeCallbacks(detachResyncRunnable)
        detachResyncStep = 0
        mainHandler.postDelayed(detachResyncRunnable, DETACH_RESYNC_AT_MS.first())
    }

    /**
     * 广播里的 USB 设备是不是眼镜那个盘
     *
     * 比对设备信息里的 VID/PID，与 [findTargetDevice] 同一口径。设备信息还没填充（VID/PID 为 0）时
     * 判不匹配——宁可漏一次兜底，也不要拿别的 U 盘来触发查询。
     */
    private fun isTargetUsbDevice(usbDevice: UsbDevice): Boolean {
        val device = rcspController.usingDevice ?: return false
        val deviceInfo = rcspController.getDeviceInfo(device) ?: return false
        val vid = deviceInfo.usbVid
        val pid = deviceInfo.usbPid
        if (vid == 0 || pid == 0) return false
        return usbDevice.vendorId == vid && usbDevice.productId == pid
    }

    /**
     * 取广播里带的 USB 设备
     *
     * `getParcelableExtra(name, clazz)` 要 API 33，低版本得走废弃的那个重载。
     */
    @Suppress("DEPRECATION")
    private fun Intent.getUsbDeviceExtra(): UsbDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(AndroidUsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            getParcelableExtra(AndroidUsbManager.EXTRA_DEVICE)
        }

    /**
     * 强制向设备查一次 PC 从机在线状态
     *
     * 与 [refreshUsbHostState] 的区别是**不吃设备信息里的缓存**：兜底场景恰恰是「固件没推新状态」，
     * 缓存里那份旧值正是要绕开的东西。
     */
    private fun syncOnlineStateFromDevice() {
        assertMainThread()
        val device = rcspController.usingDevice
        if (device == null || !rcspController.isDeviceConnected(device)) {
            clearUsbOnlineState()
            reevaluate()
            return
        }
        rcspController.syncOnlineState(device, object : OnRcspActionCallback<Boolean> {
            override fun onSuccess(device: BluetoothDevice?, message: Boolean?) {
                val online = device
                    ?.let { rcspController.getDeviceInfo(it)?.pcSlaveOnlineState?.isOnline } == true
                applyUsbHostOnline(online)
                reevaluate()
            }

            override fun onError(device: BluetoothDevice?, error: BaseError?) {
                //查询失败不代表线拔了，只灭灯、不动 [hasEnumeratedTarget]：清了它之后固件再报在线也点不亮
                JL_Log.e(TAG, "syncOnlineStateFromDevice", "fail to sync online state: $error")
                isUsbHostOnline = false
                reevaluate()
            }
        })
    }

    private fun post(action: () -> Unit) {
        mainHandler.post(action)
    }

    private fun describe(device: UsbDevice): String =
        "vid=0x${device.vendorId.toString(16)}, pid=0x${device.productId.toString(16)}"

    private fun registerUsbReceiver() {
        val filter = IntentFilter(ACTION_USB_PERMISSION).apply {
            addAction(AndroidUsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(AndroidUsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        //注册在 Application 上下文上，没有反注册窗口——USB 感知不再依赖相册页是否存在
        ContextCompat.registerReceiver(
            context,
            usbReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    /**
     * 只认当前使用中的设备，避免 TWS 对端设备串号
     */
    private fun isUsingDevice(device: BluetoothDevice?): Boolean =
        device != null && BluetoothUtil.deviceEquals(device, rcspController.usingDevice)
}