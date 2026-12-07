package com.jieli.ai.glasses.ui.ai.translation

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.chad.library.adapter.base.QuickAdapterHelper
import com.chad.library.adapter.base.loadState.LoadState
import com.chad.library.adapter.base.loadState.trailing.TrailingLoadStateAdapter
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.data.model.translation.TabData
import com.jieli.ai.glasses.data.model.translation.TranslationSessionRecord
import com.jieli.ai.glasses.databinding.FragmentTranslationRecordBinding
import com.jieli.ai.glasses.ui.base.BaseActivity
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.function.translation.face_to_face.FaceToFaceRecordFragment
import com.jieli.ai.glasses.ui.function.translation.record.SessionRecordFragment
import com.jieli.ai.glasses.ui.widget.adapter.TabAdapter
import com.jieli.ai.glasses.ui.widget.decoration.CommonItemDecoration
import com.jieli.ai.glasses.util.TranslateUtil
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.ai.glasses.util.getView
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.show
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.utils.CommonUtil

/**
 * TranslationRecordFragment
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译记录界面
 * @since 2026/8/18
 */
class TranslationRecordFragment : BaseFragment() {

    private lateinit var binding: FragmentTranslationRecordBinding
    private lateinit var viewModel: TranslationRecordViewModel

    private lateinit var tabAdapter: TabAdapter
    private lateinit var adapter: SessionRecordAdapter
    private lateinit var adapterHelper: QuickAdapterHelper

    /**
     * 本次查询结果是否需要整体替换列表
     *
     * true: 首次加载 / 切换Tab, 结果整体替换(切Tab期间保留旧数据, 避免列表区闪白);
     * false: 分页加载更早记录, 结果追加到列表尾部。
     */
    private var isRefreshQuery = true

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentTranslationRecordBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[TranslationRecordViewModel::class]
        initUI()
        addObservers()
        updateModeUI(-1)
        updateEditEntry()
    }

    private fun initUI() {
        if (requireActivity() is BaseActivity) {
            (requireActivity() as BaseActivity).onBackPressedIntercept = {
                exitFragment()
                true
            }
        }
        binding.viewTopBar.btnLeft.setOnClickListener { exitFragment() }
        binding.viewTopBar.tvTitle.text = getString(R.string.ai_translate)
        binding.viewTopBar.btnRight.setOnClickListener {
            if (!adapter.isEditMode) {
                adapter.isEditMode = true
                return@setOnClickListener
            }
            val itemList = adapter.selectedItemList
            if (itemList.size == adapter.items.size) {
                adapter.clearSelectedItems()
            } else {
                adapter.allSelectedItems()
            }
        }

        tabAdapter = TabAdapter().apply {
            setOnItemClickListener { _, _, position ->
                val item = tabAdapter.getItem(position) ?: return@setOnItemClickListener
                if (tabAdapter.isSelectedItem(item)) return@setOnItemClickListener
                tabAdapter.selectedItem = item
                updateModeUI(item.id)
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

        binding.btnDelete.setOnClickListener {
            val selectedItems = adapter.selectedItemList
            if (selectedItems.isEmpty()) return@setOnClickListener
            viewModel.deleteSessions(selectedItems)
        }

        adapter = SessionRecordAdapter(object : SessionRecordAdapter.OnStateListener {
            override fun onEditMode(isEditMode: Boolean) {
                updateEditUI(isEditMode)
            }

            override fun onSelectedItem(selectedItems: List<TranslationSessionRecord>) {
                updateSelectedItems(selectedItems)
            }
        }).apply {
            setOnItemClickListener { _, _, position ->
                val item = adapter.getItem(position) ?: return@setOnItemClickListener
                if (adapter.isEditMode) {
                    adapter.updateSelectedItem(item)
                    return@setOnItemClickListener
                }

                val clazzName = when (item.session.translationMode) {
                    TranslationMode.MODE_RECORDING_TRANSLATION -> SessionRecordFragment::class.java.canonicalName
                        ?: ""

                    TranslationMode.MODE_FACE_TO_FACE_TRANSLATION -> FaceToFaceRecordFragment::class.java.canonicalName
                        ?: ""

                    else -> ""
                }
                if (clazzName.isEmpty()) return@setOnItemClickListener
                CommonActivity.startActivity(
                    requireContext(), clazzName,
                    bundleOf(Constants.KEY_TRANSLATION_SESSION_ID to item.session.id)
                )
            }
        }
        val emptyView = requireContext().getView(R.layout.view_empty)
        emptyView.findViewById<TextView>(R.id.tvDesc).gone()
        emptyView.findViewById<TextView>(R.id.tvTips).text = getString(R.string.no_translation_record)
        adapter.stateView = emptyView

        adapterHelper = QuickAdapterHelper.Builder(adapter)
            .setTrailingLoadStateAdapter(object : TrailingLoadStateAdapter.OnTrailingListener {
                override fun onFailRetry() {
                    onLoad()
                }

                override fun onLoad() {
                    // 整表查询(首次加载/切Tab)还没回来时不做分页追加, 否则追加结果会被当作整表结果替换掉
                    if (isRefreshQuery) return
                    val endTime =
                        adapter.items.lastOrNull()?.session?.endTime ?: TranslateUtil.currentTime()
                    // 走到这里 isRefreshQuery 为 false, 结果按追加处理
                    viewModel.queryTranslationSessions(getTabMode(), endTime)
                }

            }).build()

        binding.rvSessionRecord.layoutManager = LinearLayoutManager(requireActivity())
        binding.rvSessionRecord.adapter = adapterHelper.adapter
        binding.rvSessionRecord.addItemDecoration(
            CommonItemDecoration(
                requireContext(),
                ContextCompat.getColor(requireContext(), R.color.transparent),
                RecyclerView.VERTICAL, ViewUtil.dp2px(requireContext(), 12)
            )
        )
        // 列表数据变化(切换tab清空/分页加载/删除)后同步右上角编辑入口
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
        viewModel.sessionRecordMLD.observe(viewLifecycleOwner) { result ->
            if (null == result || !isFragmentValid) return@observe
            if (result.state == StateResult.STATE_WORKING) {
                showLoading(getString(R.string.loading))
                return@observe
            }
            dismissLoading()
            if (result.state == StateResult.STATE_STOP) {
                if (result.isSuccess()) {
                    result.data?.let { records ->
                        if (isRefreshQuery) {
                            // 首次加载/切Tab: 整体替换
                            adapter.submitList(records)
                        } else {
                            adapter.addAll(records)
                        }
                        isRefreshQuery = false
                        if (adapter.items.isEmpty()) {
                            adapterHelper.trailingLoadState = LoadState.None
                        } else {
                            adapterHelper.trailingLoadState =
                                LoadState.NotLoading(records.size < TranslationRecordViewModel.PAGE_LIMIT)
                        }
                        // 数据落位后再启用空状态: 有数据时不会展示, 加载过程中也不会闪现
                        if (!adapter.isStateViewEnable) adapter.isStateViewEnable = true
                        return@observe
                    }
                }
                adapterHelper.trailingLoadState = LoadState.Error(Exception("Loading Failed."))
            }
        }
        viewModel.deleteSessionMLD.observe(viewLifecycleOwner) { result ->
            if (null == result || !isFragmentValid) return@observe
            if (result.state == StateResult.STATE_WORKING) {
                showLoading(getString(R.string.deleting))
                return@observe
            }
            dismissLoading()
            if (result.state == StateResult.STATE_STOP) {
                if (adapter.isEditMode) {
                    adapter.isEditMode = false
                }
                if (result.isSuccess()) {
                    result.data?.let { map ->
                        val deleteItemList = mutableListOf<TranslationSessionRecord>()
                        for ((sessionID, isSuccess) in map) {
                            if (isSuccess) {
                                adapter.findItemBySessionID(sessionID)?.let {
                                    deleteItemList.add(it)
                                }
                            }
                        }
                        if (deleteItemList.isNotEmpty()) {
                            val items = adapter.items.toMutableList()
                            items.removeAll(deleteItemList)
                            adapter.submitList(items)
                            // 列表被清空后不再展示尾部的"没有更多"行, 避免与空状态视图叠加
                            if (items.isEmpty()) {
                                adapterHelper.trailingLoadState = LoadState.None
                            }
                        }
                    }
                    return@observe
                } else {
                    showError(
                        CommonUtil.formatString(
                            "%s\n%s : %s, %s",
                            getString(R.string.delete_record_failed),
                            getString(R.string.error_code),
                            CommonUtil.formatInt(result.code),
                            result.message
                        )
                    )
                }
            }
        }
    }

    private fun exitFragment() {
        if (adapter.isEditMode) {
            adapter.isEditMode = false
            return
        }
        finish()
    }

    private fun loadTabData() {
        val allTab = TabData(-1, getString(R.string.all))
        val list = mutableListOf(
            allTab,
            TabData(
                TranslationMode.MODE_FACE_TO_FACE_TRANSLATION,
                getString(R.string.face_to_face_translation)
            ),
            TabData(
                TranslationMode.MODE_RECORDING_TRANSLATION,
                getString(R.string.simultaneous_interpreting)
            )
        )
        tabAdapter.submitList(list)
        tabAdapter.selectedItem = allTab
    }

    private fun getTabMode(): Int = tabAdapter.selectedItem?.id ?: -1

    private fun updateModeUI(mode: Int) {
        if (!isFragmentValid) return
        // 不清空列表: 切Tab期间继续展示上一个Tab的数据, 等结果返回再整体替换, 避免列表区闪白。
        // 尾部加载行先收起, 防止旧数据触发"加载更多"
        isRefreshQuery = true
        adapterHelper.trailingLoadState = LoadState.None
        viewModel.queryTranslationSessions(mode, TranslateUtil.currentTime())
    }


    private fun updateEditUI(isEditMode: Boolean) {
        if (!isFragmentValid) return
        if (isEditMode) {
            binding.viewTopBar.btnLeft.apply {
                text = getString(R.string.finish)
                setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0)
            }
            binding.viewTopBar.btnRight.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0)
            binding.btnDelete.show()
            updateSelectedItems(adapter.selectedItemList)
        } else {
            binding.btnDelete.gone()
            binding.viewTopBar.btnLeft.apply {
                text = ""
                setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_back_black, 0, 0, 0)
            }
            // 没有翻译记录时不存在编辑模式, 不展示右上角编辑入口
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

    private fun updateSelectedItems(items: List<TranslationSessionRecord>) {
        if (!isFragmentValid || !adapter.isEditMode) return
        val isAllSelected = items.size == adapter.items.size
        binding.viewTopBar.btnRight.text =
            getString(if (isAllSelected) R.string.select_none else R.string.select_all)
        if (items.isEmpty()) {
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