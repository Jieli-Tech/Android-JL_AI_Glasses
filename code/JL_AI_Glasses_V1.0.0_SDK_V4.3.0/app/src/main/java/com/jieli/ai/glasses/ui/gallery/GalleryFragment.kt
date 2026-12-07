/**
 * Des:
 * author: Bob
 * date: 2026/05/16
 * Copyright: Jieli Technology
 * Modify date:
 * Modified by:
 */

package com.jieli.ai.glasses.ui.gallery

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Observer
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.chad.library.adapter.base.QuickAdapterHelper
import com.chad.library.adapter.base.loadState.LoadState
import com.chad.library.adapter.base.loadState.leading.LeadingLoadStateAdapter
import com.google.android.material.snackbar.Snackbar
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.ai.glasses.data.model.translation.TabData
import com.jieli.ai.glasses.databinding.FragmentGalleryBinding
import com.jieli.ai.glasses.tool.device.DeviceDataCleaner
import com.jieli.ai.glasses.tool.http.FavoriteFileManager
import com.jieli.ai.glasses.tool.usb.UsbManager
import com.jieli.ai.glasses.tool.usb.UsbSyncState
import com.jieli.ai.glasses.tool.usb.bean.UsbFileInfo
import com.jieli.ai.glasses.ui.MainActivity
import com.jieli.ai.glasses.ui.base.BaseActivity
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.dialog.ConfirmDialog
import com.jieli.ai.glasses.ui.gallery.adapter.GalleryAdapter
import com.jieli.ai.glasses.ui.gallery.bean.GalleryItem
import com.jieli.ai.glasses.ui.gallery.bean.JlFileInfo
import com.jieli.ai.glasses.ui.widget.adapter.LoadMoreStateAdapter
import com.jieli.ai.glasses.ui.widget.adapter.PullLoadStateAdapter
import com.jieli.ai.glasses.ui.widget.adapter.TabAdapter
import com.jieli.ai.glasses.ui.widget.decoration.CommonItemDecoration
import com.jieli.ai.glasses.ui.widget.dialog.TipsDialog
import com.jieli.ai.glasses.ui.widget.dialog.usb.UsbSyncFileDialog
import com.jieli.ai.glasses.util.IntentConst
import com.jieli.ai.glasses.util.PermissionUtil
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.ai.glasses.util.getView
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.isShow
import com.jieli.ai.glasses.util.show
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.JL_Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import permissions.dispatcher.NeedsPermission
import permissions.dispatcher.OnPermissionDenied
import permissions.dispatcher.OnShowRationale
import permissions.dispatcher.PermissionRequest
import permissions.dispatcher.RuntimePermissions
import java.io.File

/**
 * 相册页
 *
 * 只负责本地相册的**展示与编辑交互**（浏览、收藏、删除、保存到相册、分享）。分页读取、分类过滤、
 * 设备 U 盘同步的状态与动作都在 [GalleryVM] 里，本页只观察它的状态去渲染、把用户操作转发回去。
 */
@RuntimePermissions
class GalleryFragment : BaseFragment() {
    companion object {
        private const val COLUMN_COUNT = 4
        private const val DONE_BANNER_DURATION_MS = 2_000L

        /**
         * 等用户勾选的静默期
         *
         * 查到新文件后先只亮出导入栏、不弹弹窗；用户这么久没动作就自己收掉，免得一条提示栏永远挂在
         * 那儿。期间下拉不再触发同步（见 [canStartPullLoad]）。取值与录音页的
         * `AIRecordFragment.IMPORT_BAR_TIMEOUT_MS` 保持一致——两页的入口是同一套交互，静默时长
         * 不一样用户会觉得是「有时候收得掉、有时候收不掉」。
         */
        private const val AWAIT_SELECTION_TIMEOUT_MS = 20_000L

        /**
         * 触发下拉加载所需的下拉距离
         *
         * 列表已经在顶部时 RecyclerView 不会滚动，没有滚动事件可用，只能按手指位移自己判。
         */
        private const val PULL_TRIGGER_DISTANCE_DP = 48

        /**
         * 下拉加载的兜底时长
         *
         * 正常收尾由同步状态驱动，这里只防「USB 侧一个状态都没吐出来」时首项一直转圈。取值要盖得住
         * 一次设备枚举（实测几十个文件约 7 秒）。
         */
        private const val PULL_LOAD_TIMEOUT_MS = 15_000L

        fun newInstance(): GalleryFragment = GalleryFragment()
    }

    private lateinit var binding: FragmentGalleryBinding
    private lateinit var adapter: GalleryAdapter

    /**
     * 内容适配器 + 首尾加载状态的组合器
     */
    private lateinit var adapterHelper: QuickAdapterHelper

    /**
     * 分页页脚（加载中/已到底）
     */
    private lateinit var loadMoreAdapter: LoadMoreStateAdapter

    /**
     * 下拉加载首项（USB 在线时去读设备端文件）
     */
    private lateinit var pullLoadAdapter: PullLoadStateAdapter

    /**
     * 分类 Tab（与翻译记录页/日程提醒页共用 [TabAdapter]）
     */
    private lateinit var tabAdapter: TabAdapter
    private val viewModel: GalleryVM by viewModels()
    private val handler = Handler(Looper.getMainLooper())

    /**
     * 相册页是否在前台
     *
     * 相册只是底部 Tab 之一，返回键拦截要据此判断自己还该不该管这个返回键。ViewPager2 会把非当前页
     * 压到 STARTED，所以 onPause 能如实反映「离开了这个 Tab」。
     */
    private var isPageResumed = false

    /**
     * 当前正在显示的同步提示条
     *
     * 持有引用只为了在进编辑模式时把它收掉：提示条浮在底部，会和编辑工具栏叠在一起。
     */
    private var syncSnackbar: Snackbar? = null

    /**
     * 等待存储权限期间暂存的待保存文件
     *
     * API 28 及以下把文件写进系统相册要 WRITE_EXTERNAL_STORAGE，权限申请是异步的：
     * 先把用户勾选的结果留在这里，授权回调回来接着保存，别让用户重新勾一遍。
     */
    private var pendingSaveFiles: List<JlFileInfo> = emptyList()

    /**
     * 同步完成横幅的自动收起
     */
    private val hideDoneBanner = Runnable {        if (!isAdded || view == null) return@Runnable
        binding.tvImportDoneLayout.gone()
        //横幅收完不留导入入口：这一轮同步已经收尾，要再来一次走下拉加载
        refreshUsbBarVisibility()
    }

    /**
     * 等用户勾选的静默期收尾（见 [AWAIT_SELECTION_TIMEOUT_MS]）
     */
    private val hideAwaitSelectionRunnable = Runnable {
        if (!isAdded || view == null) return@Runnable
        viewModel.cancelUsbSync()
    }

    /**
     * 下拉加载的兜底收尾（见 [PULL_LOAD_TIMEOUT_MS]）
     */
    private val finishPullLoadRunnable = Runnable { finishPullLoad() }

    /**
     * 监听 MediaPreviewActivity 返回结果，仅编辑后刷新对应 item
     */
    private val mediaPreviewLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        JL_Log.i(TAG, "mediaPreviewLauncher", "returned, resultCode=${result.resultCode}")
        if (result.resultCode == Activity.RESULT_OK) {
            val editedPath = result.data?.getStringExtra(IntentConst.EDITED_FILE_PATH)
            JL_Log.i(TAG, "mediaPreviewLauncher", "edit detected, refreshing item: $editedPath")
            if (!editedPath.isNullOrBlank()) {
                viewModel.updateFileVersion(editedPath, System.currentTimeMillis())
                adapter.refreshSingleItem(editedPath)
            } else {
                tryToLoadFiles() // fallback: 未获取到路径时全量刷新
            }
        }
    }

    private val usbSyncStateObserver = Observer<UsbSyncState> { state ->
        renderUsbSyncState(state)
    }

    private val usbReadableObserver = Observer<Boolean> { available ->
        renderUsbReadable(available)
    }

    /**
     * 新到的一页
     *
     * 「第一页整体替换还是追加」「页脚是否显示已到底」「空态是否显示」都是展示层判断，由这里按
     * ViewModel 报出的事实来画。
     */
    private val galleryPageObserver = Observer<GalleryVM.GalleryPage> { page ->
        if (!isFragmentValid) {
            //这一页会被丢掉，而 pageMLD 是粘性的、不会补发——列表就此停在空，必须留痕
            JL_Log.w(
                TAG, "galleryPageObserver",
                "fragment invalid, page dropped. items=${page.items.size}"
            )
            return@Observer
        }
        if (page.isFirstPage) {
            adapter.setInitialData(page.items)
        } else {
            adapter.appendPageData(page.items)
        }
        //「读到了没画上去」这类问题就靠这一条分水岭：items 有值而 mediaCount 还是 0 就是适配器侧的事
        JL_Log.i(
            TAG, "galleryPageObserver",
            "isFirstPage=${page.isFirstPage}, items=${page.items.size}, isEnd=${page.isEnd}" +
                    ", mediaCount=${adapter.getMediaCount()}"
        )
        val isEmpty = adapter.getMediaCount() == 0
        // 页脚状态必须如实反映「还有没有数据」：
        // - 空列表用 LoadState.None：页脚不显示，而且 BRVAH 的 loadAction() 只认 NotLoading，
        //   于是它不会再触发加载。之前这里写成 `NotLoading(isEnd && count > 0)`，空列表时会得到
        //   `NotLoading(endOfPaginationReached = false)` —— 等于告诉 BRVAH「还有数据」，
        //   它就一页接一页地加载空页：加载框一闪一闪、空态也被反复重绑着上下跳。
        // - 有数据时如实报 isEnd，「已到底」才显示页脚并停止加载。
        adapterHelper.trailingLoadState =
            if (isEmpty) LoadState.None else LoadState.NotLoading(page.isEnd)
        // 首页结果落地后才允许显示空态，避免进页面时先闪一下 view_empty
        adapter.isStateViewEnable = isEmpty
        // 空列表就没什么可编辑的：收起「编辑」按钮，并退出编辑模式——否则会留下
        // 「编辑按钮没了、编辑工具栏还挂着『已选择 0 项』」的矛盾界面
        refreshEditAction()
        if (isEmpty && adapter.isEditMode) {
            adapter.isEditMode = false
        }
    }

    /**
     * 是否正在读页
     *
     * 首屏还没有任何条目时用全屏 loading，翻页则交给页脚转圈。
     */
    private val galleryLoadingObserver = Observer<Boolean> { loading ->
        if (!isAdded || view == null) return@Observer
        if (!loading) {
            dismissLoading()
            return@Observer
        }
        if (adapter.getMediaCount() == 0) {
            showLoading(getString(R.string.loading))
        } else {
            adapterHelper.trailingLoadState = LoadState.Loading
        }
    }

    /**
     * 删除结果
     *
     * 删成功的条目先落界面（不管整体成没成，这些条目都得从列表里消失），文案按结果码决定——只有
     * 遇到不认识的码才退回 VM 给的事实描述。
     */
    private val deleteResultObserver = Observer<OpResult<List<String>>?> { result ->
        if (!isAdded || view == null) return@Observer
        //判空必须在前：消费会把值置回 null，而置空本身又派发一次，先消费后判空就成死循环了
        result ?: return@Observer
        viewModel.consumeDeleteResult()
        val deletedUrls = result.data.orEmpty().toSet()
        // 直接从 adapter 中移除已删除的 item，不必重新分页
        if (deletedUrls.isNotEmpty()) {
            adapter.removeItemsByUrls(deletedUrls)
            refreshEditAction()
            // 删掉的文件也从收藏里移除了，收藏 Tab 的有无可能要跟着变
            loadTabData()
            // 延迟重置编辑模式的全选/取消全选按钮状态
            handler.postDelayed({
                binding.tvSelectAll.show()
                binding.tvSelectNone.gone()
            }, 300)
        }
        // 删空了就退出编辑模式：空列表留在编辑态是个死胡同（编辑按钮已收起，
        // 工具栏还挂着「已选择 0 项」）；顺带补一页，删空后没有滚动事件去触发翻页
        if (adapter.getMediaCount() == 0) {
            adapter.isEditMode = false
            viewModel.loadNextPage()
        }
        val msg = when (result.code) {
            ErrorCode.ERR_NONE -> getString(R.string.delete_result, deletedUrls.size)
            ErrorCode.SUB_ERR_OP_FAILED ->
                getString(R.string.delete_partial_failed, deletedUrls.size)

            else -> result.message ?: getString(R.string.delete_failed)
        }
        if (result.isSuccess()) showSuccess(msg) else showError(msg)
    }

    /**
     * 列表状态回调
     *
     * 编辑态的界面切换与勾选数/收藏态刷新都收在这里，与
     * [com.jieli.ai.glasses.ui.ai.adapter.AIChatRecordAdapter] 的状态回调同形。
     */
    private val adapterStateListener = object : GalleryAdapter.OnStateListener {

        override fun onEditMode(isEditMode: Boolean) {
            //编辑态进出必须留痕：它一次改动三处显隐（底部 EditTabView、顶部工具栏、USB 栏），
            //出「两套 UI 同屏」的问题时没有这条就只能靠录屏还原
            JL_Log.i(TAG, "onEditMode", "isEditMode=$isEditMode, isAdded=$isAdded, hasView=${view != null}")
            if (!isAdded || view == null) return
            (requireActivity() as? MainActivity)?.let { activity ->
                if (isEditMode) activity.showEditTabs() else activity.hideEditTabs()
            }
            if (isEditMode) binding.rvTab.gone() else binding.rvTab.show()
            if (isEditMode) binding.clToolbar.gone() else binding.clToolbar.show()
            if (isEditMode) binding.clToolbarEdit.show() else binding.clToolbarEdit.gone()
            // 编辑模式下把 U 盘同步相关的界面一起收掉（提示条浮在底部，也会和工具栏叠在一起），
            // 退出时按「设备可用且确实有内容」恢复
            if (isEditMode) dismissSyncSnackbar()
            refreshUsbBarVisibility()
        }

        override fun onSelectedItem(selectedItems: List<GalleryItem.Media>) {
            if (!isAdded || view == null) return
            refreshSelectionUi()

            // 选中项全部已收藏则显示「取消收藏」，否则显示「收藏」
            val favoriteManager = FavoriteFileManager.getInstance()
            val allFavorited = selectedItems.isNotEmpty() &&
                    selectedItems.all { favoriteManager.isFavorite(it.url) }
            (requireActivity() as? MainActivity)?.onFavoriteChange(allFavorited)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentGalleryBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initUI()
        addObservers()
    }

    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        onRequestPermissionsResult(requestCode, grantResults)
    }

    override fun onResume() {
        super.onResume()
        isPageResumed = true
        //校正相册目录：分页器建立时用户 UUID 可能还是默认值、设备也可能还没连上，
        //那时解析出来的目录是错的，靠这里进页面时补一次（目录没变则零开销）
        viewModel.refreshGalleryDirIfNeeded()
        //USB 授权界面只能在 App 前台拉起，UsbManager 会把后台期间的申请推迟到这里补发
        viewModel.setGalleryVisible(true)
    }

    override fun onPause() {
        super.onPause()
        isPageResumed = false
        viewModel.setGalleryVisible(false)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        JL_Log.i(TAG, "onDestroyView", "vm=$viewModel")
        (requireActivity() as? MainActivity)?.hideEditTabs()
        dismissUsbSyncDialog()
        dismissSyncSnackbar()
        handler.removeCallbacks(hideDoneBanner)
        handler.removeCallbacks(hideAwaitSelectionRunnable)
        handler.removeCallbacks(finishPullLoadRunnable)
    }

    private fun initUI() {
        //先建好列表（含分页页脚），再发起首屏加载——加载流程会去改页脚状态
        setupFileList()
        setupTabs()
        setupUsbSync()
        setupBackIntercept()
        tryToLoadFiles()
        binding.btnAction.setOnClickListener {
            //问 adapter 而不是 viewModel：惰性分页下刚进页面时已加载列表还是空的，
            //用它判空会让早点的用户看到「暂无文件」
            if (adapter.getMediaCount() == 0) {
                showTips(getString(R.string.no_files_available))
                return@setOnClickListener
            }
            //传输期间不许进编辑模式：两套操作界面叠在一起会打架，何况编辑里的删除/分享会动到正在
            //往相册里落的那批文件
            if (UsbManager.isSyncing()) {
                showTips(getString(R.string.usb_sync_busy))
                return@setOnClickListener
            }
            //编辑态的界面切换由 adapterStateListener.onEditMode 统一处理
            adapter.isEditMode = true
        }
        binding.btnSetting.setOnClickListener {
            //传输期间同样不许走开：设置页里的「相册自动保存」等开关会直接影响正在跑的同步
            if (UsbManager.isSyncing()) {
                showTips(getString(R.string.usb_sync_busy))
                return@setOnClickListener
            }
            CommonActivity.startActivity(
                requireContext(),
                GallerySetFragment::class.java.canonicalName,
            )
        }
        refreshSelectionUi()
        binding.tvSelectAll.setOnClickListener {
            //全选 = 当前已加载的全部（分享/收藏也只作用于这些）
            adapter.selectAll()
        }
        binding.tvSelectNone.setOnClickListener {
            adapter.deselectAll()
        }
        binding.tvEditFinish.setOnClickListener {
            adapter.isEditMode = false

            if (viewModel.category == GalleryVM.CATEGORY_FAVORITE) {
                // 收藏态可能刚变过，重新拉一遍列表
                tryToLoadFiles()
            }
        }
    }

    private fun addObservers() {
        JL_Log.i(TAG, "addObservers", "vm=$viewModel")
        //用 viewLifecycleOwner 观察，视图销毁时自动反注册，不必手工 removeObserver
        viewModel.pageMLD.observe(viewLifecycleOwner, galleryPageObserver)
        viewModel.loadingMLD.observe(viewLifecycleOwner, galleryLoadingObserver)
        viewModel.usbSyncStateMLD.observe(viewLifecycleOwner, usbSyncStateObserver)
        viewModel.usbReadableMLD.observe(viewLifecycleOwner, usbReadableObserver)
        //总数是异步枚举出来的，可能晚于列表到达，到了要刷新勾选文案里的「共 M 项」
        viewModel.mediaTotalMLD.observe(viewLifecycleOwner) { refreshSelectionUi() }
        //保存到相册是 VM 里的耗时活，这里只把结果画成一句提示
        viewModel.saveToAlbumMLD.observe(viewLifecycleOwner) { result ->
            //判空在前，理由同 deleteResultObserver
            result ?: return@observe
            viewModel.consumeSaveToAlbumResult()
            showTips(
                getString(
                    R.string.save_to_album_result,
                    result.successCount,
                    result.totalCount
                )
            )
        }
        viewModel.deleteResultMLD.observe(viewLifecycleOwner, deleteResultObserver)
        //外部存储不可用时相册必然为空：提示一次并消费掉，避免页面重建重复弹
        viewModel.storageUnavailableMLD.observe(viewLifecycleOwner) { unavailable ->
            if (!isFragmentValid || unavailable != true) return@observe
            viewModel.consumeStorageUnavailable()
            showTips(getString(R.string.storage_unavailable_tips))
        }
        //设备被解除配对会连带删掉它的本地目录（含已同步进来的照片），这里只把事件转给 VM 重读，
        //不重读的话列表会留下点开是空白的死路径
        DeviceDataCleaner.deviceDataClearedMLD.observe(viewLifecycleOwner) {
            viewModel.onDeviceDataCleared()
        }
    }

    /**
     * 保存按钮点击：将选中文件保存到系统相册
     *
     * 只做「取勾选 + 交给 VM」，逐文件写相册的耗时流程在 [GalleryVM.saveToAlbum] 里，结果经
     * [GalleryVM.saveToAlbumMLD] 回来弹提示。
     */
    fun onEditSaveClick() {
        val saveFiles = resolveCheckedFiles()
        JL_Log.i(TAG, "onEditSaveClick", "checked items count=${saveFiles.size}")
        if (saveFiles.isEmpty()) {
            showTips(getString(R.string.tips_no_file_selected))
            return
        }
        //API 28 及以下写系统相册要 WRITE_EXTERNAL_STORAGE；没有就先申请，
        //授权回调里接着保存。不申请的话 insert 必然抛 SecurityException，
        //用户只会看到「已保存到相册 (0/N)」这种没头没脑的结果。
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            !PermissionUtil.hasWriteStoragePermission(requireContext())
        ) {
            pendingSaveFiles = saveFiles
            showPermissionTipsDialog(getString(R.string.save_album_permission_tips))
            writeStoragePermissionAllowWithPermissionCheck()
            return
        }

        viewModel.saveToAlbum(saveFiles)
    }

    @NeedsPermission(value = [Manifest.permission.WRITE_EXTERNAL_STORAGE])
    fun writeStoragePermissionAllow() {
        dismissPermissionTipsDialog()
        val files = pendingSaveFiles
        pendingSaveFiles = emptyList()
        if (files.isNotEmpty()) {
            viewModel.saveToAlbum(files)
        }
    }

    @OnShowRationale(value = [Manifest.permission.WRITE_EXTERNAL_STORAGE])
    fun showStoragePermissionRationale(request: PermissionRequest) {
        request.proceed()
    }

    @OnPermissionDenied(value = [Manifest.permission.WRITE_EXTERNAL_STORAGE])
    fun onStoragePermissionDenied() {
        pendingSaveFiles = emptyList()
        dismissPermissionTipsDialog()
        showTips(
            getString(
                R.string.tips_permission_denied,
                getString(R.string.read_write_storage_permission)
            )
        )
    }

    /**
     * 分享按钮点击
     */
    @SuppressLint("QueryPermissionsNeeded")
    fun onEditShareClick() {
        val shareFiles = resolveCheckedFiles()
        if (shareFiles.isEmpty()) {
            showTips(getString(R.string.tips_no_file_selected))
            return
        }

        val uris = shareFiles.map { info ->
            androidx.core.content.FileProvider.getUriForFile(
                requireContext(),
                "${requireContext().packageName}.provider",
                File(info.path!!)
            )
        }

        val mimeType = when {
            shareFiles.any { it.isVideo } && shareFiles.any { !it.isVideo } -> "*/*"
            shareFiles.any { it.isVideo } -> "video/*"
            else -> "image/*"
        }

        val intent = Intent().apply {
            action = if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE
            type = mimeType
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (uris.size == 1) {
                putExtra(Intent.EXTRA_STREAM, uris.first())
            } else {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            }
            // 添加 ClipData（Android 上分享 URI 的推荐做法，可提高兼容性）
            clipData = android.content.ClipData.newRawUri(null, uris.first()).apply {
                uris.drop(1).forEach { addItem(android.content.ClipData.Item(it)) }
            }
        }

        // 先用 grantUriPermission 预授权所有匹配的接收方，解决 createChooser 不传递 FLAG_GRANT_* 的问题
        val resInfoList = requireContext().packageManager.queryIntentActivities(intent, 0)
        for (resInfo in resInfoList) {
            val targetPkg = resInfo.activityInfo.packageName
            uris.forEach { uri ->
                requireContext().grantUriPermission(
                    targetPkg,
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }

        val chooser = Intent.createChooser(intent, getString(R.string.edit_action_share))
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(chooser)
    }

    /**
     * 收藏按钮点击
     * @param isFavorite 切换后的收藏状态
     */
    fun onEditFavoriteClick(isFavorite: Boolean) {
        val targetFiles = resolveCheckedFiles()
        if (targetFiles.isEmpty()) {
            showTips(getString(R.string.tips_no_file_selected))
            (requireActivity() as? MainActivity)?.onFavoriteChange(!isFavorite)
            return
        }

        val paths = targetFiles.map { it.path!! }
        val favoriteManager = FavoriteFileManager.getInstance()
        if (isFavorite) {
            val addedCount = favoriteManager.addFavorites(paths)
            JL_Log.i(TAG, "onEditFavoriteClick", "added $addedCount favorites")
            showTips(getString(R.string.favorite_added, addedCount))
        } else {
            val removedCount = favoriteManager.removeFavorites(paths)
            JL_Log.i(TAG, "onEditFavoriteClick", "removed $removedCount favorites")
            showTips(getString(R.string.favorite_removed, removedCount))
        }

        // 刷新列表中对应 item 的收藏状态
        adapter.updateFavoriteState(paths, isFavorite)
        // 收藏状态变了，收藏 Tab 的有无可能要跟着变
        loadTabData()
    }

    /**
     * 删除按钮点击
     */
    fun onEditDeleteClick() {
        val deleteFiles = resolveCheckedFiles()
        if (deleteFiles.isEmpty()) {
            showTips(getString(R.string.tips_no_file_selected))
            return
        }

        //相册文件多到分页（> 阈值）且这次把已加载的全勾上了：勾选并不覆盖相册里剩下的那些，先问一句
        //删哪一档——这是唯一可能让用户「以为删完了、结果又冒出来」的情形
        val loadedCount = adapter.getMediaCount()
        val totalCount = viewModel.mediaTotalMLD.value ?: 0
        if (totalCount > loadedCount && adapter.getCheckedCount() == loadedCount) {
            showDeleteScopeDialog(loadedCount, totalCount)
            return
        }

        // 弹出确认对话框
        ConfirmDialog.show(childFragmentManager) { confirmed ->
            if (confirmed) viewModel.deleteFiles(deleteFiles)
        }
    }

    /**
     * 删除范围确认
     *
     * 只在「已加载的全勾上 + 相册还有没加载进来的文件」时弹（见 [onEditDeleteClick]）。相册文件在阈值
     * 内时列表就是整个相册，不存在这个歧义，走普通确认即可。两个出口都直接开删——这个弹窗本身就是
     * 确认，不再叠一层。
     *
     * @param loadedCount 已加载（也就是本次勾选）的条数
     * @param totalCount  相册文件总数
     */
    private fun showDeleteScopeDialog(loadedCount: Int, totalCount: Int) {
        val tag = "DeleteScopeDialog"
        //防止连点弹出多个
        if (childFragmentManager.findFragmentByTag(tag) != null) return
        TipsDialog.Builder()
            .title(getString(R.string.tips))
            .content(
                getString(R.string.delete_scope_tips, totalCount, loadedCount),
                isBold = false
            )
            .cancelBtn(getString(R.string.delete_scope_loaded, loadedCount)) { _, _ ->
                //只删列表里看得见的那些
                viewModel.deleteFiles(
                    adapter.selectedItems.map { JlFileInfo.fromFile(File(it.url)) }
                )
            }
            .confirmBtn(getString(R.string.delete_scope_all, totalCount)) { _, _ ->
                //删整个相册：没加载进列表的路径由 VM 自己枚举出来
                viewModel.deleteAllFiles()
            }
            .build()
            .show(childFragmentManager, tag)
    }

    /**
     * 把勾选的条目还原成文件信息
     *
     * 直接按路径重建，不去和「已加载前缀」（`GalleryVM.getFileList()`）求交集——勾选只可能来自列表里
     * 已有的条目，两者本来就等价，这样少一处耦合。这里只要路径与是否视频，重建很便宜。
     */
    private fun resolveCheckedFiles(): List<JlFileInfo> =
        adapter.getCheckedItems().map { JlFileInfo.fromFile(File(it)) }

    /**
     * 下拉加载的手势识别
     *
     * 列表已经在顶部时 RecyclerView 根本不滚动（连 DRAGGING 都不进），BRVAH 那套「首个内容项 attach」
     * 的触发在这里挡不干净——进页面、数据变化后重新布局都会命中，于是每次进相册都去查一遍设备端。
     * 索性自己判手指位移：**只在列表已经到顶时**累计下拉距离，够 [PULL_TRIGGER_DISTANCE_DP] 就触发。
     *
     * 到顶之前的下拉都被列表自己吃掉（那是正常滚动），所以「从下往上滑到顶再反向拉」也成立——累计器
     * 在到顶那一刻才开始算。返回 false：点击与滚动照常交给 RecyclerView。
     */
    private fun setupPullLoadGesture() {
        val threshold = ViewUtil.dp2px(requireContext(), PULL_TRIGGER_DISTANCE_DP)
        binding.rvGallery.addOnItemTouchListener(object : RecyclerView.OnItemTouchListener {
            private var lastY = 0f
            private var pulledDistance = 0f
            private var triggered = false

            override fun onInterceptTouchEvent(
                recyclerView: RecyclerView,
                event: MotionEvent,
            ): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        lastY = event.y
                        pulledDistance = 0f
                        triggered = false
                    }

                    MotionEvent.ACTION_MOVE -> {
                        if (triggered) return false
                        if (recyclerView.canScrollVertically(-1)) {
                            //还没到顶：这段位移属于正常滚动，不计入
                            pulledDistance = 0f
                        } else {
                            pulledDistance = (pulledDistance + event.y - lastY).coerceAtLeast(0f)
                        }
                        lastY = event.y
                        if (pulledDistance >= threshold) {
                            triggered = true
                            tryTriggerPullLoad()
                        }
                    }
                }
                return false
            }

            override fun onTouchEvent(recyclerView: RecyclerView, event: MotionEvent) = Unit

            override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) = Unit
        })
    }

    /**
     * 尝试触发一次下拉加载
     *
     * 不满足条件就什么都不做（连「加载中」都不亮）：USB 不在线、上一轮还在拉、或者正处在等用户勾选的
     * 静默期——最后这条就是「静默等待期间不再触发下拉同步」的落点。
     */
    private fun tryTriggerPullLoad() {
        if (pullLoadAdapter.isLoading || !canStartPullLoad()) return
        //invokeLoad 会置成「加载中」并回调 onLoad，与 BRVAH 自动触发走的是同一条路
        pullLoadAdapter.invokeLoad()
    }

    /**
     * 下拉加载的前置条件
     *
     * 下拉拉的是设备端文件，所以 USB 必须「能读盘」（相册页口径，见 `UsbManager.galleryUsbReadableMLD`）；
     * 等用户勾选的静默期里也不再触发，否则每拉一次都要重新枚举一遍设备端；编辑模式里同理——那时
     * 用户是在挑文件，往下滑一下就把设备查询带起来太容易误触。
     */
    private fun canStartPullLoad(): Boolean =
        viewModel.usbReadableMLD.value == true &&
                !adapter.isEditMode &&
                viewModel.usbSyncStateMLD.value !is UsbSyncState.AwaitingSelection

    /**
     * 下拉加载
     *
     * 读一次设备端有没有新文件，结果由 [renderUsbSyncState] 收尾——有新文件只亮出导入栏等用户点
     * 「选择文件」、没有就提示、失败给重试。之所以让下拉兼任设备文件的入口：设备端没有新文件时导入栏
     * 是收起的，那之后要再来一次就只剩这一条路。
     */
    private fun onPullLoad() {
        viewModel.requestUsbSync()
        //兜底：USB 侧若因「已有任务在跑 / 权限待决」没有吐出任何状态，别让首项一直转圈
        handler.removeCallbacks(finishPullLoadRunnable)
        handler.postDelayed(finishPullLoadRunnable, PULL_LOAD_TIMEOUT_MS)
    }

    /**
     * 结束下拉加载：收起首项、重新上膛
     *
     * 收尾由同步状态驱动（[renderUsbSyncState] 的收尾状态），[PULL_LOAD_TIMEOUT_MS] 只是兜底。
     *
     * 刻意用 `NotLoading(false)` 而不是 `Complete`：`endOfPaginationReached = true` 会让首部适配器
     * 之后**再也**不触发加载；防重入靠 [tryTriggerPullLoad] 里的 isLoading 判断，不靠这个标志。
     */
    private fun finishPullLoad() {
        handler.removeCallbacks(finishPullLoadRunnable)
        adapterHelper.leadingLoadState = LoadState.NotLoading(false)
    }

    /**
     * 重载：把列表清干净，然后请 ViewModel 重新枚举存储并读第一页
     *
     * 枚举目录、清理历史平铺文件、读页、loading 的开关都在 ViewModel 里，结果经 [galleryPageObserver]
     * / [galleryLoadingObserver] 回来；这里只负责把界面上残留的列表状态复位。
     */
    private fun tryToLoadFiles() {
        //整表重载会把列表连同勾选一起清掉，编辑态留着就是「工具栏挂着已选 0 项、列表全未勾选」
        //的悬空界面（USB 授权被拒后的失败态就会走到这里），先退出来
        exitEditMode()
        resetListState()
        viewModel.refresh()
    }

    private fun setupFileList() {
        // 条目点击走 BRVAH 的 setOnItemClickListener；不要在 adapter 的 onBind 里绑 itemView，
        // 那会覆盖掉 BRVAH 在 onCreateViewHolder 里注册的这个监听
        adapter = GalleryAdapter(adapterStateListener).apply {
            setOnItemClickListener { _, _, position ->
                val item = getItem(position) as? GalleryItem.Media
                    ?: return@setOnItemClickListener
                // 编辑模式下点击即勾选，否则进预览
                if (isEditMode) updateSelectedItem(item) else onItemClick(item)
            }
            // 空态用 BRVAH 的 stateView（与翻译记录页/日程提醒页同一套 + 共享的 view_empty）。
            // 这里只装视图不打开，等首页结果落地再开，避免加载期间闪一下空态
            stateView = requireContext().getView(R.layout.view_empty).apply {
                findViewById<TextView>(R.id.tvTips).text =
                    getString(R.string.no_files_available)
                findViewById<TextView>(R.id.tvDesc).text =
                    getString(R.string.take_photo_with_glasses)
            }
        }
        // 分页页脚（加载中/已到底）交给 BRVAH 的尾适配器：它滚到可见时会自动回调 onLoad，
        // 所以不需要再自己写滚动监听。
        // attachTo 会构建 helper 并把 ConcatAdapter 挂到 RecyclerView，别再单独 setAdapter
        loadMoreAdapter = LoadMoreStateAdapter(
            onLoad = { viewModel.loadNextPage() },
            onRetry = { viewModel.loadNextPage() },
            //编辑模式只操作已加载的条目：上拉不再往列表里补本地文件
            canLoad = { !adapter.isEditMode },
        ).apply {
            // 内容不足一屏时的自动补页就靠它：页脚可见时会走 onViewAttachedToWindow → loadAction
            // → 加载下一页，直到填满屏幕或没有更多。
            //
            // 刻意**不调** checkDisableLoadMoreIfNotFullPage()：按 4.0.3 的源码，那个方法会在
            // 「数据不满足一屏幕」时把 mNotFullPageNextLoadFlag 置 true 去**挡住** loadAction，
            // 正好把这里需要的补页停掉——它是「不满屏就暂停加载」的刹车，不是补页开关。
            isAutoLoadMore = true
        }
        // 下拉加载交给 BRVAH 的首适配器（与页脚对称）承载「加载中」这一项与状态机。**触发不用它的
        // 自动机制**：那个机制挂在「首个内容项 attach」上，进页面、翻回顶部、数据变化后重新布局都算，
        // 拦不干净就会每次进相册都去查一遍设备端。这里改成自己判下拉手势（见 setupPullLoadGesture），
        // 于是 isAllowLoading 恒为 false。
        pullLoadAdapter = PullLoadStateAdapter().apply {
            setOnLeadingListener(object : LeadingLoadStateAdapter.OnLeadingListener {

                override fun onLoad() {
                    onPullLoad()
                }

                override fun isAllowLoading(): Boolean = false
            })
        }
        adapterHelper = QuickAdapterHelper.Builder(adapter)
            .setLeadingLoadStateAdapter(pullLoadAdapter)
            .setTrailingLoadStateAdapter(loadMoreAdapter)
            .attachTo(binding.rvGallery)
        //初始态是 LoadState.None，而首部适配器只认 NotLoading 才会触发加载，先上膛
        adapterHelper.leadingLoadState = LoadState.NotLoading(false)
        setupPullLoadGesture()

        val gridLayoutManager = GridLayoutManager(requireContext(), COLUMN_COUNT)
        // 核心：动态计算每个 Item 所占的网格数
        gridLayoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                // ConcatAdapter 的排布是 [下拉加载首项?][内容…][分页页脚?]：首项可见时内容整体
                // 后移一位，直接拿全局位置当内容位置会错位（末条媒体会被撑成整行）
                val leadingCount = adapterHelper.leadingLoadStateAdapter?.itemCount ?: 0
                val contentPosition = position - leadingCount
                if (contentPosition < 0) return COLUMN_COUNT
                if (contentPosition >= adapter.itemCount) return COLUMN_COUNT
                return when (adapter.getItemViewType(contentPosition)) {
                    // 媒体缩略图每行 COLUMN_COUNT 个，日期头与首尾加载项独占整行
                    GalleryAdapter.TYPE_IMAGE, GalleryAdapter.TYPE_VIDEO -> 1
                    else -> COLUMN_COUNT
                }
            }
        }

        binding.rvGallery.layoutManager = gridLayoutManager
    }

    private fun onItemClick(item: GalleryItem.Media) {
        lifecycleScope.launch(Dispatchers.IO) {
            val intent = Intent(requireActivity(), MediaPreviewActivity::class.java)
            val bundle = Bundle()
            val category = viewModel.category
            //已加载前缀本身就是按当前分类过滤过的（过滤发生在分页器里），不必再筛一遍
            val fileList = viewModel.getFileList()
            val index =
                fileList.indexOfFirst { item.url == it.path && item.time == it.createTime }
            JL_Log.i(TAG, "onItemClick", "url=${item.url}, index=$index, loaded=${fileList.size}")
            if (index != -1) {
                bundle.putInt(IntentConst.FILE_INDEX, index)
                //必须自己包一层 ArrayList：getFileList() 是 `toList()` 的快照，已加载条目恰好
                //只有 1 个时它给的是 Collections.SingletonList，强转 ArrayList 会抛
                //ClassCastException —— 表现为「相册只有一张图时点开预览就闪退」
                bundle.putParcelableArrayList(IntentConst.FILE_LIST, ArrayList(fileList))
                // 预览只能拿到已加载前缀，滑到末尾要能继续读，所以把游标与分类一并带过去
                viewModel.getPagerCursor()?.let { cursor ->
                    bundle.putInt(IntentConst.PAGER_FOLDER_INDEX, cursor.folder)
                    bundle.putInt(IntentConst.PAGER_FILE_INDEX, cursor.file)
                }
                bundle.putInt(IntentConst.PAGER_CATEGORY, category)
                withContext(Dispatchers.Main) {
                    bundle.putParcelable(IntentConst.FILE_INFO, fileList[index])
                    intent.putExtra(IntentConst.MEDIA_TYPE, item.isVideo)
                    intent.putExtra(IntentConst.BUNDLE_DATA, bundle)
                    mediaPreviewLauncher.launch(intent)
                }
            } else {
                JL_Log.e(TAG, "onItemClick", "not found file: ${item.url}")
            }
        }
    }

    /**
     * 刷新编辑态的勾选文案
     *
     * 「全选」= 已加载的条目全部勾上（分享/收藏这类操作只作用于列表里已有的这些）。文案里的分母是
     * **相册总数**（含尚未加载的，见 [GalleryVM.mediaTotalMLD]）：它比已加载数大时就说明还有没进列表
     * 的文件，删除前会再确认一次范围。总数是异步枚举出来的，可能晚于列表到达，所以这里既被勾选变化
     * 调、也被总数变化调。
     */
    private fun refreshSelectionUi() {
        if (!isAdded || view == null) return
        val loaded = adapter.getMediaCount()
        val total = viewModel.mediaTotalMLD.value ?: 0
        val checked = adapter.getCheckedCount()
        // 未选中任何文件 → 只显示「全选」
        // 选中部分文件 → 只显示「全选」
        // 已加载的全部勾上 → 只显示「取消全选」
        val allChecked = loaded > 0 && checked == loaded
        if (allChecked) binding.tvSelectAll.gone() else binding.tvSelectAll.show()
        if (allChecked) binding.tvSelectNone.show() else binding.tvSelectNone.gone()
        binding.tvSelectTip.text = if (total > 0) {
            getString(R.string.selected_items_total, checked, total)
        } else {
            //总数还没枚举出来，先只报已选
            getString(R.string.selected_items, checked)
        }
    }

    /**
     * 列表没有数据时收起「编辑」按钮
     *
     * 删除不会产生新页，光靠「新到一页」的观察者刷不到，所以删除之后也要主动调一次。
     */
    private fun refreshEditAction() {
        if (adapter.getMediaCount() > 0) binding.btnAction.show() else binding.btnAction.gone()
    }

    /**
     * 退出编辑模式
     *
     * 统一出口：只改 [GalleryAdapter.isEditMode]，勾选的清空与界面切回浏览态都在它的 setter 里
     * （清勾选集合 + 回调 [adapterStateListener] 收起编辑工具栏/编辑 Tab）。**不重载列表**——退出
     * 编辑不代表列表要重读，需要重读的路径自己再调 [tryToLoadFiles]。
     *
     * 设备端 USB 上线（见 [renderUsbReadable]）与整表重载（见 [tryToLoadFiles]）都走这里：编辑态
     * 与导入流程、与「列表刚被清空重载」都不相容。正在跑的删除是 VM 里的独立任务，退出编辑不会
     * 影响它，结果照常由 [deleteResultObserver] 落到列表上。
     */
    private fun exitEditMode() {
        if (!adapter.isEditMode) return
        adapter.isEditMode = false
    }

    /**
     * 分类 Tab
     *
     * 与翻译记录页/日程提醒页同一套（[TabAdapter] + `item_tab` + `CommonItemDecoration`），
     * 分类本身挂在 [TabData.data] 上，避免再维护一份 id 到枚举的映射。
     */
    private fun setupTabs() {
        tabAdapter = TabAdapter().apply {
            setOnItemClickListener { _, _, position ->
                val item = getItem(position) ?: return@setOnItemClickListener
                if (isSelectedItem(item)) return@setOnItemClickListener
                //传输期间不许切分类：切了要把列表整体重读，此刻既没必要，也会把用户的注意力从进度上
                //带走（与编辑/设置/下拉的拦截口径一致：传输中只许看）
                if (UsbManager.isSyncing()) {
                    showTips(getString(R.string.usb_sync_busy))
                    return@setOnItemClickListener
                }
                selectedItem = item
                // 先把界面上旧分类的列表清掉，再让 VM 切分类并从头读
                resetListState()
                viewModel.setCategory(item.data as? Int ?: GalleryVM.CATEGORY_ALL)
            }
        }
        binding.rvTab.layoutManager =
            LinearLayoutManager(requireContext(), RecyclerView.HORIZONTAL, false)
        binding.rvTab.adapter = tabAdapter
        binding.rvTab.addItemDecoration(
            CommonItemDecoration(
                requireContext(),
                ContextCompat.getColor(requireContext(), R.color.transparent),
                RecyclerView.HORIZONTAL, ViewUtil.dp2px(requireContext(), 16)
            )
        )
        loadTabData()
    }

    /**
     * 分类 Tab 的数据
     *
     * 收藏 Tab 只在确实有收藏时才出现：收藏为空时点进去必然是空列表，没必要给这个入口。
     * 收藏状态会变（编辑态里收藏/取消收藏、删除文件会顺带清收藏），那些路径之后都要重新调一次。
     */
    private fun loadTabData() {
        val tabs = mutableListOf(
            TabData(GalleryVM.CATEGORY_ALL, getString(R.string.all), GalleryVM.CATEGORY_ALL),
            TabData(GalleryVM.CATEGORY_VIDEO, getString(R.string.videos), GalleryVM.CATEGORY_VIDEO),
            TabData(GalleryVM.CATEGORY_PHOTO, getString(R.string.images), GalleryVM.CATEGORY_PHOTO),
        )
        if (FavoriteFileManager.getInstance().getFavoriteCount() > 0) {
            tabs.add(
                TabData(
                    GalleryVM.CATEGORY_FAVORITE,
                    getString(R.string.edit_action_favorite),
                    GalleryVM.CATEGORY_FAVORITE
                )
            )
        }
        tabAdapter.submitList(tabs)

        // 当前分类还在就保持选中；不在了（收藏被清空）就退回「全部」，并让 VM 跟着切
        val selected = tabs.firstOrNull { (it.data as? Int) == viewModel.category }
        if (selected != null) {
            tabAdapter.selectedItem = selected
        } else {
            tabAdapter.selectedItem = tabs.first()
            resetListState()
            viewModel.setCategory(GalleryVM.CATEGORY_ALL)
        }
    }

    /**
     * 只复位界面上的列表状态
     *
     * [GalleryAdapter.clear] 会顺带清掉勾选并回调 `onSelectedItem`，编辑态的全选/取消全选按钮
     * 因此会跟着复位；页脚也要回到「可继续加载」，否则上一轮的「已到底」会挡着新的分类不放。
     */
    private fun resetListState() {
        //清之前打一次：这个数就是用户此刻看到的条数，清完恒为 0，没有诊断价值
        JL_Log.i(TAG, "resetListState", "mediaCount=${adapter.getMediaCount()}")
        adapter.clear()
        adapterHelper.trailingLoadState = LoadState.NotLoading(false)
    }

    private fun setupUsbSync() {
        binding.tvSyncDeviceFiles.setOnClickListener {
            //导入栏只在「查到了新文件、等用户勾选」时露出来，所以这颗按钮的语义就是打开选择弹窗；
            //其余状态（理论上按钮不可见）按「再查一次」处理
            val state = viewModel.usbSyncStateMLD.value
            if (state is UsbSyncState.AwaitingSelection) {
                showUsbSyncDialog(state.files)
            } else {
                viewModel.requestUsbSync()
            }
        }
        //失败态的重试入口
        binding.tvRetrySyncDeviceFiles.setOnClickListener { viewModel.requestUsbSync() }
        renderUsbReadable(viewModel.usbReadableMLD.value == true)
    }

    /**
     * 返回键拦截
     *
     * 两种情形由相册页接管，其余一律返回 false 交回宿主：
     * - 正在传输：与切 Tab 一样先弹二次确认（中止导入），别让用户以为「返回没反应」；
     * - 编辑态：返回 = 退出编辑模式，不离开页面。
     *
     * 装在 Activity 的拦截器上（[BaseActivity.onBackPressedIntercept]），每次视图重建重装一遍。
     * **不适用时必须返回 false**：相册只是底部 Tab 之一，其它页面按返回键得照常生效（MainActivity
     * 上是「再按一次退出应用」），所以这里不能像全屏子页面（翻译记录 / AI 对话记录）那样无脑 true。
     */
    private fun setupBackIntercept() {
        (requireActivity() as? BaseActivity)?.onBackPressedIntercept = {
            when {
                !isPageResumed -> false

                UsbManager.isSyncing() -> {
                    //与切 Tab 共用同一套确认弹窗；返回键在 Tab 页上不等于「离开」，确认后停在原地
                    (requireActivity() as? MainActivity)?.confirmLeaveGalleryWhileImporting()
                    true
                }

                adapter.isEditMode -> {
                    adapter.isEditMode = false
                    true
                }

                else -> false
            }
        }
    }

    private fun renderUsbReadable(available: Boolean) {
        JL_Log.i(TAG, "renderUsbReadable", "available=$available, isAdded=$isAdded")
        //USB 上线/下线都退出编辑模式：上线后接的是导入流程（授权弹窗、查询/失败/完成提示栏），
        //编辑工具栏与那套界面会叠在一起；下线则已无文件可编辑。初始化时 [exitEditMode] 是空操作
        //（编辑态本来就是关的），不会白跑一遍 hideEditTabs。
        exitEditMode()
        //可用不等于有内容：设备刚上线时还没有查询结果，栏本身要等状态给出内容再露出来
        if (available) refreshUsbBarVisibility() else binding.llUsbDeviceState.gone()
    }

    /**
     * 把 [UsbManager] 的状态画成界面
     *
     * 全部界面变化都由状态驱动，页面重建后 observe 到粘性状态即可恢复现场。
     *
     * **「导入设备文件」提示栏只在 [UsbSyncState.AwaitingSelection] 里出现**：设备端没有新文件、
     * 同步已收尾、同步失败都不该再挂着这个入口（留着的下场是用户点了只得到一句「没有新的文件需要
     * 同步」）。这之后的入口是下拉加载——USB 在线时下拉就是去读一次设备文件。
     */
    private fun renderUsbSyncState(state: UsbSyncState) {
        if (!isAdded || view == null) return
        JL_Log.i(TAG, "renderUsbSyncState", "state=$state")
        //静默期只在「等用户勾选」期间计时，离开这个状态就撤掉——留着它过一会儿还会回来把界面踩掉
        //（比如等待期间拔盘进了失败态，20 秒后又被它清成空闲）
        handler.removeCallbacks(hideAwaitSelectionRunnable)
        when (state) {
            is UsbSyncState.Idle -> {
                binding.clImportingLayout.gone()
                binding.llImportFailedLayout.gone()
                binding.tvImportDoneLayout.gone()
                binding.llUsbInsertingLayout.gone()
                dismissUsbSyncDialog()
            }

            is UsbSyncState.Querying -> {
                binding.llUsbInsertingLayout.gone()
                binding.llImportFailedLayout.gone()
                binding.tvImportDoneLayout.gone()
                binding.clImportingLayout.show()
                binding.tvTransferring.text = getString(R.string.usb_sync_querying)
                //查询没有进度可言，用不确定态跑动画
                binding.lpiProgress.isIndeterminate = true
                binding.tvProgressText.text = ""
            }

            is UsbSyncState.AwaitingSelection -> {
                binding.clImportingLayout.gone()
                binding.llUsbInsertingLayout.show()
                //只亮出导入栏、不弹选择弹窗：用户点「选择文件」才开。静默等待期一到就自己收掉，
                //期间下拉不再触发同步（见 canStartPullLoad）；弹窗已经开着说明用户在操作，不计时
                if (childFragmentManager.findFragmentByTag(UsbSyncFileDialog.TAG) == null) {
                    handler.postDelayed(hideAwaitSelectionRunnable, AWAIT_SELECTION_TIMEOUT_MS)
                }
            }

            is UsbSyncState.Syncing -> {
                binding.llUsbInsertingLayout.gone()
                binding.llImportFailedLayout.gone()
                binding.tvImportDoneLayout.gone()
                binding.clImportingLayout.show()
                binding.tvTransferring.text = getString(R.string.transferring_files)
                binding.lpiProgress.isIndeterminate = false
                binding.lpiProgress.max = state.total
                binding.lpiProgress.progress = state.done
                binding.tvProgressText.text = "${state.done}/${state.total}"
            }

            is UsbSyncState.Completed -> onSyncCompleted(state.copied)
            is UsbSyncState.Failed -> renderUsbSyncFailed(state.error)
        }
        //查询/同步还在跑就让下拉的首项继续转（页面顶部的进度条也在一起显示）；收尾状态才收首项
        if (state !is UsbSyncState.Querying && state !is UsbSyncState.Syncing) {
            finishPullLoad()
        }
        refreshUsbBarVisibility()
    }

    /**
     * 同步栏（llUsbDeviceState）整体的显隐
     *
     * 容器自带背景与上下内边距，内部一个可见子项都没有时会留下一枚空胶囊，所以它的可见性必须是
     * 「USB 可用」与「内部确实有内容」的与。子项的显隐由各状态分支负责，这里只做汇总。
     *
     * 编辑模式下整条栏都收掉：「导入设备文件」入口、失败/权限被拒提示、完成横幅都是**浏览态**的
     * 交代，而编辑工具栏就贴在它下面，同屏出现就是两套操作界面（权限被拒那条尤其赖着不走）。
     * 只隐藏容器、不改子项状态——退出编辑模式时按子项各自的状态原样恢复，否则「导入设备文件」
     * 这类入口会被一次性抹掉、再也回不来。
     *
     * 传输中的进度条也一并收：进编辑模式本来就被 `UsbManager.isSyncing()` 挡着（见编辑按钮的点击
     * 处理），真跑着同步时根本进不来。
     */
    private fun refreshUsbBarVisibility() {
        if (adapter.isEditMode) {
            binding.llUsbDeviceState.gone()
            JL_Log.i(TAG, "refreshUsbBarVisibility", "editMode=true, hide usb bar")
            return
        }
        val hasContent = binding.llUsbInsertingLayout.isShow() ||
                binding.clImportingLayout.isShow() ||
                binding.tvImportDoneLayout.isShow() ||
                binding.llImportFailedLayout.isShow()
        val isShow = viewModel.usbReadableMLD.value == true && hasContent
        if (isShow) {
            binding.llUsbDeviceState.show()
        } else {
            binding.llUsbDeviceState.gone()
        }
        //USB 栏该不该露全看这一条汇总：显隐不对时能直接看出是哪个子项在撑着
        JL_Log.d(
            TAG, "refreshUsbBarVisibility",
            "editMode=false, usbReadable=${viewModel.usbReadableMLD.value}, " +
                    "inserting=${binding.llUsbInsertingLayout.isShow()}, " +
                    "importing=${binding.clImportingLayout.isShow()}, " +
                    "done=${binding.tvImportDoneLayout.isShow()}, " +
                    "failed=${binding.llImportFailedLayout.isShow()}, bar=$isShow"
        )
    }

    private fun onSyncCompleted(copied: List<File>) {
        binding.clImportingLayout.gone()
        if (copied.isEmpty()) {
            //手动点 Import / 下拉但已全部同步，必须给个交代，不能静默无反应
            showTips(getString(R.string.usb_sync_no_new_files))
            return
        }
        // 新文件落在今天的日期目录（也就是最新的目录），重载第一页就能看到。
        // 不做「外科式插入」是因为插入会让分页游标错位，后续翻页会重复或跳项。
        tryToLoadFiles()
        binding.tvImportDoneLayout.text =
            getString(R.string.files_has_been_imported, copied.size)
        binding.tvImportDoneLayout.show()
        handler.removeCallbacks(hideDoneBanner)
        handler.postDelayed(hideDoneBanner, DONE_BANNER_DURATION_MS)
    }

    private fun renderUsbSyncFailed(error: BaseError) {
        binding.clImportingLayout.gone()
        binding.tvImportDoneLayout.gone()
        //收尾了就不再挂「导入设备文件」入口，失败的交代由下面这块 + Snackbar 给
        binding.llUsbInsertingLayout.gone()
        binding.llImportFailedLayout.show()
        //失败/中途掉线时已经拷进来的那些文件是落盘的，必须重载一次列表让它们露面——不刷的话用户
        //只看到一条错误提示，会以为一个文件都没传进来（拔盘、退出 PC 从机模式都走这条）
        tryToLoadFiles()
        //SDK 的 code2Msg 给的是英文，中文界面下要靠 subCode 映射到本地化文案
        val msg = when (error.subCode) {
            ErrorCode.SUB_ERR_NO_PERMISSION -> getString(R.string.usb_sync_permission_denied)
            ErrorCode.SUB_ERR_STORAGE_OFFLINE -> getString(R.string.usb_detached)
            ErrorCode.SUB_ERR_INSUFFICIENT_SPACE -> getString(R.string.usb_sync_no_space)
            ErrorCode.SUB_ERR_WRITE_DATA -> getString(R.string.usb_sync_write_failed)
            UsbManager.SUB_ERR_STORAGE_UNAVAILABLE -> getString(R.string.storage_unavailable_tips)
            ErrorCode.SUB_ERR_IO_EXCEPTION,
            ErrorCode.SUB_ERR_NOT_FOUND_DATA,
            ErrorCode.SUB_ERR_FILE_STORAGE_NOT_MATCH -> getString(R.string.usb_sync_read_failed)

            else -> error.message ?: getString(R.string.fail_to_transfer)
        }
        binding.tvImportFailedMsg.text = msg
        dismissSyncSnackbar()
        syncSnackbar = Snackbar.make(binding.root, msg, Snackbar.LENGTH_LONG).also { it.show() }
    }

    private fun showUsbSyncDialog(files: List<UsbFileInfo>) {
        //弹窗开着就是「用户在操作」，静默期不再计时，否则弹窗会在用户挑文件时自己关掉
        handler.removeCallbacks(hideAwaitSelectionRunnable)
        UsbSyncFileDialog.show(
            childFragmentManager,
            files,
            onConfirm = { selected -> viewModel.syncUsbFiles(selected) },
            //用户取消选择：保持 USB 通讯待命，回到空闲，之后还能用手动 Import 再来一次
            onCancel = { viewModel.cancelUsbSync() },
        )
    }

    private fun dismissUsbSyncDialog() {
        (childFragmentManager.findFragmentByTag(UsbSyncFileDialog.TAG) as? DialogFragment)?.dismiss()
    }

    /**
     * 收起当前正在显示的同步提示条
     */
    private fun dismissSyncSnackbar() {
        syncSnackbar?.dismiss()
        syncSnackbar = null
    }

    /**
     * 取消正在进行的设备文件同步
     *
     * 由外部（离开相册页前的二次确认）调用；界面复位交给状态观察，这里只补一句提示。
     */
    fun cancelImport() {
        viewModel.cancelUsbSync()
        if (!isAdded || view == null) return
        showTips(getString(R.string.import_aborted))
    }
}
