package com.jieli.ai.glasses.ui.widget.dialog.file

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.recyclerview.widget.LinearLayoutManager
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.DialogSelectFileBinding
import com.jieli.ai.glasses.ui.widget.dialog.CommonDialog
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.bluetooth.utils.JL_Log
import java.io.File

/**
 * SelectFileDialog
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/17 14:41
 * note: 文件选择对话框
 */
class SelectFileDialog private constructor(builder: Builder) : CommonDialog(builder) {

    private lateinit var binding: DialogSelectFileBinding
    private lateinit var adapter: SelectFileAdapter

    private val openFileLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
            result.data?.data?.let { uri ->
                JL_Log.d(TAG, "openFileLauncher", "uri : $uri")
                val file = FileUtil.copyFileFromUri(requireContext(), uri, builder.folderPath)
                JL_Log.i(TAG, "openFileLauncher", "file : $file")
                if (null == file || !file.exists() || !file.isFile) {
                    JL_Log.i(TAG, "openFileLauncher", "Invalid file : $file")
                    showTips(getString(R.string.invalid_file))
                    return@registerForActivityResult
                }
                readFiles()
            }
        }

    override fun createView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        DialogSelectFileBinding.inflate(inflater, container, false).also {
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
        binding.btnAddFile.setOnClickListener {
            //ACTION_GET_CONTENT 返回的 Uri 自带读授权，不需要 READ_EXTERNAL_STORAGE；
            //之前先申请该权限，用户拒绝后反而选不了文件
            openFileChooser()
        }

        binding.btnCancel.setOnClickListener {
            dismiss()
        }
        binding.btnSure.setOnClickListener {
            dismiss()
            adapter.selectedItem?.let {
                builder.onFileSelected.invoke(it)
            }
        }

        adapter = SelectFileAdapter()
        adapter.setOnItemClickListener { _, _, position ->
            val item = adapter.getItem(position) ?: return@setOnItemClickListener
            if (adapter.isSelectedItem(item)) return@setOnItemClickListener
            adapter.selectedItem = item
        }
        adapter.setOnItemLongClickListener { _, _, position ->
            val item = adapter.getItem(position) ?: return@setOnItemLongClickListener false
            if (adapter.isSelectedItem(item)) return@setOnItemLongClickListener false
            FileUtil.deleteFile(item)
            adapter.removeAt(position)
            return@setOnItemLongClickListener true
        }
        binding.rvSelectFile.layoutManager = LinearLayoutManager(requireContext())
        binding.rvSelectFile.adapter = adapter

        builder.selectedFile?.let {
            adapter.selectedItem = it
        }

        readFiles()
    }

    private fun readFiles() {
        if (builder !is Builder) return
        val list = FileUtil.listFiles(builder.folderPath)
        adapter.submitList(list)
        if (adapter.selectedItem == null && list.isNotEmpty()) {
            adapter.selectedItem = list.first()
        }
    }

    private fun openFileChooser() {
        openFileLauncher.launch(Intent(Intent.ACTION_GET_CONTENT).apply {
            setType("*/*")
            addCategory(Intent.CATEGORY_OPENABLE)
        })
    }

    class Builder(
        val folderPath: String,
        var selectedFile: File? = null,
        val onFileSelected: (file: File) -> Unit
    ) : CommonDialog.Builder() {

        init {
            cancelable = false
            gravity = Gravity.BOTTOM
            widthRate = 1f
        }

        override fun build(): SelectFileDialog = SelectFileDialog(this)

    }
}