package com.jieli.ai.glasses.ui.mine.log

import android.content.Context
import android.view.ViewGroup
import androidx.constraintlayout.widget.ConstraintLayout
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.util.FileUtil
import java.io.File

/**
 * LogFileAdapter
 * @author zqjasonZhong
 * @since 2024/12/27
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 日志文件适配器
 */
class LogFileAdapter : BaseQuickAdapter<File, QuickViewHolder>() {

    fun updateItemByFilePath(filePath: String) {
        val file = getItemByFilePath(filePath) ?: return
        notifyItemChanged(itemIndexOfFirst(file))
    }

    private fun getItemByFilePath(filePath: String): File? {
        for (file in items) {
            if (file.path == filePath) {
                return file
            }
        }
        return null
    }

    override fun onBindViewHolder(
        holder: QuickViewHolder,
        position: Int,
        item: File?
    ) {
        if(null == item) return
        holder.setText(R.id.tv_file_name, item.name)
        holder.setText(R.id.tv_file_size, FileUtil.formatFileSize(item.length()))
        holder.setImageResource(
            R.id.btn_download, if (FileUtil.isFileInDownload(context, item.name)) {
                R.drawable.ic_downloaded_green
            } else {
                R.drawable.ic_download_blue
            }
        )
        holder.getView<ConstraintLayout>(R.id.cl_content).setOnClickListener { v ->
            getOnItemClickListener()?.onClick(this@LogFileAdapter, v, itemIndexOfFirst(item))
        }
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_log_file, parent)
}