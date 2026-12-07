package com.jieli.ai.glasses.util

import android.content.ContentValues
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.tool.usb.GalleryStorage
import com.jieli.bluetooth.utils.JL_Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * MediaStoreUtil
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/9/28
 * note: 把 App 目录内的媒体文件写入手机系统相册
 *
 * 相册页有三处需要它：编辑模式下手动「保存到相册」、设备文件同步完成后的「自动保存到相册」
 * （[com.jieli.ai.glasses.tool.config.ConfigKit.FUNC_GALLERY_AUTO_SAVE]，调用方是后台的 UsbManager），
 * 以及该开关打开时把已有的内部文件补录一遍（[syncGalleryToAlbum]）。后两者都不能依赖页面生命周期。
 */
object MediaStoreUtil {

    private const val TAG = "MediaStoreUtil"

    /**
     * 批量补录的后台作用域
     *
     * 开关一打开就开跑，跟任何页面都没关系（用户可能马上退出设置页），所以不能挂在 Fragment 的
     * lifecycleScope 上。
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 正在跑的批量补录任务
     *
     * 开关连点两下不该开两份；关开关时也靠它把这一份停掉。
     */
    private var syncJob: Job? = null

    /**
     * 把内部相册目录里的媒体文件补录进系统相册（后台跑，不依赖任何页面）
     *
     * 「自动保存到相册」开关打开时调：开关打开之前下载到内部空间的文件，这时才补进相册。逐文件走
     * [saveToMediaStore]，已在相册里的会按「已存在」返回 true，所以反复调也安全。
     *
     * @return 本次是否真的发起了任务（已有任务在跑时返回 false）
     */
    fun syncGalleryToAlbum(): Boolean {
        if (syncJob?.isActive == true) return false
        syncJob = scope.launch {
            var saved = 0
            var failed = 0
            try {
                val context = GlassesApplication.application
                val galleryDirPath =
                    FileUtil.createFunctionFolder(context, null, FileUtil.DIR_GALLERY)
                if (galleryDirPath.isEmpty()) {
                    //根不可用/未登录时 File("") 是进程工作目录，枚举它会把不相干的文件塞进相册
                    JL_Log.w(TAG, "syncGalleryToAlbum", "gallery dir is empty, abort")
                    return@launch
                }
                val galleryDir = File(galleryDirPath)
                for (folder in GalleryStorage.enumerateDateFolders(galleryDir)) {
                    val files = folder.listFiles()?.filter { it.isFile } ?: continue
                    for (file in files) {
                        //关开关后要把手上这个文件写完、后面的不再拷：取消是协作式的，检查点就放在每个
                        //文件之前（saveToMediaStore 是阻塞 IO，本来也打断不了）
                        currentCoroutineContext().ensureActive()
                        val extension = file.extension
                        if (!FileUtil.isVideoType(extension) && !FileUtil.isImageType(extension)) {
                            continue
                        }
                        if (saveToMediaStore(file, FileUtil.isVideoType(extension))) {
                            saved++
                        } else {
                            failed++
                        }
                    }
                }
            } catch (e: CancellationException) {
                JL_Log.i(TAG, "syncGalleryToAlbum", "cancelled, saved=$saved")
                throw e
            } catch (e: Exception) {
                JL_Log.e(TAG, "syncGalleryToAlbum", "failed: $e")
            }
            JL_Log.i(TAG, "syncGalleryToAlbum", "saved=$saved, failed=$failed")
        }
        return true
    }

    /**
     * 停止批量补录
     *
     * **不是立刻停**：正在写的那一个文件会写完（写文件是阻塞 IO，本来也打断不了），下一个不再开始。
     * 关掉「自动保存到相册」开关时调。
     */
    fun stopSyncGalleryToAlbum() {
        if (syncJob?.isActive != true) return
        JL_Log.i(TAG, "stopSyncGalleryToAlbum", "cancel requested")
        syncJob?.cancel()
        syncJob = null
    }

    /**
     * 通过 MediaStore 将文件保存到系统相册
     *
     * @param srcFile 源文件（位于 App 私有目录）
     * @param isVideo 是否为视频，决定落入相册的 Movies / Pictures 目录
     * @return 是否保存成功；**相册里已经有同一条记录时按成功返回**
     */
    fun saveToMediaStore(srcFile: File, isVideo: Boolean): Boolean {
        val context = GlassesApplication.application
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return saveToPublicMediaDir(srcFile, isVideo)
        }
        val mimeType = if (isVideo) "video/*" else "image/*"
        val relativePath =
            if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES

        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, srcFile.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
        }

        val collection = if (isVideo) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

        val uri = try {
            context.contentResolver.insert(collection, contentValues)
        } catch (e: IllegalStateException) {
            // 相册里已有同名同路径的条目时，系统抛「Failed to build unique file」拒绝再插一条。
            // 这不是失败——按「已经在相册里」处理，否则重复导入/补录会刷一屏假错误
            if (e.message?.contains("Failed to build unique file") == true) {
                JL_Log.i(TAG, "saveToMediaStore", "already in album: ${srcFile.name}")
                return true
            }
            JL_Log.e(TAG, "saveToMediaStore", "insert failed: $e")
            return false
        } ?: return false

        return try {
            //openOutputStream 返回空表示这条 uri 不可用，此时必须报失败——否则会向用户谎报「已保存」
            val output = context.contentResolver.openOutputStream(uri)
            if (output == null) {
                context.contentResolver.delete(uri, null, null)
                JL_Log.e(TAG, "saveToMediaStore", "fail to open output stream, uri=$uri")
                false
            } else {
                output.use { out ->
                    srcFile.inputStream().use { input -> input.copyTo(out) }
                }
                true
            }
        } catch (e: Exception) {
            //写失败要把刚插入的空条目删掉，否则相册里会留下一条打不开的记录
            context.contentResolver.delete(uri, null, null)
            JL_Log.e(TAG, "saveToMediaStore", "write failed: $e")
            false
        }
    }

    /**
     * Android 9 及以下的写入方式：直接写公共 Pictures / Movies 目录，再交给系统媒体扫描
     *
     * API 28 没有 `RELATIVE_PATH`，MediaProvider 只能靠 DATA 列或具体 MIME 自己推断落盘路径。
     * 传通配符 MIME（image 或 video 的星号形式）又不给 DATA 时，不同 ROM 会落到 DCIM、
     * 生成无扩展名文件甚至 insert 失败，所以低版本不走 MediaStore 记录，按路径写文件最可控。
     */
    private fun saveToPublicMediaDir(srcFile: File, isVideo: Boolean): Boolean {
        val dir = Environment.getExternalStoragePublicDirectory(
            if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        )
        val target = File(dir, srcFile.name)
        //同名文件已存在就按「已保存」处理（与 Q+ 的「Failed to build unique file」语义一致），
        //顺带避免覆盖用户或其他应用的同名文件
        if (target.exists()) {
            JL_Log.i(TAG, "saveToPublicMediaDir", "already in album: ${srcFile.name}")
            return true
        }
        return try {
            dir.mkdirs()
            srcFile.inputStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            //不通知媒体库的话，部分 ROM 的相册 App 要等下一次全量扫描才看得到
            MediaScannerConnection.scanFile(
                GlassesApplication.application,
                arrayOf(target.absolutePath),
                null,
                null
            )
            true
        } catch (e: Exception) {
            JL_Log.e(TAG, "saveToPublicMediaDir", "write failed: $e")
            false
        }
    }
}
