package com.jieli.ai.glasses.ui.widget.dialog.usb

import android.content.Context
import android.view.ViewGroup
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.tool.usb.bean.UsbFileInfo
import com.jieli.ai.glasses.util.FileUtil
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * UsbSyncFileAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/9/28
 * note: 待同步文件列表适配器（多选）
 *
 * 勾选状态按文件名维护而不是下标：列表可能因重新查询整体换掉，下标会串位。勾选态照仓库既有做法
 * 用 [R.id.ivChooseState] 图标切换（本仓库没有任何 CheckBox 用法）。
 *
 * 列表规模是「一次录像产生的文件数」（几十到几百），切换勾选直接 `notifyDataSetChanged()` 重建，
 * 省掉下标查找，也不会因为 submitList 的异步 diff 而算错位置。
 */
class UsbSyncFileAdapter : BaseQuickAdapter<UsbFileInfo, QuickViewHolder>() {

    /**
     * 已勾选的文件名
     */
    val selectedNames: MutableSet<String> = mutableSetOf()

    /**
     * 只在弹窗内使用，弹窗只在主线程操作，共用一份格式化器是安全的
     */
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_usb_sync_file, parent)

    override fun onBindViewHolder(holder: QuickViewHolder, position: Int, item: UsbFileInfo?) {
        if (null == item) return
        holder.setText(R.id.tvTitle, item.name)
        val desc = "${context.getString(R.string.file_size)}:${FileUtil.formatFileSize(item.size)}" +
                "  ${timeFormat.format(Date(item.lastModified))}"
        holder.setText(R.id.tvDesc, desc)
        holder.setImageResource(
            R.id.ivChooseState,
            if (isSelected(item.name)) R.drawable.ic_choose_sel else R.drawable.ic_choose_nor
        )
    }

    fun isSelected(name: String): Boolean = selectedNames.contains(name)

    /**
     * 切换勾选状态
     *
     * @return 切换后的勾选状态
     */
    fun toggle(name: String): Boolean {
        val selected = if (selectedNames.remove(name)) {
            false
        } else {
            selectedNames.add(name)
            true
        }
        notifyDataSetChanged()
        return selected
    }

    fun selectAll() {
        selectedNames.clear()
        items.forEach { selectedNames.add(it.name) }
        notifyDataSetChanged()
    }

    fun deselectAll() {
        selectedNames.clear()
        notifyDataSetChanged()
    }

    /**
     * 按列表顺序取出勾选的文件
     *
     * 只在用户点「同步」时调用，此时 submitList 的异步 diff 早已完成。
     */
    fun getSelectedFiles(): List<UsbFileInfo> = items.filter { selectedNames.contains(it.name) }
}
