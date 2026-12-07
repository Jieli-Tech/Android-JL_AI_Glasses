package com.jieli.ai.glasses.ui.mine.log

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.get
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.FragmentLogFileBinding
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.widget.decoration.CommonItemDecoration
import com.jieli.ai.glasses.ui.widget.dialog.TipsDialog
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.ai.glasses.util.PermissionUtil
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.ai.glasses.util.hide
import com.jieli.ai.glasses.util.show
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.mcxtzhang.swipemenulib.SwipeMenuLayout

import permissions.dispatcher.NeedsPermission
import permissions.dispatcher.OnPermissionDenied
import permissions.dispatcher.OnShowRationale
import permissions.dispatcher.PermissionRequest
import permissions.dispatcher.RuntimePermissions
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * LogFileFragment
 *
 * @author zqjasonZhong
 * @since 2024/12/27
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 打印文件界面
 */
@RuntimePermissions
class LogFileFragment : BaseFragment() {

    companion object {
        fun newInstance() = LogFileFragment()
    }

    private lateinit var binding: FragmentLogFileBinding
    private lateinit var viewModel: LogFileViewModel
    private lateinit var adapter: LogFileAdapter

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentLogFileBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[LogFileViewModel::class]
        initUI()
        addObserver()
        viewModel.readLogFiles()
    }

    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        onRequestPermissionsResult(requestCode, grantResults)
    }

    @NeedsPermission(value = [Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE])
    fun readStoragePermissionAllow(filePath: String) {
        val hasReadPermission = PermissionUtil.hasReadStoragePermission(requireContext())
        val hasWritePermission = PermissionUtil.hasWriteStoragePermission(requireContext())
        JL_Log.d(
            TAG,
            "readStoragePermissionAllow",
            "hasReadPermission : $hasReadPermission, hasWritePermission : $hasWritePermission"
        )
        dismissPermissionTipsDialog()
        copyFileToDownloadFolder(filePath)
    }

    @OnShowRationale(value = [Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE])
    fun showRelationFromStoragePermission(request: PermissionRequest) {
        request.proceed()
    }

    @OnPermissionDenied(value = [Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE])
    fun onDeniedFromStoragePermission() {
        dismissPermissionTipsDialog()
        showError(
            getString(
                R.string.tips_permission_denied,
                getString(R.string.read_write_storage_permission)
            )
        )
    }

    private fun initUI() {
        binding.viewTopBar.tvTitle.text = getString(R.string.log_file)
        binding.viewTopBar.btnLeft.setOnClickListener { finish(100) }
        binding.viewTopBar.btnRight.setCompoundDrawablesWithIntrinsicBounds(
            0,
            0,
            R.drawable.ic_cleaning_black,
            0
        )
        binding.viewTopBar.btnRight.setOnClickListener {
            viewModel.clearLog()
        }

        adapter = LogFileAdapter()
        adapter.setOnItemClickListener { adapter, _, position ->
            val file =
                (adapter as LogFileAdapter).getItem(position) ?: return@setOnItemClickListener
            tryToOpenFile(file.path)
        }
        adapter.addOnItemChildClickListener(R.id.btn_download) { adapter, _, position ->
            val file =
                (adapter as LogFileAdapter).getItem(position) ?: return@addOnItemChildClickListener
            if (FileUtil.isFileInDownload(requireContext(), file.name)) {
                return@addOnItemChildClickListener
            }
            tryToDownloadFile(file.path)
            return@addOnItemChildClickListener
        }
        adapter.addOnItemChildClickListener(R.id.btn_share) { adapter, _, position ->
            val file =
                (adapter as LogFileAdapter).getItem(position) ?: return@addOnItemChildClickListener
            tryToShareFile(file.path)
        }
        adapter.addOnItemChildClickListener(R.id.btn_remove) { adapter, _, position ->
            val file =
                (adapter as LogFileAdapter).getItem(position) ?: return@addOnItemChildClickListener
            viewModel.deleteFile(file.path)
            binding.rvLogFile[position].findViewById<SwipeMenuLayout?>(R.id.main)?.quickClose()
        }
        binding.rvLogFile.layoutManager = LinearLayoutManager(requireContext())
        binding.rvLogFile.adapter = adapter
        binding.rvLogFile.addItemDecoration(
            CommonItemDecoration(
                requireContext(),
                ContextCompat.getColor(requireContext(), R.color.line_color),
                RecyclerView.VERTICAL, ViewUtil.dp2px(requireContext(), 1)
            )
        )

        binding.viewTopBar.btnRight.hide()
    }

    private fun addObserver() {
        viewModel.storageAvailableMLD.observe(viewLifecycleOwner) { available ->
            if (!isFragmentValid) return@observe
            // null 是还没读过，别当成「不可用」
            if (available != false) return@observe
            showTips(getString(R.string.log_storage_fallback_tips))
        }
        viewModel.logFilesMLD.observe(viewLifecycleOwner) {
            if (!isFragmentValid) return@observe
            adapter.submitList(it)
            binding.viewTopBar.btnRight.apply {
                if (it.isEmpty()) {
                    hide()
                } else {
                    show()
                }
            }
        }
        viewModel.opResMLD.observe(viewLifecycleOwner) {
            if (!isFragmentValid || it.isSuccess()) return@observe
            val op = when (it.op) {
                LogFileViewModel.OP_DELETE_FILE -> getString(R.string.op_delete_file)
                LogFileViewModel.OP_DELETE_FOLDER -> getString(R.string.op_delete_folder)
                else -> it.op.toString()
            }
            showError(
                CommonUtil.formatString(
                    "%s%s.\n%s: %s, %s : %s.",
                    op,
                    getString(R.string.op_failed),
                    getString(R.string.error_code),
                    CommonUtil.formatInt(it.code),
                    getString(R.string.error_msg),
                    it.message
                )
            )
        }
    }

    @SuppressLint("QueryPermissionsNeeded")
    private fun tryToOpenFile(filePath: String) {
        val file = File(filePath)
        if (!file.exists()) {
            showTips(getString(R.string.file_not_found))
            return
        }
        try {
            val uri = FileUtil.getUriByFile(requireContext(), file)
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "text/plain")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }.also { intent ->
                if (intent.resolveActivity(requireContext().packageManager) == null) {
                    showTips(getString(R.string.open_file_failed_by_other_app))
                    return
                }
                requireActivity().startActivity(intent)
            }
        } catch (e: Exception) {
            JL_Log.e(TAG, "tryToOpenFile", "exception : " + e.message)
            showError(getString(R.string.open_file_exception))
        }
    }

    private fun tryToDownloadFile(filePath: String) {
        val hasReadPermission = PermissionUtil.hasReadStoragePermission(requireContext())
        val hasWritePermission = PermissionUtil.hasWriteStoragePermission(requireContext())
        JL_Log.d(
            TAG, "tryToDownloadFile", "hasReadPermission : $hasReadPermission, " +
                    "hasWritePermission : $hasWritePermission"
        )
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && (!hasReadPermission || !hasWritePermission)) {
            showPermissionTipsDialog(getString(R.string.download_file_permission_tips))
            readStoragePermissionAllowWithPermissionCheck(filePath)
            return
        }
        copyFileToDownloadFolder(filePath)
    }

    private fun copyFileToDownloadFolder(filePath: String) {
        val file = File(filePath)
        if (!file.exists()) {
            showTips(getString(R.string.file_not_found))
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val value = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOWNLOADS}/${FileUtil.DIR_APP_HOME}"
                )
            }
            val uri = requireContext().contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                value
            )
            if (uri == null) {
                JL_Log.e(TAG, "copyFileToDownloadFolder", "insert download uri failed.")
                showError(getString(R.string.download_file_exception))
                return
            }
            copyFile(uri, filePath)
        } else {
            copyFileToDownloadFolderLegacy(file)
        }
    }

    /**
     * Android 9 及以下的下载：自己建目录、直接写文件
     *
     * 低版本没有 MediaStore.Downloads，【不能】拿 FileProvider 的 content uri 走
     * `openOutputStream`：FileProvider 只管授权读，目标文件不存在时它直接抛 ENOENT，
     * 不会替调用方创建文件（Android 9 实测下载必失败）。有 WRITE_EXTERNAL_STORAGE
     * 时直接按公共 Download 路径写最简单可靠。
     */
    private fun copyFileToDownloadFolderLegacy(file: File) {
        val outputFile = File(FileUtil.getDownloadFilePath(file.name))
        try {
            outputFile.parentFile?.mkdirs()
            FileInputStream(file).use { input ->
                FileOutputStream(outputFile).use { output -> input.copyTo(output) }
            }
            showDownloadResultDialog(FileUtil.formatFilePath(outputFile.path))
            adapter.updateItemByFilePath(file.path)
        } catch (e: IOException) {
            JL_Log.e(TAG, "copyFileToDownloadFolderLegacy", "exception : " + e.message)
            showError(getString(R.string.download_file_exception))
        }
    }

    private fun copyFile(folderUri: Uri, filePath: String) {
        val file = File(filePath)
        if (!file.exists()) {
            showTips(getString(R.string.file_not_found))
            return
        }
        try {
            val outputStream = requireContext().contentResolver.openOutputStream(folderUri)
            if (outputStream == null) {
                //insert 出来的记录打不开时删掉，否则相册/下载里留下一条空记录还谎报成功
                requireContext().contentResolver.delete(folderUri, null, null)
                JL_Log.e(TAG, "copyFile", "open output stream failed, uri : $folderUri")
                showError(getString(R.string.download_file_exception))
                return
            }
            outputStream.use { output ->
                FileInputStream(file).use { input -> input.copyTo(output) }
            }
            //统一走 formatFilePath：内部兜底路径会显示成 [内部]/...，不能再本地硬编码替换前缀
            val downloadFilePath = FileUtil.formatFilePath(FileUtil.getDownloadFilePath(file.name))
            showDownloadResultDialog(downloadFilePath)
            adapter.updateItemByFilePath(filePath)
        } catch (e: IOException) {
            requireContext().contentResolver.delete(folderUri, null, null)
            JL_Log.e(TAG, "copyFile", "exception : " + e.message)
            showError(getString(R.string.download_file_exception))
        }
    }

    private fun tryToShareFile(filePath: String) {
        val file = File(filePath)
        if (!file.exists()) {
            showTips(getString(R.string.file_not_found))
            return
        }
        try {
            val uri = FileUtil.getUriByFile(requireContext(), file)
            Intent(Intent.ACTION_SEND).apply {
                setType("text/plain")
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }.also { intent ->
                requireActivity().startActivity(
                    Intent.createChooser(
                        intent,
                        getString(R.string.share_log_file)
                    )
                )
            }
        } catch (e: Exception) {
            JL_Log.e(TAG, "tryToShareFile", "exception : " + e.message)
            showError(getString(R.string.share_file_exception))
        }
    }

    private fun showDownloadResultDialog(filePath: String) {
        if (!isFragmentValid) return
        TipsDialog.Builder()
            .title(getString(R.string.download_file_successful))
            .content(filePath)
            .confirmBtn().build()
            .show(childFragmentManager, "Download_Result")
    }
}