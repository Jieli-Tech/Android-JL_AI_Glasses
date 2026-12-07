package com.jieli.ai.glasses.ui.ai.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.core.view.doOnLayout
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.chad.library.adapter.base.QuickAdapterHelper
import com.chad.library.adapter.base.loadState.LoadState
import com.chad.library.adapter.base.loadState.leading.LeadingLoadStateAdapter
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.model.chat.AIChatRecordItem
import com.jieli.ai.glasses.data.model.chat.ChatRecord
import com.jieli.ai.glasses.data.model.chat.ChatSessionRecord
import com.jieli.ai.glasses.databinding.FragmentAiChatRecordBinding
import com.jieli.ai.glasses.ui.ai.adapter.AIChatRecordAdapter
import com.jieli.ai.glasses.ui.ai.adapter.AIChatRecordFooterAdapter
import com.jieli.ai.glasses.ui.ai.adapter.AIChatRecordLoadMoreAdapter
import com.jieli.ai.glasses.ui.base.BaseActivity
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.widget.decoration.CommonItemDecoration
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.show

/**
 * AIChatRecordFragment
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc AI对话记录界面
 * @since 2026/9/2
 *
 * 列表由 [QuickAdapterHelper] 组合: 首部加载状态([AIChatRecordLoadMoreAdapter]) +
 * 对话记录([AIChatRecordAdapter]) + 尾部声明([AIChatRecordFooterAdapter])。
 * 默认展示最新的会话记录, 滚动到首项时由 BRVAH 触发加载更早的会话记录;
 * 列表数据由数据库回调触发刷新, 刷新时保持当前浏览位置。
 */
class AIChatRecordFragment : BaseFragment() {

    companion object {
        /**
         * 列表项之间的间距 (dp)
         */
        private const val ITEM_SPACE = 12

        fun newInstance() = AIChatRecordFragment()
    }

    private lateinit var binding: FragmentAiChatRecordBinding
    private lateinit var viewModel: AIChatRecordViewModel
    private lateinit var adapter: AIChatRecordAdapter
    private lateinit var loadMoreAdapter: AIChatRecordLoadMoreAdapter
    private lateinit var footerAdapter: AIChatRecordFooterAdapter
    private lateinit var adapterHelper: QuickAdapterHelper

    /**
     * 当前展示的会话记录 (按「旧 -> 新」排序)
     */
    private var sessionRecords: List<ChatSessionRecord> = emptyList()

    /**
     * 尾部声明是否已追加到列表 (列表为空时不展示)
     */
    private var isFooterAdded = false

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentAiChatRecordBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[AIChatRecordViewModel::class]
        initUI()
        addObservers()
        updateEditEntry()
        viewModel.loadSessionRecords()
    }

    private fun initUI() {
        if (requireActivity() is BaseActivity) {
            (requireActivity() as BaseActivity).onBackPressedIntercept = {
                exitFragment()
                true
            }
        }
        binding.viewTopBar.tvTitle.text = getString(R.string.ai_chat)
        binding.viewTopBar.btnLeft.setOnClickListener { exitFragment() }
        // 编辑: 非编辑模式下点击进入编辑模式, 编辑模式下为 全选/全不选
        binding.viewTopBar.btnRight.setOnClickListener {
            if (!adapter.isEditMode) {
                adapter.isEditMode = true
                return@setOnClickListener
            }
            if (adapter.isAllSelected) {
                adapter.clearSelectedItems()
            } else {
                adapter.selectAllRecords()
            }
        }

        binding.btnDelete.setOnClickListener {
            val selectedRecords = adapter.selectedRecords
            if (selectedRecords.isEmpty()) return@setOnClickListener
            viewModel.deleteRecords(selectedRecords)
        }

        adapter = AIChatRecordAdapter(object : AIChatRecordAdapter.OnStateListener {

            override fun onEditMode(isEditMode: Boolean) {
                updateEditUI(isEditMode)
            }

            override fun onSelectedItem(selectedRecords: List<ChatRecord>) {
                updateSelectedItems(selectedRecords)
            }
        }).apply {
            addOnItemChildClickListener(R.id.btnLike) { _, _, position ->
                if (isEditMode) return@addOnItemChildClickListener
                val record = getAssistantRecord(position) ?: return@addOnItemChildClickListener
                viewModel.updateFeedback(
                    record,
                    if (record.feedback == ChatRecord.FEEDBACK_LIKE) ChatRecord.FEEDBACK_NONE
                    else ChatRecord.FEEDBACK_LIKE
                )
            }
            addOnItemChildClickListener(R.id.btnUnLike) { _, _, position ->
                if (isEditMode) return@addOnItemChildClickListener
                val record = getAssistantRecord(position) ?: return@addOnItemChildClickListener
                viewModel.updateFeedback(
                    record,
                    if (record.feedback == ChatRecord.FEEDBACK_DISLIKE) ChatRecord.FEEDBACK_NONE
                    else ChatRecord.FEEDBACK_DISLIKE
                )
            }
            addOnItemChildClickListener(R.id.btnCopy) { _, _, position ->
                if (isEditMode) return@addOnItemChildClickListener
                val record = getAssistantRecord(position) ?: return@addOnItemChildClickListener
                copyToClipboard(record)
            }
            addOnItemChildClickListener(R.id.ivRecordImage) { _, _, position ->
                val item = getImageItem(position) ?: return@addOnItemChildClickListener
                // 编辑模式下点图片与点条目同义(子控件会截走点击, 条目点击不再触发)
                if (isEditMode) {
                    updateSelectedRecord(item.record)
                    return@addOnItemChildClickListener
                }
                previewImage(item.imagePath)
            }
        }
        footerAdapter = AIChatRecordFooterAdapter()
        loadMoreAdapter = AIChatRecordLoadMoreAdapter().apply {
            setOnLeadingListener(object : LeadingLoadStateAdapter.OnLeadingListener {

                override fun onLoad() {
                    viewModel.loadMoreRecords()
                }
            })
        }
        adapterHelper = QuickAdapterHelper.Builder(adapter)
            .setLeadingLoadStateAdapter(loadMoreAdapter)
            .build()

        binding.rvAIChatSession.layoutManager = LinearLayoutManager(requireContext())
        binding.rvAIChatSession.adapter = adapterHelper.adapter
        binding.rvAIChatSession.addItemDecoration(
            CommonItemDecoration(
                requireContext(),
                ContextCompat.getColor(requireContext(), R.color.transparent),
                RecyclerView.VERTICAL,
                ViewUtil.dp2px(requireContext(), ITEM_SPACE)
            )
        )
        // 列表数据变化(首屏加载/加载更早记录/删除)后同步右上角编辑入口
        adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onChanged() {
                updateEditEntry()
            }

            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) {
                updateEditEntry()
            }

            override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) {
                updateEditEntry()
            }
        })
    }

    private fun addObservers() {
        viewModel.sessionRecordPageMLD.observe(viewLifecycleOwner) { page ->
            if (page == null) return@observe
            // 加载结束: 更新首部加载状态 (无数据为 None, 否则按是否还有更早记录决定能否继续加载)
            adapterHelper.leadingLoadState = if (page.records.isEmpty()) {
                LoadState.None
            } else {
                LoadState.NotLoading(endOfPaginationReached = !page.hasMore)
            }
            sessionRecords = page.records
            renderRecords()
            // 内容不足一屏时继续加载, 直到填满一屏
            loadMoreUntilViewportFilled(page.hasMore)
        }
        viewModel.deleteRecordsMLD.observe(viewLifecycleOwner) { success ->
            if (!isFragmentValid) return@observe
            // 列表刷新由数据库回调触发, 这里只负责退出编辑模式与失败提示
            if (adapter.isEditMode) adapter.isEditMode = false
            if (!success) showError(getString(R.string.delete_record_failed))
        }
    }

    /**
     * 渲染对话记录列表
     *
     * 刷新前未浏览到列表底部(最新记录)时, 记录首个可视项及其偏移, 刷新后恢复该位置
     * (数据库变化刷新、加载更早记录都会使数据插入列表首部)。
     */
    private fun renderRecords() {
        val recyclerView = binding.rvAIChatSession
        val layoutManager = recyclerView.layoutManager as? LinearLayoutManager
        val items = AIChatRecordItem.build(sessionRecords)
        val anchor = if (recyclerView.canScrollVertically(1)) findAnchor(recyclerView) else null

        setFooterVisible(items.isNotEmpty())
        // 空状态在首屏数据返回后由 renderRecords 决定, 避免加载过程中闪现"还没有对话记录"
        if (items.isEmpty()) binding.viewEmpty.root.show() else binding.viewEmpty.root.gone()

        adapter.submitItems(items)
        // 编辑模式下数据刷新后同步勾选状态 (已勾选的记录可能已不在列表中)
        if (adapter.isEditMode) updateSelectedItems(adapter.selectedRecords)

        if (anchor != null) {
            val position = adapter.items.indexOfFirst { it.key == anchor.first }
            if (position >= 0) {
                layoutManager?.scrollToPositionWithOffset(position, anchor.second)
                return
            }
        }
        // 定位到列表底部的最新记录
        if (adapterHelper.adapter.itemCount > 0) {
            recyclerView.scrollToPosition(adapterHelper.adapter.itemCount - 1)
        }
    }

    /**
     * 追加/移除尾部声明适配器
     */
    private fun setFooterVisible(visible: Boolean) {
        if (visible == isFooterAdded) return
        if (visible) {
            adapterHelper.addAfterAdapter(footerAdapter)
        } else {
            adapterHelper.removeAdapter(footerAdapter)
        }
        isFooterAdded = visible
    }

    /**
     * 查找首个可视的列表项标识与偏移 (跳过首部加载行)
     *
     * 列表由 [QuickAdapterHelper] 组合为 ConcatAdapter, 下标包含首部加载行, 需要按偏移换算成
     * 内容适配器的下标。
     *
     * @return 列表项标识 + 相对列表顶部的偏移; 无内容项可视时返回null
     */
    private fun findAnchor(recyclerView: RecyclerView): Pair<String, Int>? {
        val offset = if (loadMoreAdapter.isLoading) 1 else 0
        for (i in 0 until recyclerView.childCount) {
            val child = recyclerView.getChildAt(i)
            val concatPosition = recyclerView.getChildAdapterPosition(child)
            if (concatPosition == RecyclerView.NO_POSITION) continue
            val item = adapter.items.getOrNull(concatPosition - offset) ?: continue
            return item.key to (child.top - recyclerView.paddingTop)
        }
        return null
    }

    /**
     * 加载到内容足够一屏: 内容不足一屏时用户无法上拉, 交由 BRVAH 的首部加载器继续加载
     * (加载状态仍由 [QuickAdapterHelper] 维护), 直到填满一屏或没有更早的记录
     *
     * 首次加载(默认只取最新一个会话)时内容往往不足一屏, 需要连续加载若干次才能填满。
     * 是否填满一屏依赖列表布局后的实际高度, 因此判断放在布局完成后执行。
     */
    private fun loadMoreUntilViewportFilled(hasMore: Boolean) {
        if (!hasMore || adapter.items.isEmpty()) return
        binding.rvAIChatSession.doOnLayout { recyclerView ->
            if (loadMoreAdapter.isLoading) return@doOnLayout
            if (recyclerView.canScrollVertically(1)) return@doOnLayout
            loadMoreAdapter.invokeLoad()
        }
    }

    /**
     * 获取指定位置的助手应答记录
     */
    private fun getAssistantRecord(position: Int): ChatRecord? {
        return (adapter.items.getOrNull(position) as? AIChatRecordItem.AssistantText)?.record
    }

    /**
     * 获取指定位置的用户图片项
     */
    private fun getImageItem(position: Int): AIChatRecordItem.UserImage? {
        return adapter.items.getOrNull(position) as? AIChatRecordItem.UserImage
    }

    /**
     * 跳转查看大图
     *
     * 列表里的图片尺寸受限(最长边为一个气泡宽), 点击后进大图页看细节。
     * 图片项与应答文本项对应同一条记录, 编辑模式下点图片按勾选该记录处理 —— 见 [AIChatRecordAdapter.bindEditState]。
     */
    private fun previewImage(imagePath: String) {
        if (imagePath.isEmpty()) return
        CommonActivity.startActivity(
            requireContext(),
            PreviewImageFragment::class.java.canonicalName,
            bundleOf(Constants.KEY_IMAGE_PATH to imagePath)
        )
    }

    /**
     * 复制应答文本到剪贴板
     */
    private fun copyToClipboard(record: ChatRecord) {
        val context = context ?: return
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(null, record.chatContent))
        showSuccess(getString(R.string.copy_success))
    }

    /**
     * 退出界面: 编辑模式下先退出编辑模式
     */
    private fun exitFragment() {
        if (adapter.isEditMode) {
            adapter.isEditMode = false
            return
        }
        finish()
    }

    /**
     * 刷新编辑模式 UI: 编辑模式下左上角为「完成」, 右上角为「全选/全不选」, 底部显示删除按钮
     */
    private fun updateEditUI(isEditMode: Boolean) {
        if (!isFragmentValid) return
        if (isEditMode) {
            binding.viewTopBar.btnLeft.apply {
                text = getString(R.string.finish)
                setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0)
            }
            binding.viewTopBar.btnRight.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0)
            binding.btnDelete.show()
            updateSelectedItems(adapter.selectedRecords)
        } else {
            binding.btnDelete.gone()
            binding.viewTopBar.btnLeft.apply {
                text = ""
                setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_back_black, 0, 0, 0)
            }
            // 没有对话记录时不存在编辑模式, 不展示右上角编辑入口
            binding.viewTopBar.btnRight.apply {
                if (adapter.items.isEmpty()) {
                    gone()
                } else {
                    show()
                    text = ""
                    setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_gallery_edit, 0)
                }
            }
        }
    }

    /**
     * 列表数据变化后同步编辑入口
     *
     * 记录被清空(如删除了最后一条)时直接退出编辑模式, 避免停留在空列表的编辑态。
     */
    private fun updateEditEntry() {
        if (!isFragmentValid) return
        if (adapter.items.isEmpty() && adapter.isEditMode) {
            // setter 会经 OnStateListener 回调 updateEditUI 刷新界面
            adapter.isEditMode = false
            return
        }
        updateEditUI(adapter.isEditMode)
    }

    /**
     * 刷新勾选项 UI: 右上角 全选/全不选, 底部删除按钮 (无勾选项时不可点击)
     */
    private fun updateSelectedItems(selectedRecords: List<ChatRecord>) {
        if (!isFragmentValid || !adapter.isEditMode) return
        binding.viewTopBar.btnRight.text =
            getString(if (adapter.isAllSelected) R.string.select_none else R.string.select_all)
        if (selectedRecords.isEmpty()) {
            binding.btnDelete.apply {
                isEnabled = false
                isClickable = false
                setBackgroundResource(R.drawable.bg_btn_c25_red_shape)
            }
        } else {
            binding.btnDelete.apply {
                isEnabled = true
                isClickable = true
                setBackgroundResource(R.drawable.bg_btn_c25_red_gray_selector)
            }
        }
    }
}
