package com.jieli.ai.glasses.ui.function.schedule

import android.bluetooth.BluetoothDevice
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.core.view.get
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.data.model.schedule.ScheduleInfo
import com.jieli.ai.glasses.data.model.translation.TabData
import com.jieli.ai.glasses.databinding.FragmentScheduleRemindersBinding
import com.jieli.ai.glasses.ui.widget.adapter.TabAdapter
import com.jieli.ai.glasses.ui.base.BaseActivity
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.base.DeviceCtrlFragment
import com.jieli.ai.glasses.ui.widget.decoration.CommonItemDecoration
import com.jieli.ai.glasses.util.PermissionUtil
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.ai.glasses.util.getView
import com.jieli.ai.glasses.util.isExpired
import com.mcxtzhang.swipemenulib.SwipeMenuLayout

/**
 * ScheduleRemindersFragment
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 日程提醒界面
 * @since 2026/8/21
 */
class ScheduleRemindersFragment : DeviceCtrlFragment() {

    companion object {

        private const val TAB_ALL = 0
        private const val TAB_IN_PLAN = 1
        private const val TAB_EXPIRED = 2
    }

    private lateinit var binding: FragmentScheduleRemindersBinding
    private lateinit var viewModel: ScheduleRemindersViewModel

    private lateinit var tabAdapter: TabAdapter
    private lateinit var adapter: ScheduleAdapter

    /** 本次查询到的全部日程(三个标签页共用这一份, 见 [applyTabFilter]) */
    private var scheduleList: List<ScheduleInfo> = emptyList()

    /** 当前选中的标签页 */
    private var selectedTab = TAB_ALL

    /**
     * 是否已经拉起过日历权限申请
     *
     * 只在首次进页面申请一次: 用户点了拒绝, 每次回到界面再弹一次就成了骚扰, 而系统对「拒绝两次」
     * 之后就不再弹窗、只会静默返回 —— 那时用户只会觉得这个页面坏了。
     */
    private var isRequestedCalendarPermission = false


    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentScheduleRemindersBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    @Suppress("DEPRECATION")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val device = arguments?.getParcelable<BluetoothDevice>(Constants.KEY_BLUETOOTH_DEVICE)
        if (device == null) {
            finish()
            return
        }
        targetDevice = device
        viewModel = ViewModelProvider(
            this,
            ScheduleRemindersViewModel.Factory(device)
        )[ScheduleRemindersViewModel::class]
        initUI()
        addObservers()
    }

    override fun onResume() {
        super.onResume()
        // 每次回到界面都重新查一遍: 覆盖「系统权限弹窗关闭后才授权」与「从新建日程页返回」两种情况 ——
        // 日程的写入方是 AI 对话, 界面自己不产生数据, 只能靠进来时重新对齐一次
        if (::viewModel.isInitialized) {
            tryToLoadSchedules()
        }
    }

    override fun getBluetoothViewModel(): BluetoothViewModel? =
        if (::viewModel.isInitialized) viewModel else null

    override fun addObservers() {
        super.addObservers()
        viewModel.scheduleMLD.observe(viewLifecycleOwner) {
            if (!isFragmentValid || it.state != StateResult.STATE_STOP) return@observe
            // 查询失败(没权限/查不出来)时 data 为空: 列表回到空态, 用户至少能看到「暂无日程」而不是
            // 停在加载中或留着上一次的旧数据
            scheduleList = it.data.orEmpty()
            applyTabFilter()
        }
        viewModel.deleteScheduleMLD.observe(viewLifecycleOwner) {
            if (!isFragmentValid || it.state != StateResult.STATE_STOP) return@observe
            if (!it.isSuccess()) {
                showError(getString(R.string.delete_schedule_failed))
                return@observe
            }
            // 删完**重新查一遍**而不是本地删掉那一条: 重复日程、被用户在系统日历里改过的时间, 都会让
            // 「本地列表减去一条」跟日历对不上 —— 列表只认查询结果
            viewModel.querySchedules()
        }
    }

    private fun initUI() {
        binding.viewTopBar.tvTitle.text = getString(R.string.func_schedule_reminders)
        binding.viewTopBar.btnLeft.setOnClickListener { finish() }

        tabAdapter = TabAdapter().apply {
            setOnItemClickListener { _, _, position ->
                val item = tabAdapter.getItem(position) ?: return@setOnItemClickListener
                if (tabAdapter.isSelectedItem(item)) return@setOnItemClickListener
                tabAdapter.selectedItem = item
                selectedTab = item.id
                applyTabFilter()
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

        binding.btnAdd.setOnClickListener { goToDetails(null) }

        adapter = ScheduleAdapter().apply {
            setOnItemClickListener { _, _, position ->
                val item = adapter.getItem(position) ?: return@setOnItemClickListener
                goToDetails(item)
            }
        }
        adapter.addOnItemChildClickListener(R.id.btnDelete) { _, _, position ->
            val item = adapter.getItem(position) ?: return@addOnItemChildClickListener
            viewModel.deleteSchedule(item)
            // 删除结果要等 provider 回话, 这里先把滑开的那条收回去 —— 否则用户会盯着一个「删了但还在」
            // 的条目等, 而失败提示(如果有)在半秒后才弹出来
            binding.rvSchedule[position].findViewById<SwipeMenuLayout?>(R.id.main)?.quickClose()
        }
        binding.rvSchedule.layoutManager = LinearLayoutManager(requireContext())
        binding.rvSchedule.adapter = adapter
        binding.rvSchedule.addItemDecoration(
            CommonItemDecoration(
                requireContext(),
                ContextCompat.getColor(requireContext(), R.color.transparent),
                RecyclerView.VERTICAL, ViewUtil.dp2px(requireContext(), 10)
            )
        )
        adapter.isStateViewEnable = true
        adapter.stateView = requireContext().getView(R.layout.view_empty).apply {
            findViewById<TextView>(R.id.tvTips).text = getString(R.string.tips_no_schedule)
            findViewById<TextView>(R.id.tvDesc).text = getString(R.string.desc_no_schedule)
        }
        adapter.submitList(mutableListOf())
    }

    /**
     * 打开日程详情页
     *
     * @param schedule 要修改的日程; 传 null = 新建
     */
    private fun goToDetails(schedule: ScheduleInfo?) {
        val bundle = bundleOf(Constants.KEY_BLUETOOTH_DEVICE to viewModel.device)
        schedule?.let { bundle.putParcelable(ScheduleDetailsFragment.KEY_SCHEDULE, it) }
        CommonActivity.startActivity(
            requireContext(),
            ScheduleDetailsFragment::class.java.canonicalName,
            bundle
        )
    }

    private fun loadTabData() {
        val allTab = TabData(TAB_ALL, getString(R.string.all))
        val list = mutableListOf(
            allTab,
            TabData(TAB_IN_PLAN, getString(R.string.in_plan)),
            TabData(TAB_EXPIRED, getString(R.string.expired))
        )
        tabAdapter.submitList(list)
        tabAdapter.selectedItem = allTab
    }

    /**
     * 拉取日程列表; 没有日历权限时先发起权限申请
     *
     * 没权限就**不发查询**: provider 只会回 SecurityException, 白跑一趟进程间调用。列表停在空态即可,
     * 权限弹窗上的说明已经把「为什么这里没有日程」讲清楚了(见 BaseActivity.requestCalendarPermission)。
     */
    private fun tryToLoadSchedules() {
        if (!PermissionUtil.hasCalendarPermission(requireContext())) {
            if (!isRequestedCalendarPermission) {
                isRequestedCalendarPermission = true
                BaseActivity.requestCalendarPermission()
            }
            return
        }
        viewModel.querySchedules()
    }

    /**
     * 按当前标签页刷列表
     *
     * 计划中/已过期用 [isExpired] 判定(列表项的变灰也是它): 日程模型里没有这个字段, 拿日程时间跟当前
     * 时间一比就是了 —— 计划中的是下一次触发时刻, 已过期的是原定时间。
     *
     * 过滤也在**内存里**做: 一次查询就把三页的数据都拿回来了(日历里不会有成千上万条本 App 的日程),
     * 切标签页不必再走一次 provider。
     */
    private fun applyTabFilter() {
        val now = System.currentTimeMillis()
        val items = when (selectedTab) {
            TAB_IN_PLAN -> scheduleList.filter { !it.isExpired(now) }
            TAB_EXPIRED -> scheduleList.filter { it.isExpired(now) }
            else -> scheduleList
        }
        adapter.submitList(items)
    }
}
