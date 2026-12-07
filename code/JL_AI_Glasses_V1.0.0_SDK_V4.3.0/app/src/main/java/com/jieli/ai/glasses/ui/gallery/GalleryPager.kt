package com.jieli.ai.glasses.ui.gallery

import android.content.Context
import com.jieli.ai.glasses.data.local.repository.MediaCacheRepository
import com.jieli.ai.glasses.tool.http.FavoriteFileManager
import com.jieli.ai.glasses.tool.usb.GalleryStorage
import com.jieli.ai.glasses.ui.gallery.bean.JlFileInfo
import com.jieli.ai.glasses.util.DeviceUtil
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.ai.glasses.util.VideoUtil
import com.jieli.bluetooth.utils.JL_Log
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

/**
 * GalleryPager
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/9/28
 * note: 相册的游标式惰性分页器
 *
 * 相册文件按 `gallery/<yyyyMMdd>/` 分目录存放，分页就按「日期目录倒序 + 目录内按时间倒序」推进，
 * 翻到哪页读哪页——**每页最多只给 [PAGE_SIZE] 个文件取媒体元数据**（视频时长要开
 * `MediaMetadataRetriever`，是全量扫描真正贵的地方）。
 *
 * 视频时长走 [MediaCacheRepository] 缓存：本页的路径一次查出来，命中缓存的直接填、没命中的才现场
 * 解析，解析结果批量回写。于是「回看已看过的页」完全不解析。
 *
 * 网格（[GalleryVM]）与媒体预览各持一个实例：预览需要从网格读到的位置继续往下读，所以支持
 * [seek]。
 *
 * **读取与提交分离**：[readPage] 只读、不改游标，[commit] 才推进。这样调用方可以在提交前判定
 * 「这次结果还算不算数」（比如读的过程中用户切了分类、重新枚举了目录），避免一个已被取消的旧
 * 任务把游标写坏——[readPage] 内部的 `ensureActive()` 只能保证尽早退出，退出时可能已经读完，
 * 靠它自己回滚不了。
 */
class GalleryPager(
    initialLocalDir: File,
    /**
     * 收藏判定由调用方注入，避免分页器依赖 SharedPreferences
     */
    private val isFavorite: (String) -> Boolean = { false },
    /**
     * 批量读时长缓存；返回「路径 -> 时长」，没缓存的路径不在结果里
     */
    private val loadDurations: (List<String>) -> Map<String, Int> = { emptyMap() },
    /**
     * 批量写时长缓存
     */
    private val saveDurations: (Map<String, Int>) -> Unit = {},
) {

    companion object {

        private const val TAG = "GalleryPager"

        /**
         * 每页条数
         */
        const val PAGE_SIZE = 20

        /**
         * 按当前设备解析相册目录并建分页器
         *
         * 这里解析出的只是**初始值**：真实目录由调用方在每次重载时用 [updateLocalDir] 重新解析。
         */
        fun create(context: Context): GalleryPager {
            val localDir = File(FileUtil.createFunctionFolder(context, null, FileUtil.DIR_GALLERY))
            val repository = MediaCacheRepository.getInstance()
            return GalleryPager(
                initialLocalDir = localDir,
                isFavorite = { path -> FavoriteFileManager.getInstance().isFavorite(path) },
                loadDurations = { paths -> repository.queryDurations(paths) },
                //mac 不在这里取一次存下来：它同样随「当前设备」变化，写的时候现算。存下来会让切设备
                //之后的时长缓存写到上一台设备名下，解除配对时清不掉（目录名里那个是去冒号的形态，
                //落库必须用带冒号的原始 mac，与 DeviceDataCleaner 的口径一致）
                saveDurations = { durations ->
                    repository.saveDurations(DeviceUtil.getDeviceMac().orEmpty(), durations)
                },
            )
        }
    }

    /**
     * 相册目录（`<userUUID>/<mac>/gallery`）
     *
     * **不能在建分页器时定死**：那一刻 UID 可能还没拿到（登录还没完成，`UserInfo.uid` 为空）、
     * 设备也可能还没连上，定死会让分页器在整个生命周期里都指向错目录——现象是相册一直是空的，
     * 只有杀进程重开才会恢复。由调用方在每次重载时用 [updateLocalDir] 纠正。
     */
    var localDir: File = initialLocalDir
        private set

    var cursor: Cursor = Cursor()
        private set

    /**
     * 是否已读到头（以最后一次 [commit] 为准）
     */
    var isExhausted: Boolean = false
        private set

    /**
     * 已枚举的日期目录；为空表示需要重新枚举
     */
    private var dateFolders: List<File>? = null

    /**
     * 当前正在读的目录下标与其文件列表缓存
     */
    private var listingFolder: Int = -1
    private var listing: List<File> = emptyList()

    /**
     * 清掉 `gallery/` 根目录下的历史平铺媒体文件
     *
     * 改造前同步下来的文件直接堆在根目录里，既不在新的日期布局里、也不再被相册枚举到。删掉让设备端
     * 下次插入 OTG 时按日期目录重新同步一遍。
     *
     * @return 删除的文件数
     */
    fun cleanLegacyFlatFiles(): Int = GalleryStorage.cleanLegacyFlatFiles(localDir) { extension ->
        FileUtil.isVideoType(extension) || FileUtil.isImageType(extension)
    }

    /**
     * 收掉空掉的日期目录（见 [GalleryStorage.pruneEmptyDateFolders]）
     */
    fun pruneEmptyDateFolders(): Int = GalleryStorage.pruneEmptyDateFolders(localDir)

    /**
     * 存储可能变了（同步完成 / 删除 / 进入页面）
     *
     * 目录集合一变，游标的下标含义就失效了，所以一并归零；下次 [readPage] 时重新枚举。
     */
    fun invalidateStorage() {
        dateFolders = null
        listing = emptyList()
        listingFolder = -1
        cursor = Cursor()
        isExhausted = false
    }

    /**
     * 更新相册目录
     *
     * 由调用方在每次重载时按「当前」设备重新解析后调用（见 [localDir] 的说明）。
     * 目录真的变了才作废已枚举的目录列表与游标——分页过程中目录跳变会让游标下标错位。
     *
     * @param dir 新解析出的相册目录
     * @return 目录是否发生了变化
     */
    fun updateLocalDir(dir: File): Boolean {
        if (dir.absolutePath == localDir.absolutePath) return false
        JL_Log.w(
            TAG, "updateLocalDir",
            "gallery dir changed: ${localDir.absolutePath} -> ${dir.absolutePath}"
        )
        localDir = dir
        invalidateStorage()
        return true
    }

    /**
     * 游标归零但不动已枚举的目录
     *
     * 切分类走这里：分类只影响过滤，目录集合没变，没必要重新做磁盘 IO。
     */
    fun resetCursor() {
        cursor = Cursor()
        isExhausted = false
    }

    /**
     * 定位到指定游标（预览续读用）
     */
    fun seek(cursor: Cursor) {
        this.cursor = cursor
        isExhausted = false
        // 目录缓存不失效，但缓存的「当前目录」可能不是新游标所在的那个
        listingFolder = -1
        listing = emptyList()
    }

    /**
     * 从当前游标读一页
     *
     * 分两遍走：第一遍只挑文件（分类过滤只需要扩展名与收藏状态，都是廉价的），第二遍才构造条目并
     * 补时长——这样整页路径可以一次查缓存，而不是逐条查库。
     *
     * 不改游标，需由调用方在确认结果有效后 [commit]。
     *
     * @param light 为 true 时完全不碰时长（预览只需要路径与日期），连缓存都不查
     */
    suspend fun readPage(
        category: Int,
        pageSize: Int = PAGE_SIZE,
        light: Boolean = false,
    ): PageResult {
        val folders = ensureFolders()
        val pageFiles = mutableListOf<File>()
        var folder = cursor.folder
        var file = cursor.file
        var currentListing = listing
        var currentListingFolder = listingFolder

        while (pageFiles.size < pageSize && folder < folders.size) {
            currentCoroutineContext().ensureActive()
            if (folder != currentListingFolder) {
                currentListing = listMedia(folders[folder])
                currentListingFolder = folder
                file = 0
            }
            while (file < currentListing.size && pageFiles.size < pageSize) {
                currentCoroutineContext().ensureActive()
                val target = currentListing[file++]
                //磁盘上被外部删掉的文件会给出 lastModified()==0，落进列表就是 1970 表头 + 坏缩略图
                if (!target.isFile) continue
                if (matches(target, category)) pageFiles.add(target)
            }
            if (file >= currentListing.size) folder++
        }

        val exhausted = folder >= folders.size
        // 目录列表缓存是派生数据，与游标位置无关，在这里回写不影响正确性
        this.listing = currentListing
        listingFolder = currentListingFolder

        // 构造条目放在最后：它耗时最长，期间若被取消，游标尚未推进（推进由 commit 负责）
        val infos = buildInfos(pageFiles, light)
        return PageResult(infos, folder, file, exhausted)
    }

    /**
     * 提交一次读取结果，推进游标
     */
    fun commit(result: PageResult) {
        cursor = Cursor(result.nextFolder, result.nextFile)
        isExhausted = result.exhausted
    }

    private fun ensureFolders(): List<File> {
        dateFolders?.let { return it }
        val folders = GalleryStorage.enumerateDateFolders(localDir)
        //打上目录：相册「一直是空的」这类问题要靠它区分「目录解析错了」与「目录里真没文件」
        JL_Log.i(
            TAG, "ensureFolders",
            "dir=${localDir.absolutePath}, date folder count=${folders.size}"
        )
        dateFolders = folders
        return folders
    }

    /**
     * 轻量枚举当前分类下的全部文件路径
     *
     * 只列目录 + 按分类过滤，**不**构造条目、不解析视频时长、不查缓存——「全选」与「要不要全量加载」
     * 只需要「有哪些文件」这个事实。目录集合复用 [ensureFolders]（与分页同一份规则），不碰游标，
     * 所以可以随时调。
     */
    suspend fun listAllPaths(category: Int): List<String> {
        val paths = mutableListOf<String>()
        for (folder in ensureFolders()) {
            currentCoroutineContext().ensureActive()
            listMedia(folder).forEach { file ->
                if (matches(file, category)) paths.add(file.path)
            }
        }
        return paths
    }

    /**
     * 目录内的媒体文件，按时间倒序
     *
     * 只做「是不是文件」的过滤：媒体类型过滤放在 [matches] 里按分类做，避免这里漏掉某类。
     */
    private fun listMedia(folder: File): List<File> =
        folder.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    private fun matches(file: File, category: Int): Boolean = when (category) {
        GalleryVM.CATEGORY_ALL -> true
        GalleryVM.CATEGORY_VIDEO -> FileUtil.isVideoType(file.extension)
        GalleryVM.CATEGORY_PHOTO -> FileUtil.isImageType(file.extension)
        GalleryVM.CATEGORY_FAVORITE -> isFavorite(file.path)
        else -> true
    }

    /**
     * 构造条目并补视频时长
     *
     * 整页路径一次查缓存，避免逐条查库；只有没命中的才现场解析，解析结果批量回写。
     */
    private suspend fun buildInfos(pageFiles: List<File>, light: Boolean): List<JlFileInfo> {
        if (pageFiles.isEmpty()) return emptyList()
        val cached = if (light) emptyMap() else loadDurations(pageFiles.map { it.path })
        val parsed = mutableMapOf<String, Int>()
        val infos = pageFiles.map { file ->
            currentCoroutineContext().ensureActive()
            val info = JlFileInfo.fromFile(file)
            if (info.isVideo && !light) {
                val duration = cached[file.path]
                    ?: parseDuration(file.path).also { parsed[file.path] = it }
                info.applyDuration(duration)
            }
            info
        }
        if (parsed.isNotEmpty()) {
            JL_Log.d(TAG, "buildInfos", "parsed ${parsed.size} video durations")
            saveDurations(parsed)
        }
        return infos
    }

    /**
     * 现场解析视频时长（解析失败按 0 处理，与改造前口径一致）
     */
    private fun parseDuration(path: String): Int = try {
        VideoUtil.retrieveLocalVideoDuration(path).coerceAtLeast(0)
    } catch (e: Exception) {
        JL_Log.e(TAG, "parseDuration", "failed for $path: $e")
        0
    }

    /**
     * 游标位置
     */
    data class Cursor(val folder: Int = 0, val file: Int = 0)

    /**
     * 一次读取的结果
     *
     * @param files     本页文件（已按分类过滤）
     * @param nextFolder 读完后游标应处的目录下标
     * @param nextFile   读完后游标应处的目录内下标
     * @param exhausted  是否已读到头
     */
    class PageResult(
        val files: List<JlFileInfo>,
        val nextFolder: Int,
        val nextFile: Int,
        val exhausted: Boolean,
    )
}
