package com.jieli.ai.glasses.ui.ai.record

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.chad.library.adapter.base.QuickAdapterHelper
import com.chad.library.adapter.base.loadState.LoadState
import com.chad.library.adapter.base.loadState.leading.LeadingLoadStateAdapter
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Config
import com.jieli.ai.glasses.data.model.ai.AIRecordItem
import com.jieli.ai.glasses.data.model.translation.TabData
import com.jieli.ai.glasses.databinding.FragmentAiRecordBinding
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIAuthGate
import com.jieli.ai.glasses.tool.ai.doubao.recognition.model.TranscribeAudioParam
import com.jieli.ai.glasses.tool.record.AIRecordManager
import com.jieli.ai.glasses.tool.record.bean.RecordInfo
import com.jieli.ai.glasses.ui.ai.adapter.AIRecordAdapter
import com.jieli.ai.glasses.ui.ai.record.AIRecordViewModel.TranscribeResult
import com.jieli.ai.glasses.ui.base.BaseActivity
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.widget.adapter.LoadMoreStateAdapter
import com.jieli.ai.glasses.ui.widget.adapter.PullLoadStateAdapter
import com.jieli.ai.glasses.ui.widget.adapter.TabAdapter
import com.jieli.ai.glasses.ui.widget.decoration.CommonItemDecoration
import com.jieli.ai.glasses.ui.widget.dialog.TipsDialog
import com.jieli.ai.glasses.ui.widget.dialog.record.AIRecordImportFileDialog
import com.jieli.ai.glasses.ui.widget.dialog.transcription.AIRecordTranscriptionDialog
import com.jieli.ai.glasses.ui.widget.dialog.transcription.AIRecordTranscriptionDialog.Companion.TRANSFER_MODE_FILE
import com.jieli.ai.glasses.ui.widget.dialog.transcription.AIRecordTranscriptionDialog.Companion.TRANSFER_MODE_STREAM
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.show
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.filebrowse.bean.RegFile

/**
 * AI录音列表页面
 *
 * @author zhanghuanming
 * @create 2026/8/6
 * @note 展示录音记录列表，支持按类型筛选、上拉翻页、下拉同步设备端录音、多选删除。
 *
 *       列表的加载范式与相册页一致：上拉交给 BRVAH 的尾适配器（[LoadMoreStateAdapter]），下拉
 *       交给首适配器（[PullLoadStateAdapter]）+ 自己判手指位移，页面不写滚动监听。分页数据与设备端
 *       查询/下载都收在 [AIRecordViewModel] 里，这里只观察状态去渲染。
 *
 *       **传输期间是本页的唯一「忙」态**：设备端在传文件时不允许再触发其它复杂流程，所以编辑模式
 *       一律不进、条目与转文字不响应、下拉不触发；切分类与离开页面弹二次确认。
 */
class AIRecordFragment : BaseFragment() {
    companion object {

        /**
         * 触发下拉加载所需的下拉距离
         *
         * 列表已经在顶部时 RecyclerView 不会滚动，没有滚动事件可用，只能按手指位移自己判。
         */
        private const val PULL_TRIGGER_DISTANCE_DP = 48

        /**
         * 下拉加载的兜底时长
         *
         * 正常收尾由查询结果驱动，这里只防「设备侧一个回调都没吐出来」时首项一直转圈。
         */
        private const val PULL_LOAD_TIMEOUT_MS = 15_000L

        /**
         * 传输期间二次确认弹窗的 tag（防止连点弹出多个）
         */
        private const val TRANSFER_CONFIRM_DIALOG_TAG = "TransferConfirmDialog"

        /**
         * 「导入设备录音文件」入口的静默时长
         *
         * 入口是设备端有新文件时自己亮出来的，不是用户点出来的：用户不理会（在忙别的、或就是不想导）
         * 就该收掉，否则会一直压在列表上方。收掉不等于丢掉——下拉一次就能再查出来。
         */
        private const val IMPORT_BAR_TIMEOUT_MS = 20_000L

        fun newInstance() = AIRecordFragment()
    }

    private lateinit var binding: FragmentAiRecordBinding
    private lateinit var viewModel: AIRecordViewModel
    private lateinit var adapter: AIRecordAdapter

    /**
     * 内容适配器 + 首尾加载状态的组合器
     */
    private lateinit var adapterHelper: QuickAdapterHelper

    /**
     * 分页页脚（加载中/已到底）
     */
    private lateinit var loadMoreAdapter: LoadMoreStateAdapter

    /**
     * 下拉加载首项（下拉时去查设备端有没有新录音）
     */
    private lateinit var pullLoadAdapter: PullLoadStateAdapter

    /**
     * 分类 Tab（与相册/翻译记录/日程提醒共用 [TabAdapter]）
     */
    private lateinit var tabAdapter: TabAdapter

    private val handler = Handler(Looper.getMainLooper())

    /**
     * 是否处于编辑模式
     *
     * 编辑态与浏览态是**互斥**的两套界面（见 [renderMode]），不存在同屏的中间态。
     */
    private var isEditMode = false

    /**
     * 设备端是否存在可导入的新录音（导入栏的显示依据）
     */
    private var hasNewFiles = false

    /**
     * 本次查询是不是用户主动下拉触发的
     *
     * 只有这种才给提示：进界面与设备资源通知触发的同步是后台行为，弹提示会变成每次进页面都报一次。
     */
    private var pullLoadPending = false

    /**
     * 下拉加载的兜底收尾（见 [PULL_LOAD_TIMEOUT_MS]）
     */
    private val finishPullLoadRunnable = Runnable { finishPullLoad() }

    /**
     * 点了「选择文件」、正在等设备端查询结果
     *
     * 查询是异步的，结果回来后由 [deviceFilesObserver] 负责弹窗（见 [onSelectFileClick]）。
     */
    private var pendingImportDialog = false

    /**
     * 弹窗的兜底收尾：设备端迟迟不回（掉线、存储器异常）时别把入口卡死
     */
    private val cancelImportDialogRunnable = Runnable { cancelPendingImportDialog() }

    /**
     * 「导入设备录音文件」入口的静默收尾（见 [IMPORT_BAR_TIMEOUT_MS]）
     *
     * 收起时 [hasNewFiles] 一并置否：入口的显示依据就是它，只改可见性的话下一次任何原因的重绘
     * （列表刷新、编辑模式切换）都会把入口又画回来。
     */
    private val hideImportBarRunnable = Runnable {
        JL_Log.i(TAG, "hideImportBarRunnable", "静默 ${IMPORT_BAR_TIMEOUT_MS}ms，收起导入入口")
        hasNewFiles = false
        renderImportBar()
    }

    /**
     * 新到的一页
     *
     * 「第一页整体替换还是追加」「页脚是否显示已到底」「空态是否显示」「编辑入口是否显示」都是
     * 展示层判断，由这里按 ViewModel 报出的事实来画。
     */
    private val pageObserver = Observer<AIRecordViewModel.AIRecordPage> { page ->
        if (!isFragmentValid) {
            //这一页会被丢掉，而 pageMLD 是粘性的、不会补发——列表就此停在空，必须留痕
            JL_Log.w(
                TAG, "pageObserver",
                "fragment invalid, page dropped. items=${page.items.size}"
            )
            return@Observer
        }
        //submitList 是同步替换 items 的（BRVAH 4.0.3），追加直接在它上面拼
        if (page.isFirstPage) {
            adapter.submitList(page.items)
        } else {
            adapter.submitList(adapter.items + page.items)
        }
        val isEmpty = adapter.items.isEmpty()
        // 页脚状态必须如实反映「还有没有数据」：
        // - 空列表用 LoadState.None：页脚不显示，而且 BRVAH 的 loadAction() 只认 NotLoading，
        //   于是它不会再触发加载。若写成 NotLoading(false)，等于告诉 BRVAH「还有数据」，
        //   它会一页接一页地加载空页：加载框一闪一闪、空态也被反复重绑着上下跳。
        // - 有数据时如实报 isEnd，「已到底」才显示页脚并停止加载。
        adapterHelper.trailingLoadState =
            if (isEmpty) LoadState.None else LoadState.NotLoading(page.isEnd)
        // 首页结果落地后才允许显示空态，避免进页面时先闪一下空视图
        adapter.isStateViewEnable = isEmpty
        JL_Log.i(
            TAG, "pageObserver",
            "isFirstPage=${page.isFirstPage}, items=${page.items.size}, isEnd=${page.isEnd}" +
                    ", loaded=${adapter.items.size}"
        )
        updateEditEntry()
    }

    /**
     * 是否正在读页
     *
     * 首屏还没有任何条目时用全屏 loading，翻页则交给页脚转圈。
     */
    private val loadingObserver = Observer<Boolean> { loading ->
        if (!isAdded || view == null) return@Observer
        if (!loading) {
            dismissLoading()
            return@Observer
        }
        if (adapter.items.isEmpty()) {
            showLoading(getString(R.string.loading))
        } else {
            adapterHelper.trailingLoadState = LoadState.Loading
        }
    }

    /**
     * 设备端录音目录的查询结果
     *
     * 进界面、下拉、设备上报资源变化三种触发都汇到 ViewModel 的
     * [AIRecordViewModel.syncDeviceRecordFiles]，这里只把结果画成导入栏与提示。
     */
    private val deviceFilesObserver = Observer<AIRecordViewModel.AIRecordQueryResult> { result ->
        if (!isFragmentValid) return@Observer
        finishPullLoad()
        hasNewFiles = result.isSuccess && result.files.isNotEmpty()
        renderImportBar()
        // 入口刚亮出来：起一轮静默计时（见 [IMPORT_BAR_TIMEOUT_MS]）。
        // 计时**只在这里起、不在 [renderImportBar] 里起** —— 入口的可见性会被列表刷新、编辑模式切换
        // 反复重绘，放在那儿画一次就把 20 秒重新起算，静默期永远走不完。
        if (hasNewFiles) scheduleImportBarTimeout()
        //用户点了「选择文件」：用这次刚查回来的结果弹窗（见 [onSelectFileClick]）
        if (pendingImportDialog) {
            cancelPendingImportDialog()
            if (result.isSuccess) {
                showImportFileDialog(result.files)
            } else {
                showError(
                    getString(R.string.record_query_failed) +
                            if (result.errorMessage.isNullOrEmpty()) {
                                ""
                            } else {
                                " (${result.errorMessage})"
                            }
                )
            }
        }
        //只有用户主动下拉那一次才给交代
        if (!pullLoadPending) return@Observer
        pullLoadPending = false
        when {
            //查询失败不能按「没有新录音」报：设备端录音目录不存在、存储器掉线、超时都会走这里，
            //说成「没有新录音」会把真实原因吞掉，用户只会以为设备没录上
            !result.isSuccess -> showError(
                getString(R.string.record_query_failed) +
                        if (result.errorMessage.isNullOrEmpty()) {
                            ""
                        } else {
                            " (${result.errorMessage})"
                        }
            )

            result.files.isEmpty() -> showTips(getString(R.string.no_new_record_files))
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentAiRecordBinding.inflate(inflater, container, false)
        viewModel = ViewModelProvider(this)[AIRecordViewModel::class.java]
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initUI()
        addObservers()
        if (viewModel.isDownloading()) {
            // 下载仍在进行：恢复导入中状态并继续监听当前下载任务
            viewModel.resumeImport()
        }
        viewModel.refresh()
    }

    override fun onResume() {
        super.onResume()
        // 交给 VM：可见时挂上设备资源通知并同步一次设备录音目录（此刻拿到的就是最新记录），
        // 之后设备录完一段会自动同步，不用等用户下拉
        viewModel.setPageVisible(true)
    }

    override fun onPause() {
        super.onPause()
        // 退出界面就摘掉回调，免得在别的页面上收到通知、把设备查询拉起来
        viewModel.setPageVisible(false)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        handler.removeCallbacks(finishPullLoadRunnable)
        handler.removeCallbacks(hideImportBarRunnable)
        //等结果的弹窗请求跟着视图一起作废，别让它挂到下一次查询上
        cancelPendingImportDialog()
        // 拦截器挂在 Activity 上，本页销毁后必须摘掉——否则它会拿着已销毁的 Fragment 继续被调用
        (requireActivity() as? BaseActivity)?.onBackPressedIntercept = null
    }

    private fun initUI() {
        setupTopBar()
        setupTabs()
        setupFileList()
        //导入文件
        binding.tvSelectFile.setOnClickListener { onSelectFileClick() }
        //删除按钮
        binding.layoutDeleteBar.setOnClickListener { deleteSelectedRecords() }
        setupBackIntercept()
        renderMode()
    }

    private fun addObservers() {
        viewModel.pageMLD.observe(viewLifecycleOwner, pageObserver)
        viewModel.loadingMLD.observe(viewLifecycleOwner, loadingObserver)
        viewModel.deviceFilesMLD.observe(viewLifecycleOwner, deviceFilesObserver)
        viewModel.importingMLD.observe(viewLifecycleOwner, importingObserver)
        viewModel.importProgressMLD.observe(viewLifecycleOwner, importProgressObserver)
        viewModel.importResultMLD.observe(viewLifecycleOwner, importResultObserver)
        viewModel.transcribeResultMLD.observe(viewLifecycleOwner, transcribeResultObserver)
        viewModel.deleteResultMLD.observe(viewLifecycleOwner, deleteResultObserver)
        //存储不可用时本地列表必然是空的：弹一次并消费掉，否则用户会以为录音丢了
        viewModel.storageUnavailableMLD.observe(viewLifecycleOwner) { unavailable ->
            if (!isFragmentValid || unavailable != true) return@observe
            viewModel.consumeStorageUnavailable()
            showTips(getString(R.string.storage_unavailable_tips))
        }
    }

    // ── 顶部栏 ──

    /**
     * 顶部栏（共享 `view_top_bar`）的两个按钮
     *
     * 同一颗按钮在两种模式下语义不同，具体文案与图标由 [renderMode] 负责画，这里只管点击：
     * 浏览态左键返回、右键进编辑；编辑态左键完成、右键全选/全不选。
     */
    private fun setupTopBar() {
        binding.viewTopBar.tvTitle.text = getString(R.string.ai_record)
        binding.viewTopBar.btnLeft.setOnClickListener {
            if (isEditMode) exitEditMode() else back()
        }
        binding.viewTopBar.btnRight.setOnClickListener {
            if (isEditMode) toggleSelectAll() else enterEditMode()
        }
    }

    /**
     * 按当前模式刷新顶部栏、分类 Tab、导入栏与底部删除栏
     *
     * 编辑态与浏览态是**互斥**的两套界面，一次改动多处显隐，所以只留这一个出口——两处各改一半
     * 就会出现「两套 UI 同屏」。出问题时看这条日志就知道是哪一种模式画的。
     */
    private fun renderMode() {
        if (!isFragmentValid) return
        JL_Log.i(
            TAG, "renderMode",
            "isEditMode=$isEditMode, loaded=${adapter.items.size}, " +
                    "hasNewFiles=$hasNewFiles, isImporting=${viewModel.importingMLD.value}"
        )
        if (isEditMode) {
            binding.viewTopBar.btnLeft.apply {
                text = getString(R.string.finish)
                setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0)
            }
            binding.viewTopBar.btnRight.apply {
                show()
                setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0)
                text = getString(
                    if (adapter.getSelectedCount() >= adapter.items.size) {
                        R.string.select_none
                    } else {
                        R.string.select_all
                    }
                )
            }
            // 分类 Tab 与导入栏都是浏览态的入口，编辑态下同屏出现就是两套操作界面
            binding.rvTab.gone()
            binding.layoutDeleteBar.show()
            updateDeleteButtonAlpha()
        } else {
            binding.viewTopBar.btnLeft.apply {
                text = ""
                setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_back_black, 0, 0, 0)
            }
            // 没有录音文件时不存在编辑模式, 不展示右上角编辑入口
            binding.viewTopBar.btnRight.apply {
                if (adapter.items.isEmpty()) {
                    gone()
                } else {
                    show()
                    text = ""
                    setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_gallery_edit, 0)
                }
            }
            binding.rvTab.show()
            binding.layoutDeleteBar.gone()
        }
        renderImportBar()
    }

    // ── 分类 Tab ──

    private fun setupTabs() {
        tabAdapter = TabAdapter().apply {
            setOnItemClickListener { _, _, position ->
                val item = getItem(position) ?: return@setOnItemClickListener
                if (isSelectedItem(item)) return@setOnItemClickListener
                //传输期间切分类先问一句：设备端在传文件时不允许再触发其它复杂流程
                if (viewModel.isDownloading()) {
                    showTransferConfirm { switchCategory(item) }
                    return@setOnItemClickListener
                }
                switchCategory(item)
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
        tabAdapter.submitList(
            listOf(
                TabData(FileCategory.ALL.ordinal, getString(R.string.all), FileCategory.ALL),
                TabData(
                    FileCategory.LIVE_RECORD.ordinal,
                    getString(R.string.live_recording), FileCategory.LIVE_RECORD
                ),
                TabData(
                    FileCategory.CALL_RECORD.ordinal,
                    getString(R.string.call_recording), FileCategory.CALL_RECORD
                ),
            )
        )
        tabAdapter.selectedItem = tabAdapter.getItem(0)
    }

    /**
     * 切分类
     *
     * 先把界面上旧分类的列表清掉，再让 ViewModel 换过滤条件并从头读。
     */
    private fun switchCategory(item: TabData) {
        JL_Log.i(TAG, "switchCategory", "tab=${item.name}")
        tabAdapter.selectedItem = item
        resetListState()
        viewModel.setCategory(item.data as? FileCategory ?: FileCategory.ALL)
    }

    // ── 列表与分页 ──

    private fun setupFileList() {
        adapter = AIRecordAdapter(
            onTranscribeClick = { item ->
                //转文字会走设备/云端流程，传输期间一律不响应
                if (viewModel.isDownloading()) {
                    showTips(getString(R.string.usb_sync_busy))
                } else if (!item.hasTranscription) {
                    showAIRecordTranscriptionDialog(item)
                } else {
                    navigateToDetail(item)
                }
            },
            onItemClick = { item ->
                when {
                    //条目点击进详情页会拉起播放/转写，同属「操作设备功能」，传输期间一并拦掉
                    viewModel.isDownloading() -> showTips(getString(R.string.usb_sync_busy))
                    isEditMode -> {
                        adapter.toggleSelection(item.id)
                        renderMode()
                    }

                    else -> navigateToDetail(item)
                }
            }
        )
        // 空态用 BRVAH 的 stateView（与 AI 对话记录/翻译记录/日程提醒同一套口径）。
        // 这里只装视图不打开，等首页结果落地再开，避免加载期间闪一下空态
        adapter.setStateViewLayout(requireContext(), R.layout.layout_ai_record_empty)

        // 分页页脚（加载中/已到底）交给 BRVAH 的尾适配器：它滚到可见时会自动回调 onLoad，
        // 所以不需要再自己写滚动监听
        loadMoreAdapter = LoadMoreStateAdapter(
            onLoad = { viewModel.loadNextPage() },
            onRetry = { viewModel.loadNextPage() },
            //编辑模式只操作已加载的条目：上拉不再往列表里补数据
            canLoad = { !isEditMode },
        ).apply {
            // 内容不足一屏时的自动补页就靠它：页脚可见时会走 onViewAttachedToWindow → loadAction
            // → 加载下一页，直到填满屏幕或没有更多
            isAutoLoadMore = true
        }
        // 下拉加载交给 BRVAH 的首适配器承载「加载中」这一项与状态机。**触发不用它的自动机制**：
        // 那个机制挂在「首个内容项 attach」上，进页面、翻回顶部、数据变化后重新布局都算，拦不干净
        // 就会每次进页面都去查一遍设备端。这里改成自己判下拉手势（见 setupPullLoadGesture）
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
            .attachTo(binding.rvRecordList)
        //初始态是 LoadState.None，而首部适配器只认 NotLoading 才会触发加载，先上膛
        adapterHelper.leadingLoadState = LoadState.NotLoading(false)

        binding.rvRecordList.layoutManager = LinearLayoutManager(requireContext())
        setupPullLoadGesture()
    }

    /**
     * 只复位界面上的列表状态
     *
     * 页脚也要回到「可继续加载」，否则上一轮的「已到底」会挡着新的分类不放。
     */
    private fun resetListState() {
        //清之前打一次：这个数就是用户此刻看到的条数，清完恒为 0，没有诊断价值
        JL_Log.i(TAG, "resetListState", "loaded=${adapter.items.size}")
        adapter.submitList(emptyList())
        adapterHelper.trailingLoadState = LoadState.NotLoading(false)
    }

    /**
     * 重载列表
     *
     * 整表重载会把列表连同勾选一起清掉，编辑态留着就是「工具栏挂着已选 0 项、列表全未勾选」的
     * 悬空界面，先退出来。真正的重扫与读页在 ViewModel 里，结果经 [pageObserver] 回来。
     */
    private fun refreshList() {
        exitEditMode()
        resetListState()
        viewModel.refresh()
    }

    /**
     * 下拉加载的手势识别
     *
     * 列表已经在顶部时 RecyclerView 根本不滚动（连 DRAGGING 都不进），BRVAH 那套「首个内容项 attach」
     * 的触发在这里挡不干净——进页面、数据变化后重新布局都会命中，于是每次进页面都去查一遍设备端。
     * 索性自己判手指位移：**只在列表已经到顶时**累计下拉距离，够 [PULL_TRIGGER_DISTANCE_DP] 就触发。
     *
     * 到顶之前的下拉都被列表自己吃掉（那是正常滚动），所以「从下往上滑到顶再反向拉」也成立——累计器
     * 在到顶那一刻才开始算。返回 false：点击与滚动照常交给 RecyclerView。
     */
    private fun setupPullLoadGesture() {
        val threshold = ViewUtil.dp2px(requireContext(), PULL_TRIGGER_DISTANCE_DP)
        binding.rvRecordList.addOnItemTouchListener(object : RecyclerView.OnItemTouchListener {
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
     * 不满足条件就什么都不做（连「加载中」都不亮）：传输中、编辑态、导入入口亮着、上一轮还在拉，
     * 都不触发。
     */
    private fun tryTriggerPullLoad() {
        if (pullLoadAdapter.isLoading || !canStartPullLoad()) return
        //invokeLoad 会置成「加载中」并回调 onLoad，与 BRVAH 自动触发走的是同一条路
        pullLoadAdapter.invokeLoad()
    }

    /**
     * 下拉加载的前置条件
     *
     * 下拉拉的是**设备端**录音文件，所以设备在传输时不能再触发（[AIRecordManager] 同一时刻只跑一个
     * 设备任务）；编辑模式里同理——那时用户是在挑记录，往下滑一下就把设备查询带起来太容易误触。
     *
     * 「导入设备录音文件」入口已经亮着时也不触发：设备端有没有新文件这件事刚查过、答案就摆在眼前
     * （见 [deviceFilesObserver]），再拉一次只会拿到同一份结果，白跑一轮设备查询。要导直接点
     * 「选择文件」；入口静默收起后再拉，才是它重新亮出来的路子。
     */
    private fun canStartPullLoad(): Boolean =
        !isEditMode && !viewModel.isDownloading() && !hasNewFiles

    /**
     * 下拉加载
     *
     * 查一次设备端有没有新录音，结果由 [deviceFilesObserver] 收尾——有新文件只亮出导入栏等用户点
     * 「选择文件」、没有就提示。之所以让下拉兼任设备文件的入口：设备端没有新文件时导入栏是收起的，
     * 那之后要再来一次就只剩这一条路。
     */
    private fun onPullLoad() {
        if (viewModel.isDownloading()) {
            //传输中不该走到这里（canStartPullLoad 已挡），兜底把首项收掉，别让它一直转
            finishPullLoad()
            return
        }
        //兜底：设备侧若因「已有任务在跑」没有吐出任何回调，别让首项一直转圈
        handler.removeCallbacks(finishPullLoadRunnable)
        handler.postDelayed(finishPullLoadRunnable, PULL_LOAD_TIMEOUT_MS)
        //这一次是用户主动拉的：结果回来要给他一句交代
        pullLoadPending = true
        viewModel.syncDeviceRecordFiles()
    }

    /**
     * 结束下拉加载：收起首项、重新上膛
     *
     * 刻意用 `NotLoading(false)` 而不是 `Complete`：`endOfPaginationReached = true` 会让首部适配器
     * 之后**再也**不触发加载；防重入靠 [tryTriggerPullLoad] 里的 isLoading 判断，不靠这个标志。
     */
    private fun finishPullLoad() {
        handler.removeCallbacks(finishPullLoadRunnable)
        if (!isFragmentValid) return
        adapterHelper.leadingLoadState = LoadState.NotLoading(false)
    }

    // ── 设备端录音文件导入 ──

    /**
     * 导入栏的显隐
     *
     * 三档：编辑态整条收起（浏览态的入口不该和编辑工具栏同屏）；传输中显示进度；查到新文件才显示
     * 「导入设备录音文件 + 选择文件」的入口。**只隐藏容器、不改子项状态**——子项各自的显隐由这里
     * 一次性画好，退出编辑态时按状态原样恢复。
     *
     * 入口收起的每一档都要把静默计时撤掉（见 [scheduleImportBarTimeout]）：入口都看不见了，计时
     * 留着只会在几十秒后把 [hasNewFiles] 改掉，下一轮查询前入口再也亮不出来。
     */
    private fun renderImportBar() {
        if (!isFragmentValid) return
        when {
            isEditMode -> {
                binding.clImportFile.gone()
                cancelImportBarTimeout()
            }

            viewModel.importingMLD.value == true -> {
                binding.llImportFile.gone()
                binding.llImportingFile.show()
                binding.clImportFile.show()
                cancelImportBarTimeout()
            }

            hasNewFiles -> {
                binding.llImportFile.show()
                binding.llImportingFile.gone()
                binding.clImportFile.show()
            }

            else -> {
                binding.clImportFile.gone()
                cancelImportBarTimeout()
            }
        }
    }

    /**
     * 起一轮静默计时
     *
     * 入口每次「重新亮出来」都从这一刻重新数：查询结果落地、退出编辑模式、用户在弹窗里点了取消，
     * 三处都会调它，所以这里是 remove + post 而不是「已在计时就跳过」。
     */
    private fun scheduleImportBarTimeout() {
        handler.removeCallbacks(hideImportBarRunnable)
        handler.postDelayed(hideImportBarRunnable, IMPORT_BAR_TIMEOUT_MS)
    }

    /**
     * 撤掉静默计时（入口已收起 / 用户正在操作弹窗）
     */
    private fun cancelImportBarTimeout() {
        handler.removeCallbacks(hideImportBarRunnable)
    }

    /**
     * 「选择文件」：先重新查一次设备端，查回来再弹选择框
     *
     * **不能复用上一次的查询结果**：那份结果可能早就过期了 —— 用户可能刚删掉本地录音
     * （设备端那些文件重新变成「未导入」），或在设备上增删了文件。实测删光本地录音后点进来，
     * 列出的还是上一次那一条。
     */
    private fun onSelectFileClick() {
        if (viewModel.isDownloading()) {
            //传输中不该走到这里（导入栏这时画的是进度），兜底直接忽略
            return
        }
        pendingImportDialog = true
        handler.removeCallbacks(cancelImportDialogRunnable)
        handler.postDelayed(cancelImportDialogRunnable, PULL_LOAD_TIMEOUT_MS)
        viewModel.syncDeviceRecordFiles()
    }

    /**
     * 放弃这次弹窗（查询失败或超时）
     */
    private fun cancelPendingImportDialog() {
        handler.removeCallbacks(cancelImportDialogRunnable)
        pendingImportDialog = false
    }

    /**
     * 打开「选择待导入录音文件」弹窗
     *
     * @param files 待选列表，由调用方传入**刚查回来的结果**（见 [onSelectFileClick]）
     */
    private fun showImportFileDialog(files: List<RegFile>) {
        if (files.isEmpty()) {
            showTips(getString(R.string.no_new_record_files))
            return
        }
        //弹窗开着就是「用户在操作」：静默计时停掉，否则用户还在挑文件、入口却自己收了
        cancelImportBarTimeout()
        AIRecordImportFileDialog.show(
            childFragmentManager,
            files,
            onConfirm = { selected -> viewModel.startImport(selected) },
            //用户取消选择：什么都不做，导入栏保持原样、之后还能再点一次——静默计时接着走
            onCancel = { scheduleImportBarTimeout() },
        )
    }

    /**
     * 导入进度
     */
    private val importProgressObserver = Observer<AIRecordViewModel.ImportProgress> { progress ->
        if (!isFragmentValid) return@Observer
        binding.lpiProgress.max = 100
        binding.lpiProgress.progress = progress.progress
        binding.tvProgressText.text = "${progress.index + 1}/${progress.total}"
    }

    /**
     * 导入状态变化（进度栏的显隐）
     */
    private val importingObserver = Observer<Boolean> { renderImportBar() }

    /**
     * 导入收尾
     *
     * 列表刷新刻意放在这里而不是每条 `createRecord` 的回调里：导入 N 条会通知 N 次，逐条重载会让
     * 列表反复闪。
     *
     * **收尾即收起导入栏，且不再回头查一次设备端。** 早先这里跟了一次 `syncDeviceRecordFiles()`，
     * 想把「用户没勾的那些」重新挂回入口，结果变成了「刚点完导入，导入栏又冒出来」——收尾那一瞬间
     * 设备端的文件还在、本地刚写进库，重查要么把用户刻意没勾的文件（含设备端那条永远读不出来的
     * `L0IHDC0D.ops`）原样挂回，要么把刚导进来的又报成新文件（实测 20:08:21.927 收尾 → .931 重查
     * → .070 报出 1 个新文件）。之后想再导，入口是下拉（见 [onPullLoad]）。
     */
    private val importResultObserver = Observer<AIRecordViewModel.ImportResult> { result ->
        if (!isFragmentValid) return@Observer
        JL_Log.i(TAG, "importResultObserver", "success=${result.success}, hide import bar")
        hasNewFiles = false
        renderImportBar()
        refreshList()
        when {
            //失败/中途掉线时已经拷进来的那些文件是落盘的，上面那次 refreshList 就是让它们露面——
            //不刷的话用户只看到一条错误提示，会以为一个文件都没传进来
            !result.success -> showError(
                getString(R.string.fail_to_transfer) +
                        if (result.message.isNullOrEmpty()) "" else " (${result.message})"
            )

            //有文件被跳过时不能报「N 个文件已传输完成」——数字对不上，用户也不知道为什么少了。
            //四类原因分开提示：落库失败是本地存储/库的问题、读取失败是设备端那条文件坏了（重试无用）、
            //传输失败只是超时/断连（重新导入即可）、「文件太长」是设计限制，用户的处理方式完全不同
            result.writeFailedCount > 0 ->
                showTips(getString(R.string.record_file_write_failed, result.writeFailedCount))

            result.failedCount > 0 ->
                showTips(getString(R.string.record_file_read_failed, result.failedCount))

            result.transientFailedCount > 0 ->
                showTips(getString(R.string.record_file_transient_failed, result.transientFailedCount))

            result.skippedCount > 0 ->
                showTips(getString(R.string.record_file_too_long, result.skippedCount))

            else -> showSuccess(getString(R.string.files_has_been_imported, result.successCount))
        }
    }

    // ── 编辑模式 ──

    private fun enterEditMode() {
        if (adapter.items.isEmpty()) {
            showTips(getString(R.string.no_files_available))
            return
        }
        //传输期间不许进编辑模式：设备端在传文件时不允许再触发其它复杂流程，何况编辑里的删除会动到
        //正在往录音目录里落的那批文件
        if (viewModel.isDownloading()) {
            showTips(getString(R.string.usb_sync_busy))
            return
        }
        isEditMode = true
        adapter.isMultiSelectMode = true
        renderMode()
    }

    /**
     * 退出编辑模式
     *
     * 统一出口：只改 [isEditMode]，勾选的清空与界面切回浏览态都在 [renderMode] 里。**不重载列表**——
     * 退出编辑不代表列表要重读，需要重读的路径自己再调 [refreshList]。
     */
    private fun exitEditMode() {
        if (!isEditMode) return
        isEditMode = false
        // adapter 的 setter 会清空勾选项并刷新列表
        adapter.isMultiSelectMode = false
        renderMode()
        // 编辑态下入口是收起的、计时也一并撤了，退出时它重新露出来——补一轮静默计时，
        // 否则这个入口会一直挂着（计时只在「入口亮出来」的两个出口起：查询结果与这里）
        if (hasNewFiles) scheduleImportBarTimeout()
    }

    /**
     * 列表数据变化后同步编辑入口
     *
     * 记录被清空(如删除了最后一个文件)时直接退出编辑模式, 避免停留在空列表的编辑态——那时编辑入口
     * 已经收起，工具栏却还挂着「已选择 0 项」。
     */
    private fun updateEditEntry() {
        if (!isFragmentValid) return
        if (isEditMode && adapter.items.isEmpty()) {
            exitEditMode()
            return
        }
        renderMode()
    }

    private fun toggleSelectAll() {
        if (adapter.getSelectedCount() >= adapter.items.size) {
            adapter.deselectAll()
        } else {
            adapter.selectAll()
        }
        renderMode()
    }

    private fun updateDeleteButtonAlpha() {
        binding.layoutDeleteBar.alpha = if (adapter.getSelectedCount() > 0) 1.0f else 0.5f
    }

    private fun deleteSelectedRecords() {
        val selectedIds = adapter.selectedIds.toList()
        if (selectedIds.isEmpty()) return
        // 显示 loading
        showLoading(null, isCancelable = false)
        viewModel.deleteRecords(selectedIds)
    }

    /**
     * 删除收尾：关 loading、退出编辑模式、重载列表并提示
     */
    private val deleteResultObserver = Observer<AIRecordViewModel.DeleteResult> { result ->
        if (!isFragmentValid) return@Observer
        dismissLoading()
        exitEditMode()
        refreshList()
        if (result.success) {
            showSuccess(getString(R.string.delete_result, result.count))
        } else {
            showError(getString(R.string.op_failed))
        }
    }

    // ── 返回键 ──

    /**
     * 返回键拦截
     *
     * 两种情形由录音页接管，其余一律返回 false 交回宿主（本页是 CommonActivity 承载的全屏页，
     * 返回键的语义仍是「离开页面」）：
     * - 编辑态：返回 = 退出编辑模式，不离开页面；
     * - 传输中：设备端在传文件，先弹二次确认（文案提醒可能中断传输），确认后才离开。
     */
    private fun setupBackIntercept() {
        (requireActivity() as? BaseActivity)?.onBackPressedIntercept = {
            when {
                !isFragmentValid -> false
                isEditMode -> {
                    exitEditMode()
                    true
                }

                viewModel.isDownloading() -> {
                    showTransferConfirm { finish() }
                    true
                }

                else -> false
            }
        }
    }

    /**
     * 传输期间的二次确认
     *
     * 切分类与离开页面共用：设备端在传文件时不允许再触发其它复杂流程，但用户确实想走也拦不住，
     * 提醒一句「可能导致传输中断」再放行。
     *
     * @param onConfirm 用户确认后要继续执行的动作
     */
    private fun showTransferConfirm(onConfirm: () -> Unit) {
        val tag = TRANSFER_CONFIRM_DIALOG_TAG
        //防止连点弹出多个
        if (childFragmentManager.findFragmentByTag(tag) != null) return
        TipsDialog.Builder()
            .title(getString(R.string.tips))
            .content(getString(R.string.record_import_switch_page_tips), isBold = false)
            .cancelBtn(getString(R.string.cancel)) { _, _ -> }
            .confirmBtn(getString(R.string.confirm)) { _, _ -> onConfirm() }
            .build()
            .show(childFragmentManager, tag)
    }

    // ── 页面跳转与转写 ──

    private fun navigateToDetail(item: AIRecordItem) {
        val recordInfo = viewModel.getFileInfoList()
            .find { it.deviceFileName == item.id }
        if (recordInfo == null) return
        navigateToDetail(recordInfo)
    }

    private fun navigateToDetail(recordInfo: RecordInfo) {
        val bundle = Bundle().apply {
            putParcelable(AIRecordFileDetailFragment.ARG_RECORD_INFO, recordInfo)
        }
        CommonActivity.startActivity(
            requireContext(),
            AIRecordFileDetailFragment::class.java.canonicalName,
            bundle
        )
    }

    private fun showAIRecordTranscriptionDialog(item: AIRecordItem) {
        val recordInfo = viewModel.getFileInfoList()
            .find { it.deviceFileName == item.id }
        if (recordInfo == null) return
        // 转写依赖 AI 云服务，鉴权缺失/过期时先引导扫码
        ensureAIAuth(AIAuthGate.Purpose.TRANSCRIBE) {
            AIRecordTranscriptionDialog.Builder(
                // 默认值与详情页同口径：按这条录音自己的状态算（这里只会是未转写的条目）
                defaultSourceLanguage = recordInfo.transcribeSourceLanguage,
                defaultTranslateEnabled = recordInfo.transcribeWithTranslation,
                defaultTargetLanguage = recordInfo.transcribeTargetLanguage,
                transferMode = if (Config.AI_RECORD_STREAM) TRANSFER_MODE_STREAM else TRANSFER_MODE_FILE,
                submitTranscription = { _, sourceLanguage, targetLanguage, isTranslateEnabled ->
                    JL_Log.d(
                        TAG, "showAIRecordTranscriptionDialog",
                        "sourceLanguage=$sourceLanguage, targetLanguage=$targetLanguage, isTranslateEnabled=$isTranslateEnabled"
                    )
                    viewModel.transcribeAudio(
                        TranscribeAudioParam.Builder()
                            .sourceLanguage(sourceLanguage)
                            .targetLanguage(targetLanguage)
                            .translateEnabled(isTranslateEnabled)
                            .build(),
                        recordInfo
                    )
                },
                cancelTranscription = { viewModel.cancelTranscription() }
            ).build()
                .show(childFragmentManager, AIRecordTranscriptionDialog::class.simpleName)
        }
    }

    /**
     * 转写收尾：关掉弹窗、提示，成功则直接进详情页
     *
     * 弹窗按 tag 找回来关，不持有引用——页面重建后也不会指到已销毁的实例。
     *
     * 成功后跳详情页是刻意的：列表条目的「已转写」样式要等异步刷新回来才变，中间这几百毫秒里
     * 用户看到的还是「未转写」，很容易以为没成功又去点一次「转文字」（结果弹出重转弹窗）。
     * 直接送进详情页看字幕，既绕开这个错觉，也省掉「再点一下」。
     */
    private val transcribeResultObserver = Observer<AIRecordViewModel.TranscribeResult> { result ->
        if (!isFragmentValid) return@Observer
        //tag 必须与 show 时一致：这里早先借用的是 AIRecodingGuideDialog 的名字（历史遗留），
        //两边都写错成一样才没出问题，现在跟着弹窗类走
        val dialog = childFragmentManager.findFragmentByTag(AIRecordTranscriptionDialog::class.simpleName)
        (dialog as? AIRecordTranscriptionDialog)?.dismissAllowingStateLoss()
        when (result.outcome) {
            TranscribeResult.Outcome.SUCCESS -> {
                // 翻译失败时如实说明：详情页里看不到译文，用户会以为重转没生效
                showSuccess(
                    getString(
                        if (result.record?.translationFailed == true) {
                            R.string.transcribe_success_translate_failed
                        } else {
                            R.string.transcribe_success
                        }
                    )
                )
                result.record?.let { navigateToDetail(it) }
            }

            // 没识别到说话人：**不跳详情页** —— 那里一条字幕都没有，跳过去只有一片空白。
            // 走 showTips 而不是 showError：这不是故障，是「这段录音里没人说话」，重试也是同一结果
            TranscribeResult.Outcome.NO_SPEECH ->
                showTips(getString(R.string.transcribe_no_speech))

            TranscribeResult.Outcome.FAILED -> showError(getString(R.string.transcribe_failed))
        }
    }

}
