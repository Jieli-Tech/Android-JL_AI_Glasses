package com.jieli.ai.glasses.util

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.os.UserManager
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.TextUtils
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Arrays
import java.util.Locale

object FileUtil {

    private val TAG = FileUtil::class.simpleName

    const val DIR_APP_HOME = "JL_AI_Glasses"

    /**
     * 相册目录名：设备媒体文件同步到本地的落点
     */
    const val DIR_GALLERY = "gallery"

    /**
     * 设备 U 盘上媒体文件所在目录名
     *
     * 固件把拍照/录像都放在这个目录下（大小写不敏感匹配），相册同步与 UsbManager 都按它找文件。
     */
    const val DIR_DEVICE_MEDIA = "video"

    // 常见的图片格式
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "bmp", "webp")

    // 常见的视频格式
    private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "avi", "mov", "3gp")

    // 常见的音频格式
    private val AUDIO_EXTENSIONS = setOf("mp3", "wav")

    /**
     * [readDataByFilePath] 允许整段读进内存的上限
     *
     * 调用方都是小文件场景（翻译会话的 PCM 片段，秒级、百 KB 量级）；设备录音动辄几百 MB，
     * 必须走流式（见 [WavUtil.pcmFileToWav]），一次 `ByteArray(文件长度)` 就是必然的 OOM。
     */
    private const val MAX_READ_IN_MEMORY_SIZE = 32 * 1024 * 1024

    /**
     * 内部兜底根目录名
     *
     * 刻意不直接用 `filesDir`：`filesDir/logcat`、`filesDir/models`、`filesDir/crash` 是日志/扫码的
     * 既有兜底目录，业务数据单独放一层，互不干扰。`provider_paths.xml` 的 `<files-path path="."/>`
     * 已覆盖该目录，分享/预览不需要额外配置。
     */
    private const val DIR_INTERNAL_STORAGE = "app_storage"

    /**
     * 外部根写探测用的临时目录名
     *
     * 点开头避免被相册/文件扫描当成用户目录；探测即建即删，残留也不影响业务目录。
     */
    private const val DIR_EXTERNAL_WRITE_PROBE = ".write_probe"

    /**
     * 写探测失败结果的缓存时长
     *
     * 失败要缓存，否则 `getBusinessRoot` 在 UNAVAILABLE 状态会被界面反复调用、每次一次磁盘 IO；
     * 但失败必须能过期——空间释放、FUSE 恢复后不该让整进程一直判不可写。成功则不设过期。
     */
    private const val EXTERNAL_PROBE_FAIL_TTL_MS = 10_000L

    /**
     * 内部业务根的进程内缓存
     *
     * 一旦兜底到内部就是终态，命中后连 `getExternalFilesDir` 都不再探测（该调用失败会刷系统堆栈）。
     */
    @Volatile
    private var internalBusinessRoot: File? = null

    /**
     * 上一次打过的决策日志，避免 `UNAVAILABLE`/`EXTERNAL` 每次调用都重复刷屏
     */
    @Volatile
    private var lastBusinessRootLog: String? = null

    private val businessRootLock = Any()

    /**
     * 外部根写探测的进程内缓存
     *
     * 同一进程里外部根路径固定，探测结果可以复用；`path` 变了（换用户/换卷）就重探。
     * 用不可变快照而不是三个独立字段，避免并发读到「新路径 + 旧结果」的半更新状态。
     */
    @Volatile
    private var externalProbeSnapshot: ExternalProbeSnapshot? = null

    private val externalProbeLock = Any()

    fun isVideoType(fileExtension: String): Boolean {
        val extension = fileExtension.lowercase(Locale.getDefault())
        return when {
            extension in VIDEO_EXTENSIONS -> true
            else -> false
        }
    }

    fun isImageType(fileExtension: String): Boolean {
        val extension = fileExtension.lowercase(Locale.getDefault())
        return when {
            extension in IMAGE_EXTENSIONS -> true
            else -> false
        }
    }

    fun isAudioType(fileExtension: String): Boolean {
        val extension = fileExtension.lowercase(Locale.getDefault())
        return when {
            extension in AUDIO_EXTENSIONS -> true
            else -> false
        }
    }

    fun isFileExist(filePath: String?): Boolean {
        if (filePath == null) return false
        return File(filePath).exists()
    }

    /**
     * 应用的外部存储根目录
     *
     * `getExternalFilesDir()` 在共享存储卷没挂载好时返回 null（AOSP 只在卷状态不是
     * MEDIA_MOUNTED、或应用目录建不出来时才返回空），此时外部存储上的所有功能都不可用。
     * 统一从这里取，别各写各的 `getExternalFilesDir(null)`。
     *
     * 拿到目录后还要做真实写探测：OPPO A97 上出现过「根能拿到、`exists()` 为真，但子目录 mkdir 失败」
     * （旧 UID 残留目录/FUSE 异常），只看 exists 会把不可写的根判成可用，业务再全量失败。
     *
     * @return 可用时返回已存在且**可写**的根目录；不可用返回 null
     */
    fun getExternalRoot(context: Context?): File? {
        if (context == null) return null
        val dir = context.getExternalFilesDir(null) ?: return null
        if (!dir.isDirectory && !dir.mkdirs()) return null
        if (!isExternalRootWritable(dir)) return null
        return dir
    }

    /**
     * 外部根是否可写（带进程内缓存）
     *
     * `canWrite()` 在只读挂载/空间满时都可能给出误导结果，必须实际建一次目录。
     */
    private fun isExternalRootWritable(dir: File): Boolean {
        val path = dir.absolutePath
        val cached = externalProbeSnapshot
        if (isExternalProbeFresh(cached, path)) return cached?.writable == true
        synchronized(externalProbeLock) {
            //先到的线程已经探测完，直接复用，避免并发下两个线程同时 mkdir 同一个探针目录
            val latest = externalProbeSnapshot
            if (isExternalProbeFresh(latest, path)) return latest?.writable == true
            val writable = probeExternalRootWritable(dir)
            externalProbeSnapshot =
                ExternalProbeSnapshot(path, writable, SystemClock.elapsedRealtime())
            if (!writable) {
                JL_Log.w(TAG, "getExternalRoot", "app dir exists but is not writable: $path")
            }
            return writable
        }
    }

    private fun isExternalProbeFresh(snapshot: ExternalProbeSnapshot?, path: String): Boolean {
        if (snapshot == null || snapshot.path != path) return false
        //成功结果永不过期；失败结果只缓存一小段，免得空间释放/FUSE 恢复后整进程一直判不可写
        return snapshot.writable ||
                SystemClock.elapsedRealtime() - snapshot.at < EXTERNAL_PROBE_FAIL_TTL_MS
    }

    private fun probeExternalRootWritable(dir: File): Boolean {
        val probe = File(dir, DIR_EXTERNAL_WRITE_PROBE)
        return try {
            //上次异常退出可能留下探针目录；删不掉说明文件系统确实写不动
            if (probe.exists() && !probe.delete()) return false
            val created = probe.mkdir()
            probe.delete()
            created
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 外部存储是否可用
     *
     * **只表示外部卷这一层**：日志/崩溃栈/扫码模型仍按它决定是否走内部兜底
     * （日志由 SDK 的 `JL_Log.createFilePath` 兜底到 `files/logcat`）。
     * 业务数据请用 [getBusinessRoot]，它可能已经切到内部存储。
     */
    fun isExternalStorageAvailable(context: Context?): Boolean = getExternalRoot(context) != null

    /**
     * 业务数据根目录：外部优先，外部建不出目录时退回内部 `filesDir/app_storage`
     *
     * 背景见 [StorageRootPolicy]：Pixel 7 Pro/Android 16 上系统拒绝为不存在的
     * `Android/data/<pkg>` 建目录，`getExternalFilesDir()` 永远 null。
     *
     * 决策**持久化**在 ConfigKit 且 `INTERNAL` 是终态：同一台机器前后两次运行不能用不同的根，
     * 否则数据会「一半看不见」。因此这里只在两种情况下切换根：
     * - 首次成功拿到外部根 → 落盘 EXTERNAL；
     * - 从未用过外部、卷已挂载但目录建不出 → 落盘 INTERNAL（本 Pixel 的故障形态）。
     *
     * `UNAVAILABLE` 不缓存、不落盘：卷未就绪/用户未解锁是临时状态，下次调用还要重试。
     *
     * @return 可用的根目录；当前不可用（含「曾用过外部但这次拿不到」）返回 null，调用方按原有
     *   「存储不可用」逻辑处理
     */
    fun getBusinessRoot(context: Context?): File? {
        val ctx = context?.applicationContext ?: return null
        internalBusinessRoot?.let { root ->
            if (root.isDirectory) return root
        }
        synchronized(businessRootLock) {
            internalBusinessRoot?.let { root ->
                if (root.isDirectory) return root
            }
            val config = ConfigKit.getInstance()
            val persisted = config.getStorageRootMode()
            if (persisted == StorageRootMode.INTERNAL) {
                return ensureInternalBusinessRoot(ctx)?.also { internalBusinessRoot = it }
            }
            val external = getExternalRoot(ctx)
            val decision = StorageRootPolicy.decide(
                StorageRootFacts(
                    persisted = persisted,
                    userUnlocked = isUserUnlocked(ctx),
                    volumeReady = isExternalVolumeReady(),
                    externalRootReady = external != null,
                    //外部已拿到时不必再探目录；只有拿不到时才需要看「老数据在不在」。
                    //放在 external == null 之后做短路，避免健康设备每次多一次 stat。
                    externalAppDirPresent = external == null && isExternalAppDirPresent(ctx),
                )
            )
            logBusinessRootDecision(decision)
            return when (decision.kind) {
                StorageRootKind.EXTERNAL -> {
                    decision.persistMode?.let { config.setStorageRootMode(it) }
                    external
                }
                StorageRootKind.INTERNAL -> {
                    //先确保内部目录真的建出来，再落盘终态；否则磁盘异常时会把决策锁死在一个不可用的根上
                    val root = ensureInternalBusinessRoot(ctx) ?: return null
                    decision.persistMode?.let { config.setStorageRootMode(it) }
                    internalBusinessRoot = root
                    root
                }
                StorageRootKind.UNAVAILABLE -> null
            }
        }
    }

    /**
     * 业务数据根是否可用
     *
     * 业务判断（相册/录音/USB）统一用它，不要再用 [isExternalStorageAvailable]：
     * 内部兜底成功后功能是正常的，再按外部存储报「存储不可用」只会误导用户。
     */
    fun isBusinessStorageAvailable(context: Context?): Boolean = getBusinessRoot(context) != null

    /**
     * 创建文件夹路径
     *
     * @param context  上下文
     * @param dirNames 文件夹名称
     * @return 文件夹路径
     */
    fun createFilePath(context: Context?, vararg dirNames: String?): String {
        if (context == null || dirNames.isEmpty()) return ""
        val root = getBusinessRoot(context)
        if (root == null) {
            JL_Log.e(
                TAG, "createFilePath",
                "business root unavailable, refuse to create ${dirNames.toList()}"
            )
            return ""
        }
        var file = root
        var filePath = StringBuilder(file.path)
        if (filePath.toString().endsWith("/")) {
            filePath = StringBuilder(filePath.substring(0, filePath.lastIndexOf("/")))
        }
        try {
            for (dirName in dirNames) {
                if (dirName.isNullOrEmpty()) continue
                filePath.append("/").append(dirName)
                file = File(filePath.toString())
                if (!file.exists() || file.isFile) { //文件不存在
                    if (!file.mkdir()) {
                        JL_Log.w(TAG, "createFilePath", "create dir failed. filePath = $filePath")
                        break
                    }
                }
            }
        } catch (_: Exception) {
        }
        return filePath.toString()
    }

    /**
     * 创建功能性文件夹路径
     *
     * 解析不出目标目录时返回空串（未登录 / 拿不到设备 mac / 外部存储不可用），调用方须判空后再使用。
     */
    fun createFunctionFolder(
        context: Context,
        mac: String? = null,
        vararg dirName: String
    ): String {
        val userUUid = ConfigKit.getInstance().getUserUUID()
        if (userUUid.isEmpty()) {
            JL_Log.e(TAG, "createFunctionFolder", "user uuid is empty, refuse to create folder.")
            return ""
        }
        val deviceMac = if (mac.isNullOrEmpty()) {
            DeviceUtil.getDeviceMac().orEmpty()
        } else {
            mac
        }
        if (deviceMac.isEmpty()) {
            //mac 段为空会被 createFilePath 整段跳过: 路径少一层后照样能建出来, 既指不到设备的目录,
            //也不会被按 <uuid>/<mac> 口径的清理逻辑删掉, 所以在这里拦掉而不是放行
            JL_Log.e(TAG, "createFunctionFolder", "device mac is empty, refuse to create folder.")
            return ""
        }
        return createFilePath(context, userUUid, DeviceUtil.formatDeviceAddress(deviceMac), *dirName)
    }

    /**
     * 删除设备的功能目录 (整台设备的 chat / translation / record / ota 全清)
     *
     * 设备从配对历史中被移除时调用。直接算路径删除, 不走 [createFilePath] ——
     * 那个会先 mkdir, 删目录前先建目录没有意义。
     *
     * @param context 上下文
     * @param mac 设备地址 (带不带冒号都行, 内部会格式化)
     * @return 是否删除成功; 目录本来就不存在时返回 false
     */
    /**
     * 设备数据目录（`<userUUID>/<mac>`，相册与录音都在里面）
     *
     * 与 [deleteDeviceFolder] 同源：清理收藏记录等「按目录前缀反查」的地方也要用它，别再各算一份。
     */
    fun getDeviceFolder(context: Context, mac: String): File? {
        if (mac.isEmpty()) return null
        val userUUid = ConfigKit.getInstance().getUserUUID()
        if (userUUid.isEmpty()) {
            //没登录就没有用户目录。不能让它拼出 `<files>/<mac>`——那少了用户段，
            //[deleteDeviceFolder] 会按这个错路径 deleteRecursively，有误删风险。
            JL_Log.e(TAG, "getDeviceFolder", "user uuid is empty, refuse to resolve device folder.")
            return null
        }
        //必须与 createFunctionFolder 同源（含内部兜底），否则解除配对时删的是另一个根下的目录。
        //根解析放在 uid 校验之后：未登录时不应顺带创建内部根、更不该落盘存储决策。
        val dir = getBusinessRoot(context) ?: return null
        return File(dir, "$userUUid/${DeviceUtil.formatDeviceAddress(mac)}")
    }

    fun deleteDeviceFolder(context: Context, mac: String): Boolean {
        return getDeviceFolder(context, mac)?.deleteRecursively() ?: false
    }

    /**
     * 格式化文件大小
     * @param fileSize long 文件大小
     * @return String 格式化内容
     */
    fun formatFileSize(fileSize: Long): String {
        if (fileSize < 1024) {
            return "$fileSize Bytes"
        }
        var value = fileSize / 1024f
        if (value < 1024) {
            return CommonUtil.formatString("%.1f KB", value)
        }
        value /= 1024f
        if (value < 1024) {
            return CommonUtil.formatString("%.1f MB", value)
        }
        value /= 1024f
        return CommonUtil.formatString("%.1f GB", value)
    }

    fun formatFilePath(filePath: String): String {
        //内部路径是 /data/user/0/<pkg>/files/...，展示成「应用内部存储/<pkg>/files/...」：
        //既说明数据落在应用私有目录，又保留包名与子路径，现场能直接定位
        val appDataDir = runCatching {
            GlassesApplication.application.applicationInfo.dataDir
        }.getOrNull()
        if (!appDataDir.isNullOrEmpty() && filePath.startsWith(appDataDir)) {
            val userRoot = File(appDataDir).parentFile?.absolutePath
            if (!userRoot.isNullOrEmpty()) {
                return "应用内部存储/" + filePath.removePrefix("$userRoot${File.separator}")
            }
        }
        return filePath.replace("/storage/emulated/0", "")
    }

    /**
     * 获取文件夹输出路径
     */
    fun getDownloadFilePath(fileName: String): String =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path +
                File.separator + DIR_APP_HOME + File.separator + fileName

    /**
     * 判断文件是否Download文件夹
     *
     * @param context Context 上下文
     * @param fileName String 文件名
     * @return Boolean 结果
     */
    fun isFileInDownload(context: Context, fileName: String): Boolean {
//        if (!PermissionUtil.hasReadStoragePermission(context)) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val selection = MediaStore.Downloads.DISPLAY_NAME + " = ?"
            val args = arrayOf(fileName)
            try {
                context.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    null,
                    selection,
                    args,
                    null
                )?.use { cursor ->
                    //selection 已是精确匹配，看首行即可。别写成 while (cursor.moveToFirst())——
                    //个别 ROM 的 provider 会忽略 selection，首行不匹配时它永远返回 true，直接卡死主线程
                    if (cursor.moveToFirst()) {
                        val name =
                            cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME))
                        if (name == fileName) return true
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        try {
            return File(getDownloadFilePath(fileName)).exists()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return false
    }

    fun getDownloadDirectoryUri(): Uri =
        "content://com.android.externalstorage.documents/tree/primary%3ADownload".toUri()

    fun getUriByPath(context: Context, path: String): Uri? =
        if (path.isBlank()) null else getUriByFile(context, File(path))

    fun getUriByFile(context: Context, file: File): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            FileProvider.getUriForFile(
                context, context.packageName + ".provider",
                file
            )
        } else {
            Uri.fromFile(file)
        }
    }

    fun deleteFile(file: File): Boolean {
        if (!file.exists()) return false
        if (file.isFile) {
            return file.delete()
        }
        val childFiles = file.listFiles()
        if (null == childFiles || childFiles.isEmpty()) {
            //空文件夹，直接删除
            return file.delete()
        }
        for (child in childFiles) {
            if (!deleteFile(child)) {
                //删除文件失败
                return false
            }
        }
        //已删除子文件，空文件夹，删除
        return file.delete()
    }

    /**
     * 复制Assets文件夹资源
     *
     * @param context 上下文
     * @param assertsPath Asserts指定路径
     * @param outputPath 输出文件夹路径
     * @return 结果
     */
    fun copyAssets(context: Context, assertsPath: String, outputPath: String): Boolean {
        try {
            val fileNames = context.assets.list(assertsPath) ?: return false
            if (fileNames.isNotEmpty()) {
                val file = File(outputPath)
                if (!file.exists()) {
                    if (!file.mkdirs()) return false
                }
                fileNames.forEach { name ->
                    if (!copyAssets(
                            context,
                            assertsPath + File.separator + name,
                            outputPath + File.separator + name
                        )
                    ) {
                        return false
                    }
                }
                return true
            }
            val inputStream = context.assets.open(assertsPath)
            val fos = FileOutputStream(outputPath)
            val buffer = ByteArray(1024)
            var count: Int
            while ((inputStream.read(buffer).also { count = it }) != -1) {
                fos.write(buffer, 0, count)
            }
            fos.flush()
            inputStream.close()
            fos.close()
            return true
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return false
    }

    fun saveFileData(filePath: String, data: ByteArray): Boolean {
        try {
            FileOutputStream(filePath).write(data)
            return true
        } catch (e: IOException) {
            e.printStackTrace()
        }
        return false
    }

    /**
     * 一次性把文件读进内存
     *
     * **只适合小文件**：超过 [MAX_READ_IN_MEMORY_SIZE] 直接返回空数组并打日志，不做巨型分配。
     * 大文件（设备录音的 PCM/WAV）必须走流式处理。
     */
    fun readDataByFilePath(filePath: String): ByteArray {
        var output = ByteArray(0)
        try {
            FileInputStream(filePath).let { input ->
                val size = input.available()
                if (size > MAX_READ_IN_MEMORY_SIZE) {
                    JL_Log.w(
                        TAG, "readDataByFilePath",
                        "file too large to read in memory, refuse. size = $size, filePath = $filePath"
                    )
                    input.close()
                    return output
                }
                output = ByteArray(size)
                input.read(output).also {
                    output = output.copyOf(it)
                }
                input.close()
            }
        } catch (e: FileNotFoundException) {
            e.printStackTrace()
        } catch (e: IOException) {
            e.printStackTrace()
        }
        return output
    }

    fun copyFileFromUri(
        context: Context, uri: Uri,
        outputDirPath: String, vararg suffixs: String
    ): File? {
        try {
            val fileName: String = readFileNameFromUri(context, uri) ?: return null
            var isTargetFile = suffixs.isEmpty()
            if (!isTargetFile) {
                for (suffix in suffixs) {
                    if (fileName.endsWith(suffix, true)) {
                        isTargetFile = true
                        break
                    }
                }
            }
            if (!isTargetFile) return null
            val outputFilePath = outputDirPath + File.separator + fileName
            val inputStream = context.contentResolver.openInputStream(uri) ?: return null
            val outputStream = FileOutputStream(outputFilePath)
            var isCopyOk = false
            try {
                var len: Int
                val buf = ByteArray(2048)
                while ((inputStream.read(buf).also { len = it }) != -1) {
                    val data = Arrays.copyOfRange(buf, 0, len)
                    outputStream.write(data)
                }
                isCopyOk = true
            } catch (e: IOException) {
                JL_Log.w(TAG, "copyFileFromUri", "IO Exception. $e")
            } finally {
                inputStream.close()
                outputStream.close()
            }
            return if (isCopyOk) File(outputFilePath) else null
        } catch (e: IOException) {
            JL_Log.w(TAG, "copyFileFromUri", "IO Exception. ---> $e")
        }
        return null
    }

    private fun isUserUnlocked(context: Context): Boolean = try {
        (context.getSystemService(Context.USER_SERVICE) as? UserManager)?.isUserUnlocked ?: true
    } catch (_: Exception) {
        //拿不到就按已解锁处理：业务调用都发生在界面阶段，真正的 Direct Boot 场景不会走到这里
        true
    }

    @Suppress("DEPRECATION")
    private fun isExternalVolumeReady(): Boolean = try {
        //部分 ROM 上 CE 异常时状态字符串不一定是 MEDIA_MOUNTED，公共根是否存在是更直接的证据。
        //两者取或：只要能看到共享存储，就不该把「目录建不出」误判成「卷没就绪」。
        Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED ||
                Environment.getExternalStorageDirectory().isDirectory
    } catch (_: Exception) {
        false
    }

    @Suppress("DEPRECATION")
    private fun isExternalAppDirPresent(context: Context): Boolean = try {
        File(
            Environment.getExternalStorageDirectory(),
            "Android/data/${context.packageName}"
        ).exists()
    } catch (_: Exception) {
        //看不到就保守当作存在：宁可不兜底，也不能把老数据藏起来
        true
    }

    private fun logBusinessRootDecision(decision: StorageRootDecision) {
        val message =
            "kind=${decision.kind}, persist=${decision.persistMode}, reason=${decision.reason}"
        if (lastBusinessRootLog == message) return
        lastBusinessRootLog = message
        if (decision.kind == StorageRootKind.UNAVAILABLE) {
            JL_Log.w(TAG, "getBusinessRoot", message)
        } else {
            JL_Log.i(TAG, "getBusinessRoot", message)
        }
    }

    private fun ensureInternalBusinessRoot(context: Context): File? {
        val dir = File(context.filesDir, DIR_INTERNAL_STORAGE)
        if (dir.isDirectory) return dir
        if (dir.exists() || !dir.mkdirs()) {
            JL_Log.e(
                TAG, "ensureInternalBusinessRoot",
                "cannot create internal business root: ${dir.absolutePath}"
            )
            return null
        }
        JL_Log.i(
            TAG, "ensureInternalBusinessRoot",
            "internal business root created: ${dir.absolutePath}"
        )
        return dir
    }

    private fun readFileNameFromUri(context: Context, uri: Uri): String? {
        var fileName: String? = null
        try {
            if ("content".equals(uri.scheme, ignoreCase = true)) {
                val cursor =
                    context.contentResolver.query(uri, null, null, null, null) ?: return null
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)
                    if (index != -1) {
                        fileName = cursor.getString(index)
                    }
                    JL_Log.d(TAG, "readFileNameFromUri", "index : $index, fileName : $fileName")
                }
                cursor.close()
            } else if ("file".equals(uri.scheme, ignoreCase = true)) {
                val path = uri.path ?: return null
                fileName = File(path).name
                JL_Log.d(TAG, "readFileNameFromUri", "file way, fileName : $fileName")
            }
        } catch (e: java.lang.Exception) {
            JL_Log.w(TAG, "readFileNameFromUri", "Exception. ---> $e")
        }
        return fileName
    }


    fun getNameNoSuffix(name: String?): String {
        if (null == name) return ""
        val index = name.lastIndexOf(".")
        if (index == -1) return name
        return name.take(index)
    }

    fun getFileSuffix(filename: String): String {
        val index = filename.lastIndexOf(".")
        if (index == -1) return ""
        return filename.substring(index)
    }

    fun bytesToFile(data: ByteArray, outputPath: String): Boolean {
        if (!TextUtils.isEmpty(outputPath)) {
            var outputStream: OutputStream? = null
            try {
                outputStream = FileOutputStream(outputPath)
                outputStream.write(data)
                return true
            } catch (e: IOException) {
                e.printStackTrace()
            } finally {
                if (outputStream != null) {
                    try {
                        outputStream.close()
                    } catch (e: IOException) {
                        e.printStackTrace()
                    }
                }
            }
        }
        return false
    }

    fun listFiles(filePath: String): List<File> {
        val list = listFiles(filePath, mutableListOf())
        return list.sortedByDescending { it.lastModified() }.toMutableList()
    }

    fun listFiles(filePath: String, list: MutableList<File>): List<File> {
        val folder = File(filePath)
        if (!folder.exists()) return list
        if (folder.isFile) {
            list.add(folder)
        } else {
            folder.listFiles()?.forEach { file ->
                if (file.isFile) {
                    list.add(file)
                } else {
                    listFiles(file.absolutePath, list)
                }
            }
        }
        return list
    }

    /**
     * 外部根写探测结果快照
     *
     * @param path 探测时的根路径（路径不同则视为缓存失效）
     * @param writable 是否可写
     * @param at 探测时刻（`elapsedRealtime`），仅用于让失败结果过期
     */
    private class ExternalProbeSnapshot(
        val path: String,
        val writable: Boolean,
        val at: Long,
    )
}