package com.jieli.ai.glasses.ui.widget.dialog.file

import android.content.Context
import android.view.ViewGroup
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.util.FileUtil
import java.io.File

/**
 * SelectFileAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/17 14:34
 * note: 选择文件适配器
 */
class SelectFileAdapter : BaseQuickAdapter<File, QuickViewHolder>() {

    var selectedItem: File? = null
        set(value) {
            if (field != value) {
                field = value
                notifyDataSetChanged()
            }
        }

    override fun onBindViewHolder(
        holder: QuickViewHolder,
        position: Int,
        item: File?
    ) {
        if (null == item) return
        holder.setText(R.id.tvTitle, item.name)
        val desc =
            "${context.getString(R.string.file_size)} : ${FileUtil.formatFileSize(item.length())}," +
                    " ${context.getString(R.string.file_path)} : ${FileUtil.formatFilePath(item.path)}"
        holder.setText(R.id.tvDesc, desc)
        holder.setImageResource(
            R.id.ivChooseState,
            if (isSelectedItem(item)) R.drawable.ic_choose_sel else R.drawable.ic_choose_nor
        )
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_select_file, parent)


    fun isSelectedItem(file: File?): Boolean = file != null && selectedItem == file
}