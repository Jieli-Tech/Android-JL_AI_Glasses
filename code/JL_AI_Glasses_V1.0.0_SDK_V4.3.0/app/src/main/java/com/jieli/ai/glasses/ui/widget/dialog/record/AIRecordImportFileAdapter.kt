package com.jieli.ai.glasses.ui.widget.dialog.record

import android.content.Context
import android.view.ViewGroup
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.record.RecordType
import com.jieli.ai.glasses.tool.record.uitl.RecordFileNameUtil
import com.jieli.filebrowse.bean.RegFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * AIRecordImportFileAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/10/15
 * note: 待导入录音文件列表适配器（多选）
 *
 * 勾选状态按文件名维护而不是下标：列表可能因重新查询整体换掉，下标会串位。勾选态照仓库既有做法
 * 用 [R.id.ivChooseState] 图标切换（本仓库没有任何 CheckBox 用法）。
 *
 * 条目副标题**现算**而不是取设备端字段：`RegFile` 只有名字/簇号/盘符，没有体积与时间，而文件名
 * 本身带着类型与时间戳（见 [RecordFileNameUtil]），解析出来比展示原始文件名有用得多。
 */
class AIRecordImportFileAdapter : BaseQuickAdapter<RegFile, QuickViewHolder>() {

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
    ): QuickViewHolder = QuickViewHolder(R.layout.item_ai_record_import_file, parent)

    override fun onBindViewHolder(holder: QuickViewHolder, position: Int, item: RegFile?) {
        if (null == item) return
        holder.setText(R.id.tvTitle, item.name)
        holder.setText(R.id.tvDesc, buildDesc(item.name))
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
     * 只在用户点「导入」时调用，此时 submitList 的异步 diff 早已完成。
     */
    fun getSelectedFiles(): List<RegFile> = items.filter { selectedNames.contains(it.name) }

    /**
     * 副标题：录音类型 + 录音时间
     *
     * 时间戳解析不出来（老固件的命名、文件名被改过）时只留类型，不显示一个假时间。
     */
    private fun buildDesc(fileName: String): String {
        val typeName = context.getString(
            if (RecordFileNameUtil.getRecordType(fileName) == RecordType.CALL_RECORDING) {
                R.string.call_recording
            } else {
                R.string.live_recording
            }
        )
        val timestamp = RecordFileNameUtil.getDevRecordFileTimeStamp(fileName)
        if (timestamp <= 0) return typeName
        return "$typeName  ${timeFormat.format(Date(timestamp))}"
    }
}
