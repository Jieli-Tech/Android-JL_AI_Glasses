/**
 * Des:
 * author: Bob
 * date: 2026/05/18
 * Copyright: Jieli Technology
 * Modify date:
 * Modified by:
 */

package com.jieli.ai.glasses.ui.gallery

import android.bluetooth.BluetoothDevice
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.jieli.ai.glasses.data.local.repository.MediaCacheRepository
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.ai.glasses.tool.http.FavoriteFileManager
import com.jieli.ai.glasses.tool.usb.UsbManager
import com.jieli.ai.glasses.tool.usb.UsbSyncState
import com.jieli.ai.glasses.tool.usb.bean.UsbFileInfo
import com.jieli.ai.glasses.ui.base.BaseViewModel
import com.jieli.ai.glasses.ui.gallery.bean.GalleryItem
import com.jieli.ai.glasses.ui.gallery.bean.JlFileInfo
import com.jieli.ai.glasses.util.DeviceUtil
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.ai.glasses.util.MediaStoreUtil
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.interfaces.rcsp.callback.BTRcspEventCallback
import com.jieli.bluetooth.utils.JL_Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

/**
 * 相册页的数据源与业务
 *
 * 负责本地相册的分页读取（惰性、按日期目录）、分类过滤、编辑后的局部刷新，并把设备 U 盘同步的
 * 状态与动作转发给界面。界面只观察 [pageMLD] / [loadingMLD] 等状态去渲染，不自己起协程、不自己
 * 判「第一页还是追加」。
 *
 * 设备同步的引擎仍是 App 级单例 [UsbManager]：它必须在相册页不存在时也能感知 USB 上下线并自动
 * 同步，所以**不能**把它的监听逻辑搬到这里（VM 随页面销毁）。本类只做转发。
 *
 * **列表是惰性分页的**：不再一次性遍历整个相册目录，而是由 [GalleryPager] 按日期目录逐页读。
 * 这么改是因为逐文件构造条目时要给每个视频开一次 `MediaMetadataRetriever` 取时长，文件上千时
 * 首屏要等几十秒，而绝大多数条目用户根本翻不到。代价是 [getFileList] 只返回**已加载的前缀**，
 * 全选等操作的语义随之变成「选中已加载的全部」。
 */
class GalleryVM : BaseViewModel() {

    companion object {

        const val CATEGORY_ALL = -1
        const val CATEGORY_PHOTO = 1
        const val CATEGORY_VIDEO = 2
        const val CATEGORY_FAVORITE = 3

        /**
         * 删除本地文件的操作码
         */
        const val OP_DELETE_FILES = 0x9201

        /**
         * 翻页时给页脚转圈留的最小展示时长
         *
         * 本地读盘很快，不留一点时间的话页脚会一闪而过，看起来像卡了一下。
         */
        private const val PAGE_LOAD_DELAY_MS = 500L

        /**
         * 首屏一次加载的条数上限
         *
         * 惰性分页本来是为了防「文件上千」时首屏卡死，但绝大多数相册没这么多。首次加载先把列表填到这个
         * 数：文件不多时列表就是完整的（编辑模式里的「全选 = 全部」「删空 = 真空」才成立），文件多时也
         * 一次给足够翻的量，剩下的再靠上拉分页。
         */
        private const val FULL_LOAD_THRESHOLD = 200

        fun printCategory(category: Int): String = when (category) {
            CATEGORY_ALL -> "ALL(-1)"
            CATEGORY_PHOTO -> "PHOTO(1)"
            CATEGORY_VIDEO -> "VIDEO(2)"
            CATEGORY_FAVORITE -> "FAVORITE(3)"
            else -> "UNKNOWN_CATEGORY($category)"
        }
    }

    /**
     * 新到的一页
     *
     * @param items       本页条目（已按当前分类过滤）
     * @param isFirstPage 是否是第一页（界面据此决定整体替换还是追加）
     * @param isEnd       是否已读到底
     */
    private val _pageMLD = MutableLiveData<GalleryPage>()
    val pageMLD: LiveData<GalleryPage> = _pageMLD

    /**
     * 是否正在读页
     *
     * 首屏由界面用全屏 loading 呈现，翻页则由页脚转圈——具体怎么画是界面的事，这里只报事实。
     */
    private val _loadingMLD = MutableLiveData(false)
    val loadingMLD: LiveData<Boolean> = _loadingMLD

    /**
     * 当前分类下的文件总数（**含尚未加载进列表的**）
     *
     * 界面上的「已选择 N/M 项」与「是否已全选」都要用它。由 [refreshMediaTotal] 枚举一次后缓存——
     * 那两处会随每次勾选被调到，不能每次都去读盘。枚举没回来之前是 0。
     */
    private val _mediaTotalMLD = MutableLiveData(0)
    val mediaTotalMLD: LiveData<Int> = _mediaTotalMLD

    /**
     * 保存到相册的结果（成功条数 / 本次提交条数）
     *
     * 界面据此弹提示；写成事件式的「一次操作一次结果」，不在 VM 里拼文案。**界面消费完要调
     * [consumeSaveToAlbumResult] 清空**，否则页面重建后粘性值会把这句提示再弹一遍。
     */
    private val _saveToAlbumMLD = MutableLiveData<SaveToAlbumResult?>()
    val saveToAlbumMLD: LiveData<SaveToAlbumResult?> = _saveToAlbumMLD

    /**
     * 删除结果
     *
     * `code` 为 [ErrorCode.ERR_NONE] 表示全部删成功，[ErrorCode.SUB_ERR_OP_FAILED] 表示有文件没删掉；
     * `data` 恒为**删成功的那些路径**（不管整体成没成，删掉的部分界面上都得消失），`message` 是给界面
     * 兜底用的事实描述。文案由界面按 `code` 决定，VM 不拼本地化字符串。
     *
     * 与 [saveToAlbumMLD] 同理，界面消费完要调 [consumeDeleteResult] 清空。
     */
    private val _deleteResultMLD = MutableLiveData<OpResult<List<String>>?>()
    val deleteResultMLD: LiveData<OpResult<List<String>>?> = _deleteResultMLD

    /**
     * 外部存储不可用（一次性事件）
     *
     * 相册文件全在外部存储的应用目录下，存储不可用时列表必然是空的。不提示的话用户只会
     * 看到「相册什么都没有」。界面消费完要调 [consumeStorageUnavailable] 清空。
     */
    private val _storageUnavailableMLD = MutableLiveData<Boolean>()
    val storageUnavailableMLD: LiveData<Boolean> = _storageUnavailableMLD

    /**
     * 当前分类
     */
    var category = CATEGORY_ALL
        private set

    /**
     * 设备 U 盘同步状态（直接转发单例持有的 LiveData）
     *
     * 刻意不包一层 MutableLiveData：那会多一层粘性状态，还会漏掉订阅之前就发生的更新。
     */
    val usbSyncStateMLD: LiveData<UsbSyncState> get() = usbManager.syncStateMLD

    /**
     * **相册页口径**：能不能读设备端的盘
     *
     * 转发 [UsbManager.galleryUsbReadableMLD]（要求设备处于 PC 从机模式）。别和眼镜页那盏灯
     * （[UsbManager.usbOnlineMLD]）混用：那个不含设备模式，蓝牙模式下也会亮，这里必须是 false。
     */
    val usbReadableMLD: LiveData<Boolean> get() = usbManager.galleryUsbReadableMLD

    /**
     * 保护 [loadedFiles] / [generation] / [pager] 的锁
     *
     * 分页在 IO 线程追加，而编辑态的各操作在主线程读快照，两边都要过这把锁。
     */
    private val lock = Any()

    /**
     * 编辑过的文件版本号，用于让缩略图缓存失效
     */
    private val fileVersionMap = mutableMapOf<String, Long>()

    /**
     * 已加载的条目（分页只增不减，重置时清空）
     */
    private val loadedFiles = mutableListOf<JlFileInfo>()

    /**
     * 代次号，每次重置自增
     *
     * 分页是 suspend 的、会逐文件查取消，但一个已被取消的任务仍可能刚好读完并走到提交那一步。
     * 提交前比对代次号就能把这类结果丢掉，避免它把刚归零的游标写回去。
     */
    private var generation = 0

    private var pager: GalleryPager? = null

    /**
     * 是否有一页正在读
     *
     * 页脚自动加载、补页兜底、切分类都会触发 [loadNextPage]，靠它去重。主线程独占。
     */
    private var isPageLoading = false

    /**
     * 首屏是否还要继续往下填（填到 [FULL_LOAD_THRESHOLD] 或读到头为止）
     *
     * 由首次加载（[refresh] / [setCategory]）打开，[publishPage] 每投出一页判一次，填够就关——
     * 之后的上拉分页交回给用户滚动驱动。
     */
    private var fillToThreshold = false

    /**
     * 存储不可用是否已经提示过
     *
     * 相册会因下拉、切分类、同步完成反复刷新，没有这层去重会每次刷新弹一次。
     */
    private var storageUnavailableNotified = false

    private val usbManager: UsbManager by lazy { UsbManager.getInstance(getContext()) }

    /**
     * 重载：清理历史平铺文件、重新枚举目录，然后读第一页
     *
     * 进入页面、设备同步完成后调用。
     *
     * **刻意不像 [loadNextPage] 那样被 [isPageLoading] 挡住**：重载是用户/同步完成触发的，必须能
     * 压过在跑的那一轮。[prepareStorage] 会自增代次号，旧轮次的结果自然作废。
     */
    fun refresh() {
        //进来时的加载态是关键线索：上一次轮次没收尾的话它还是 true（见 [publishPage] 的作废分支）
        JL_Log.i(
            tag, "refresh",
            "category=${printCategory(category)}, loaded=${getCurrentOffset()}, loading=$isPageLoading"
        )
        isPageLoading = true
        _loadingMLD.value = true
        fillToThreshold = true
        val requestCategory = category
        viewModelScope.launch {
            //prepare 要枚举目录、删历史平铺文件，放 IO
            prepareStorage()
            publishPage(requestCategory)
        }
        refreshMediaTotal(requestCategory)
    }

    /**
     * 进页面时校正相册目录
     *
     * 分页器建立那一刻用户 UUID 可能还是默认值（登录还没完成）、设备也可能还没连上，那时解析出来
     * 的目录是错的，而分页器建好之后不会自己重算——不校正的话相册会一直空着，只有杀进程重开才
     * 恢复。目录没变就什么都不做（正常路径零开销），变了才重载一次。
     */
    fun refreshGalleryDirIfNeeded() {
        if (!FileUtil.isBusinessStorageAvailable(getContext())) {
            checkStorageState()
            return
        }
        //解析要碰磁盘(mkdir)，放在锁外
        val dir = resolveGalleryDir()
        //空目录（未登录/未连设备/刚解除配对）也要更新：分页器要切到 File("") 并作废游标，
        //否则刷新会按「追加一页」处理，旧列表清不掉。读盘侧（getPageData/getAllPaths）
        //已有空路径保护，不会去扫进程工作目录。
        val changed = synchronized(lock) { pager?.updateLocalDir(dir) } ?: false
        if (!changed) return
        JL_Log.w(tag, "refreshGalleryDirIfNeeded", "gallery dir changed to '${dir.path}', reload.")
        refresh()
    }

    /**
     * 消费「存储不可用」提示
     *
     * 一次性事件：界面弹过之后就清掉，页面重建时不会重复弹。
     */
    fun consumeStorageUnavailable() {
        if (_storageUnavailableMLD.value != true) return
        _storageUnavailableMLD.value = false
    }

    /**
     * 设备数据被清理（解除配对 / 恢复出厂设置）后重读相册
     *
     * 清理会删掉该设备的整个 `<uuid>/<mac>` 目录（含已同步进相册的文件），但 [loadedFiles] 是
     * 内存快照，界面还留着那些条目——不重读的话点开就是一片空白（Glide 拿到 ENOENT）。
     * 直接走 [refresh]：它会重新解析目录再读第一页，设备没了读到的自然就是空列表。
     */
    fun onDeviceDataCleared() {
        JL_Log.i(tag, "onDeviceDataCleared", "device data cleared, reload gallery.")
        refresh()
    }

    /**
     * 读下一页
     *
     * 页脚滚到可见、上一页没填满屏幕、切分类之后都调它。触发点很多，靠 [isPageLoading] 去重。
     */
    fun loadNextPage() {
        if (isPageLoading) {
            //加载态卡死时列表会一直空着，这条日志是区分「没被触发」与「被挡掉」的唯一线索
            JL_Log.d(tag, "loadNextPage", "previous round still running, ignore")
            return
        }
        isPageLoading = true
        _loadingMLD.value = true
        val requestCategory = category
        viewModelScope.launch { publishPage(requestCategory) }
    }

    /**
     * 切分类：更新分类并从头重读
     */
    fun setCategory(category: Int) {
        if (this.category == category) return
        JL_Log.i(tag, "setCategory", "category=${printCategory(category)}")
        this.category = category
        resetPaging()
        fillToThreshold = true
        loadNextPage()
        refreshMediaTotal(category)
    }

    /**
     * 枚举当前分类下的全部文件路径
     *
     * 「全选」要勾的是**整个相册**，而列表是惰性分页的——不能只勾已加载的那些，否则删完已加载的
     * 又冒出下一页，看着像没删干净。只列目录收路径，很便宜。
     */
    suspend fun getAllPaths(category: Int = this.category): List<String> =
        withContext(Dispatchers.IO) {
            val pager = obtainPager()
            if (pager.localDir.path.isEmpty()) {
                //同 getPageData：空路径是进程工作目录，枚举它会把「全选」指向不相干的地方
                JL_Log.w(tag, "getAllPaths", "gallery dir is empty, return empty list")
                return@withContext emptyList()
            }
            pager.listAllPaths(category)
        }

    /**
     * 文件被删掉之后修正总数
     *
     * 删的是本地文件，重算一次要读盘；直接按删除条数递减即可，剩下的条目数由列表自己维护。
     *
     * **只能在主线程调**：内部写的是 LiveData。
     */
    fun onFilesDeleted(count: Int) {
        if (count <= 0) return
        _mediaTotalMLD.value = ((_mediaTotalMLD.value ?: 0) - count).coerceAtLeast(0)
    }

    /**
     * 把选中的文件写进系统相册
     *
     * 每条都要整文件拷贝一遍，是这一串编辑操作里最耗时的一件，所以整个流程都留在 VM 里跑：界面把勾选的
     * 条目递进来就行，结果由 [saveToAlbumMLD] 报回去。
     *
     * 单条失败只记账不中断——其余文件该存还得存，最后按「成功几条」如实回报。
     */
    fun saveToAlbum(files: List<JlFileInfo>) {
        if (files.isEmpty()) return
        viewModelScope.launch {
            val successCount = withContext(Dispatchers.IO) {
                var count = 0
                files.forEach { info ->
                    val path = info.path
                    if (path.isNullOrEmpty()) return@forEach
                    val srcFile = File(path)
                    if (!srcFile.exists()) {
                        JL_Log.w(tag, "saveToAlbum", "file not found: $path")
                        return@forEach
                    }
                    try {
                        if (MediaStoreUtil.saveToMediaStore(srcFile, info.isVideo)) count++
                    } catch (e: Exception) {
                        JL_Log.e(tag, "saveToAlbum", "save failed for $path: $e")
                    }
                }
                count
            }
            _saveToAlbumMLD.value = SaveToAlbumResult(successCount, files.size)
        }
    }

    /**
     * 消费掉保存结果
     *
     * 界面弹完提示调一次。清空后页面再重建就不会重放这条结果了。
     *
     * 「已经是 null 就不动」不只是省事：观察者收到结果时会先消费再处理，而 `setValue(null)` 本身
     * 又会再派发一次——不挡一下，漏写判空守卫的观察者会陷入 null ↔ consume 的死循环。
     */
    fun consumeSaveToAlbumResult() {
        if (_saveToAlbumMLD.value == null) return
        _saveToAlbumMLD.value = null
    }

    /**
     * 删除给定的条目
     *
     * 界面负责把「勾选了哪些」定下来，逐文件删盘、清收藏、同步内存与缓存都在这里做完，结果经
     * [deleteResultMLD] 报回去。
     */
    fun deleteFiles(files: List<JlFileInfo>) {
        if (files.isEmpty()) return
        viewModelScope.launch { deleteByPaths(files.mapNotNull { it.path }) }
    }

    /**
     * 删除当前分类下的全部文件（含尚未加载进列表的）
     *
     * 「删整个相册」这一档要先把没进列表的路径枚举出来，枚举同样是耗时活，一并留在这里，免得界面为了
     * 凑参数自己起协程。
     */
    fun deleteAllFiles() {
        viewModelScope.launch { deleteByPaths(getAllPaths()) }
    }

    /**
     * 消费掉删除结果
     *
     * 界面处理完调一次（见 [consumeSaveToAlbumResult] 关于「已是 null 就不动」的说明）。
     */
    fun consumeDeleteResult() {
        if (_deleteResultMLD.value == null) return
        _deleteResultMLD.value = null
    }

    /**
     * 逐文件删除并透出结果
     *
     * 删不掉的（文件已被别处移除、无权限等）只记账不中断——其余文件该删还得删，最后按「成功几条」
     * 如实回报。
     */
    private suspend fun deleteByPaths(paths: List<String>) {
        if (paths.isEmpty()) return
        val deletedUrls = withContext(Dispatchers.IO) {
            val favoriteManager = FavoriteFileManager.getInstance()
            val deleted = mutableSetOf<String>()
            paths.forEach { path ->
                val file = File(path)
                if (file.exists() && file.delete()) {
                    deleted.add(path)
                } else {
                    JL_Log.w(tag, "deleteByPaths", "failed to delete $path")
                }
            }
            //删成功的这些一并从收藏里移除。批量一次——逐个 removeFavorite 就是逐个写一遍
            //SharedPreferences，删几百个文件要写几百次
            if (deleted.isNotEmpty()) {
                favoriteManager.removeFavorites(deleted)
            }
            deleted
        }
        //内存里的已加载列表要同步移除，否则会与磁盘不一致；总数跟着减，勾选文案里的「共 M 项」与
        //「全选」判定才不会停在旧值上
        removeLoaded(deletedUrls)
        onFilesDeleted(deletedUrls.size)
        //文件删光后日期目录会空留着，顺手收掉
        pruneEmptyDateFolders()
        val failedCount = paths.size - deletedUrls.size
        _deleteResultMLD.value = OpResult(
            op = OP_DELETE_FILES,
            code = if (failedCount == 0) ErrorCode.ERR_NONE else ErrorCode.SUB_ERR_OP_FAILED,
            message = if (failedCount == 0) {
                null
            } else {
                "failed to delete $failedCount of ${paths.size} files"
            },
            data = deletedUrls.toList(),
        )
    }

    /**
     * 枚举一次当前分类下的文件总数
     *
     * 枚举只列目录收路径（很便宜），所以每次重载 / 切分类都重新算一遍。这个数只给界面用（勾选文案里的
     * 「共 M 项」、删除范围确认），**不参与加载策略**——加载策略只看 [FULL_LOAD_THRESHOLD]。
     */
    private fun refreshMediaTotal(requestCategory: Int) {
        viewModelScope.launch {
            if (!FileUtil.isBusinessStorageAvailable(getContext())) {
                // 与 getPageData 同理：别让 getAllPaths 去枚举 File("")
                _mediaTotalMLD.value = 0
                return@launch
            }
            val total = getAllPaths(requestCategory).size
            //期间切了分类或重载了，这次结果作废
            if (category != requestCategory) return@launch
            _mediaTotalMLD.value = total
        }
    }

    /**
     * 游标归零并清空已加载列表
     *
     * 刻意不碰磁盘：切分类会走到这里，若在这里重新枚举日期目录就成了主线程磁盘 IO。
     * 分类只影响过滤，目录集合没变，不需要重新枚举——存储真的变了请走 [refresh]。
     *
     * 代次号同样要自增：切分类时可能正好有一个旧分类的分页读完了、正要提交，不自增的话它会
     * 把刚归零的游标又写回去。
     *
     * 还要**把加载态一并清掉**：被作废的那一轮读到 null（或发现分类变了）就直接返回了，不会回来
     * 收尾。不在这里清的话，[isPageLoading] 会永远是 true，后续 [loadNextPage] 全被挡住、loading
     * 也会一直挂在那儿。
     */
    fun resetPaging() {
        synchronized(lock) {
            generation++
            loadedFiles.clear()
            pager?.resetCursor()
        }
        isPageLoading = false
        _loadingMLD.value = false
    }

    /**
     * 已加载条数
     */
    fun getCurrentOffset(): Int = synchronized(lock) { loadedFiles.size }

    /**
     * 已加载的条目快照
     *
     * 返回副本：主线程的编辑操作与 IO 的分页会并发访问，直接给出内部列表会撞
     * `ConcurrentModificationException`。编辑态能勾选的必然是已加载的条目，所以过滤这份前缀
     * 是完整的。
     */
    fun getFileList(): List<JlFileInfo> = synchronized(lock) { loadedFiles.toList() }

    /**
     * 从已加载列表里移除（删除文件后同步内存与缓存，避免与磁盘不一致）
     */
    fun removeLoaded(paths: Collection<String>) {
        if (paths.isEmpty()) return
        synchronized(lock) {
            loadedFiles.removeAll { paths.contains(it.path) }
            paths.forEach { fileVersionMap.remove(it) }
        }
        //文件没了，它的时长缓存也不会再被读到
        MediaCacheRepository.getInstance().removeByPaths(paths)
    }

    /**
     * 当前分页游标
     *
     * 媒体预览据此从网格读到的位置继续往下读。
     */
    fun getPagerCursor(): GalleryPager.Cursor? = synchronized(lock) { pager?.cursor }

    fun updateFileVersion(path: String, version: Long) {
        synchronized(lock) { fileVersionMap[path] = version }
    }

    /**
     * 收藏判定，供分页器按分类过滤
     */
    fun isFavorite(path: String): Boolean = FavoriteFileManager.getInstance().isFavorite(path)

    /**
     * 请求设备文件同步（顶部 Import 按钮 / 失败重试）
     */
    fun requestUsbSync() {
        usbManager.requestSync()
    }

    /**
     * 执行同步（多选弹窗确认后）
     */
    fun syncUsbFiles(files: List<UsbFileInfo>) {
        usbManager.syncFiles(files)
    }

    /**
     * 取消同步 / 收起待选弹窗
     */
    fun cancelUsbSync() {
        usbManager.cancelSync()
    }

    /**
     * 相册页可见性变化
     *
     * USB 授权界面只能在 App 前台拉起，单例据此决定何时补发申请。
     */
    fun setGalleryVisible(visible: Boolean) {
        usbManager.setGalleryVisible(visible)
    }

    /**
     * 读一页并投递出去
     *
     * 必须在调用前把 [isPageLoading] 置位（由 [refresh] / [loadNextPage] 负责）。
     *
     * 两个「作废」分支都**刻意不动加载态**：能走到作废，说明必然有一次更新的轮次（[resetPaging]
     * 或 [refresh]）已经接手，由那一轮负责收尾；在这里写会把它的状态踩掉。
     */
    private suspend fun publishPage(requestCategory: Int) {
        //第一页的判定要在读之前取，读完 loadedFiles 已经变了
        val isFirstPage = getCurrentOffset() == 0
        //读盘：列目录 + 逐文件取媒体元数据 + 查时长缓存，都不能压在主线程
        val nextItems = withContext(Dispatchers.IO) { getPageData(requestCategory) }
        if (nextItems == null) {
            JL_Log.w(
                tag, "publishPage",
                "page discarded for $requestCategory, isPageLoading=$isPageLoading"
            )
            return
        }
        //首屏补齐是后台行为，没人盯着页脚转圈，不必为动画压时间
        if (!isFirstPage && !fillToThreshold) delay(PAGE_LOAD_DELAY_MS.milliseconds)
        if (category != requestCategory) {
            JL_Log.w(
                tag, "publishPage",
                "category changed, discard data for $requestCategory, isPageLoading=$isPageLoading"
            )
            return
        }
        val isEnd = nextItems.isEmpty()
        isPageLoading = false
        // 顺序要紧：先把 loading 关掉再投页面。反过来的话全屏 loading 会盖在刚渲染的列表上
        _loadingMLD.value = false
        _pageMLD.value = GalleryPage(
            items = nextItems,
            isFirstPage = isFirstPage,
            isEnd = isEnd,
        )
        //「读到几条」是判断列表为空的第一个分水岭：这里没打出条目数，就说明卡在读盘之前
        JL_Log.i(
            tag, "publishPage",
            "publish ${nextItems.size} items, isFirstPage=$isFirstPage, isEnd=$isEnd" +
                    ", loaded=${getCurrentOffset()}"
        )
        //首屏填到阈值（或读到头）就收手，之后的上拉分页交回给用户滚动驱动
        if (isEnd || getCurrentOffset() >= FULL_LOAD_THRESHOLD) {
            fillToThreshold = false
        }
        if (fillToThreshold) loadNextPage()
    }

    /**
     * 按「当前」设备解析相册目录（`<userUUID>/<mac>/gallery`）
     *
     * 两个输入都可能还没就绪：UID 要等登录成功（`UserConfigKit.getUserInfo().uid`），mac 要等设备
     * 连上（历史为空时解析不出来）。所以**每次都要重新解析**，不能缓存——一旦在没就绪时定死，
     * 分页器整个生命周期都会指向错目录，只有杀进程重开才会恢复。未登录时
     * [FileUtil.createFunctionFolder] 会返回空串，这里就是 `File("")`，枚举不到任何目录。
     */
    private fun resolveGalleryDir(): File =
        File(FileUtil.createFunctionFolder(getContext(), null, FileUtil.DIR_GALLERY))

    /**
     * 检查业务存储根并发出提示
     *
     * 相册文件全在业务根（外部应用目录，外部不可用时是内部 `filesDir/app_storage`）下，
     * 目录解析不出来时列表必然是空的；不提示的话用户只会看到「相册什么都没有」，容易误以为是文件被删了。
     */
    private fun checkStorageState() {
        val available = FileUtil.isBusinessStorageAvailable(getContext())
        if (available) {
            storageUnavailableNotified = false
            return
        }
        JL_Log.w(tag, "checkStorageState", "business root unavailable, gallery will be empty")
        if (storageUnavailableNotified) return
        storageUnavailableNotified = true
        _storageUnavailableMLD.value = true
    }

    /**
     * 重新枚举存储并清掉历史平铺文件
     */
    private suspend fun prepareStorage() {
        // 无条件查一次：存储恢复后要把「已提示过」的标志复位，否则下次再坏掉就不再提示
        checkStorageState()
        if (!FileUtil.isBusinessStorageAvailable(getContext())) {
            // 不要再用 File("") 往下走：空路径是进程工作目录，既枚举不到相册，也会把分页器
            // 指到错地方；直接交给界面提示，等存储恢复后的下一次 refresh 再重建
            return
        }
        //先纠正目录：后面几步(清平铺文件 / 收空目录 / 重新枚举)都要用新目录。
        //目录为空（未登录/未连设备/刚解除配对）时**不能早退**：必须照样 updateLocalDir 并把
        //generation/loadedFiles/游标清零，否则 publishPage 会按「追加一页」处理，旧列表一直留在界面上。
        //读盘侧（getPageData/getAllPaths）已有空路径保护，不会扫进程工作目录。
        val galleryDir = resolveGalleryDir()
        val pager = obtainPager()
        //路径里带着 userUUID 与 mac，相册「一直是空的」时靠它定位是哪一段不对
        JL_Log.i(
            tag, "prepareStorage",
            "gallery dir=${galleryDir.absolutePath}, mac=${DeviceUtil.getDeviceMac()}"
        )
        synchronized(lock) { pager.updateLocalDir(galleryDir) }
        if (galleryDir.path.isNotEmpty()) {
            val deleted = withContext(Dispatchers.IO) { pager.cleanLegacyFlatFiles() }
            if (deleted > 0) {
                JL_Log.i(tag, "prepareStorage", "cleaned $deleted legacy flat files")
            }
            //老版本删文件留下的空目录在这里一次性收干净
            pruneEmptyDateFolders()
        }
        synchronized(lock) {
            generation++
            loadedFiles.clear()
            pager.invalidateStorage()
        }
    }

    /**
     * 收掉空掉的日期目录
     *
     * **同步期间不动**：同步是「先建目录、再往里写文件」，目录刚建好而文件还没落盘的那一瞬它是空的，
     * 这时收掉会让正在跑的拷贝直接失败。
     *
     * 收完**刻意不动游标**：分页器缓存的目录列表这一轮里仍然自洽（被删掉的目录再读出来就是 0 条，
     * 不会让下标错位），真要重新枚举时 [prepareStorage] 会连同代次号一起重置。
     */
    private suspend fun pruneEmptyDateFolders() {
        if (UsbManager.isSyncing()) return
        val pager = synchronized(lock) { pager } ?: return
        if (pager.localDir.path.isEmpty()) return
        val deleted = withContext(Dispatchers.IO) { pager.pruneEmptyDateFolders() }
        if (deleted > 0) {
            JL_Log.i(tag, "pruneEmptyDateFolders", "deleted $deleted empty date folders")
        }
    }

    /**
     * 读下一页
     *
     * @return 本页条目；已读到头时为空列表；**本次结果因中途被重置而作废时返回 null**
     */
    private suspend fun getPageData(category: Int): List<GalleryItem.Media>? {
        if (!FileUtil.isBusinessStorageAvailable(getContext())) {
            // 存储不可用时直接给空页，让本轮正常收尾（loading 要关掉）；不能落到
            // obtainPager()/File("") 上按进程工作目录扫盘。
            // **这里在 IO 线程**，不能调 checkStorageState()（内部写 LiveData 会崩），
            // 提示已经由主线程的 prepareStorage() 发过了
            return emptyList()
        }
        val pager = synchronized(lock) { pager } ?: return emptyList()
        if (pager.localDir.path.isEmpty()) {
            //分页器可能在登录/连设备之前就建好了，目录是 File("")；不能按它去扫进程工作目录
            return emptyList()
        }
        val startGeneration = synchronized(lock) { generation }

        //读盘不持锁：列目录 + 逐文件取元数据都是慢操作，持锁会把主线程的读取卡住
        val result = pager.readPage(category)

        val committed = synchronized(lock) {
            if (generation != startGeneration) {
                false
            } else {
                pager.commit(result)
                loadedFiles.addAll(result.files)
                true
            }
        }
        if (!committed) {
            JL_Log.w(tag, "getPageData", "discard stale page, generation changed")
            return null
        }
        return result.files.map { it.toMedia() }
    }

    private fun obtainPager(): GalleryPager = synchronized(lock) {
        pager ?: GalleryPager.create(getContext()).also { pager = it }
    }

    private fun JlFileInfo.toMedia(): GalleryItem.Media {
        val filePath = path ?: ""
        return GalleryItem.Media(
            url = filePath,
            time = createTime ?: "",
            //日期头用同年简写，标题那边才用完整的 dateFormated
            dateGroup = dateGroup ?: "",
            isVideo = isVideo,
            duration = durationFormated,
            version = synchronized(lock) { fileVersionMap[filePath] } ?: 0L,
            isFavorite = isFavorite(filePath),
        )
    }

    /**
     * 设备连接状态变化
     *
     * 相册目录是 `<userUUID>/<mac>/gallery`，两个段都要等外部就绪：用户 UUID 要等登录成功、
     * mac 要等设备连上（历史为空时 `getDeviceMac()` 解析不出来）。所以设备一连上就补一次校正，
     * 不能只靠进页面——设备在相册页停留期间连上的话，页面不会重进。
     */
    private val btEventCallback = object : BTRcspEventCallback() {

        override fun onConnection(device: BluetoothDevice?, status: Int) {
            if (status != StateCode.CONNECTION_OK) return
            refreshGalleryDirIfNeeded()
        }

        override fun onSwitchConnectedDevice(device: BluetoothDevice?) {
            //换设备等于整个目录换掉
            refreshGalleryDirIfNeeded()
        }
    }

    init {
        RCSPController.getInstance()?.addBTRcspEventCallback(btEventCallback)
    }

    override fun destroy() {
        RCSPController.getInstance()?.removeBTRcspEventCallback(btEventCallback)
        super.destroy()
    }

    /**
     * 一次分页的结果
     *
     * @param items       本页条目（已按当前分类过滤）
     * @param isFirstPage 是否是第一页（界面据此决定整体替换还是追加）
     * @param isEnd       是否已读到底
     */
    data class GalleryPage(
        val items: List<GalleryItem.Media>,
        val isFirstPage: Boolean,
        val isEnd: Boolean,
    )

    /**
     * 一次「保存到相册」的结果
     *
     * @param successCount 成功写进相册的条数
     * @param totalCount   本次提交的条数
     */
    data class SaveToAlbumResult(
        val successCount: Int,
        val totalCount: Int,
    )
}
