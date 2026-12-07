package com.jieli.ai.glasses.ui.widget.dialog.usb

import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.FragmentManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.DialogUsbSyncFileBinding
import com.jieli.ai.glasses.tool.usb.bean.UsbFileInfo
import com.jieli.ai.glasses.ui.widget.dialog.CommonDialog

/**
 * UsbSyncFileDialog
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/9/28
 * note: 待同步文件多选对话框
 *
 * 设备端存在未同步文件时弹出，默认全选，用户可逐个勾选或全选/全不选，确认后开始同步。
 * 标题带「已选/可导入」数量，文件多到要翻屏时也能随时看到勾了几个。
 * 弹窗不可点外部/返回键关闭（[CommonDialog.Builder.cancelable] = false），只有「取消」与
 * 「同步」两个出口，避免出现「关掉弹窗但状态还停在等待选择」的中间态。
 */
class UsbSyncFileDialog private constructor(builder: Builder) : CommonDialog(builder) {

    companion object {

        const val TAG = "UsbSyncFileDialog"

        /**
         * 展示弹窗
         *
         * 已经有一个在展示时直接返回：状态是粘性的，页面重建、重复 observe 都可能再次走到这里。
         *
         * @param fragmentManager 页面自己的 childFragmentManager
         * @param files           待同步文件（为空时不展示）
         * @param onConfirm       确认勾选后回调
         * @param onCancel        取消后回调
         */
        fun show(
            fragmentManager: FragmentManager,
            files: List<UsbFileInfo>,
            onConfirm: (List<UsbFileInfo>) -> Unit,
            onCancel: () -> Unit,
        ) {
            if (files.isEmpty()) return
            if (fragmentManager.findFragmentByTag(TAG) != null) return
            Builder(files, onConfirm, onCancel).build().show(fragmentManager, TAG)
        }
    }

    private lateinit var binding: DialogUsbSyncFileBinding

    private lateinit var adapter: UsbSyncFileAdapter

    override fun createView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        DialogUsbSyncFileBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initUI()
    }

    private fun initUI() {
        if (builder !is Builder) return
        val files = builder.files
        binding.btnSure.text = getString(R.string.usb_sync_confirm)

        adapter = UsbSyncFileAdapter()
        //默认全选：绝大多数场景用户就是想把新文件全拿走
        adapter.selectedNames.addAll(files.map { it.name })
        adapter.setOnItemClickListener { _, _, position ->
            val item = adapter.getItem(position) ?: return@setOnItemClickListener
            adapter.toggle(item.name)
            refreshSelectionUi()
        }
        binding.rvSyncFile.layoutManager = LinearLayoutManager(requireContext())
        binding.rvSyncFile.adapter = adapter
        adapter.submitList(files)

        binding.tvSelectAll.setOnClickListener {
            if (isAllSelected()) adapter.deselectAll() else adapter.selectAll()
            refreshSelectionUi()
        }
        binding.btnCancel.setOnClickListener {
            builder.onCancel.invoke()
            dismiss()
        }
        binding.btnSure.setOnClickListener {
            val selected = adapter.getSelectedFiles()
            if (selected.isEmpty()) {
                showTips(getString(R.string.tips_no_file_selected))
                return@setOnClickListener
            }
            builder.onConfirm.invoke(selected)
            dismiss()
        }
        refreshSelectionUi()
    }

    /**
     * 全选/全不选按已勾选数量判断
     *
     * 不用 `adapter.data.size`：submitList 的 diff 是异步的，紧接着读会拿到空列表。
     */
    private fun isAllSelected(): Boolean {
        if (builder !is Builder) return false
        return adapter.selectedNames.size >= builder.files.size
    }

    /**
     * 刷新勾选相关的文案
     *
     * 数量放在标题的「已选/可导入」里（如「待同步文件(3/31)」），不放在按钮上：按钮文案要跟着语言
     * 变长变短，塞进数字后各语种的断行、语序都不可控，标题这种纯名词短语更稳。
     */
    private fun refreshSelectionUi() {
        binding.tvSelectAll.text = getString(
            if (isAllSelected()) R.string.select_none else R.string.select_all
        )
        val total = (builder as? Builder)?.files?.size ?: 0
        binding.tvTitle.text =
            getString(R.string.usb_sync_files_title_count, adapter.selectedNames.size, total)
    }

    class Builder(
        val files: List<UsbFileInfo>,
        val onConfirm: (files: List<UsbFileInfo>) -> Unit,
        val onCancel: () -> Unit,
    ) : CommonDialog.Builder() {

        init {
            gravity = Gravity.BOTTOM
            widthRate = 1f
            cancelable = false
        }

        override fun build(): UsbSyncFileDialog = UsbSyncFileDialog(this)
    }
}
