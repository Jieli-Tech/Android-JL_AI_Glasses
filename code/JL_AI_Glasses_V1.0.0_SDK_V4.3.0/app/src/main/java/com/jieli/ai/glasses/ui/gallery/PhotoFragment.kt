/**
 * Des:
 * author: Bob
 * date: 2026/05/20
 * Copyright: Jieli Technology
 * Modify date:
 * Modified by:
 */

package com.jieli.ai.glasses.ui.gallery

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.viewpager.widget.ViewPager
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.FragmentPhotoBinding
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.gallery.adapter.PhotoPageAdapter
import com.jieli.ai.glasses.ui.gallery.bean.JlFileInfo
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.ai.glasses.util.IntentConst
import com.jieli.ai.glasses.util.PermissionUtil
import com.jieli.bluetooth.utils.JL_Log
import permissions.dispatcher.NeedsPermission
import permissions.dispatcher.OnPermissionDenied
import permissions.dispatcher.OnShowRationale
import permissions.dispatcher.PermissionRequest
import permissions.dispatcher.PermissionUtils
import permissions.dispatcher.RuntimePermissions

private const val TAG = "PhotoFragment"
@Deprecated("使用MediaPreviewFragment代替", level = DeprecationLevel.WARNING  )
@RuntimePermissions
class PhotoFragment : BaseFragment() {
    private lateinit var binding: FragmentPhotoBinding
    private lateinit var adapter: PhotoPageAdapter
    private var selectPosition = 0
    private var selectFileInfo: JlFileInfo? = null
    private var editingPath: String? = null
    private var editStartTime = 0L

    /** 标记是否发生过编辑 */
    private var hasEdited = false

    private val editImageLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->

        JL_Log.d(TAG, "editImageLauncher", "resultCode=${result.resultCode}, RESULT_OK=${Activity.RESULT_OK}")
        JL_Log.d(TAG, "editImageLauncher", "edit completed, querying latest image to replace $editingPath")
        queryAndReplaceLatestImage()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        arguments?.let {
            selectPosition = it.getInt(IntentConst.FILE_INDEX, 0)

            val list = if (Build.VERSION.SDK_INT >= 33) {
                selectFileInfo = it.getParcelable(IntentConst.FILE_INFO, JlFileInfo::class.java)
                it.getParcelableArrayList(IntentConst.FILE_LIST, JlFileInfo::class.java)
            } else {
                selectFileInfo = it.getParcelable(IntentConst.FILE_INFO)
                it.getParcelableArrayList(IntentConst.FILE_LIST)
            }
            JL_Log.d(TAG, "onCreate", "file info=$selectFileInfo")
            list?.run { adapter = PhotoPageAdapter(requireContext(), this) }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentPhotoBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        selectFileInfo?.let { updateTitle(it.dateFormated, it.timeFormated) }
        binding.vpPhoto.adapter = adapter
        binding.vpPhoto.addOnPageChangeListener(onPageChangeListener)
        binding.vpPhoto.setCurrentItem(selectPosition)
        binding.ivBack.setOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
        binding.ivEdit.setOnClickListener {
            val currentItem = adapter.getItem(binding.vpPhoto.currentItem)
            JL_Log.d(TAG, "onViewCreated", "tvEdit clicked, currentItem path=${currentItem.path}, name=${currentItem.name}")
            this.tryToEditFile(currentItem.path ?: "")
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner) {
            requireActivity().finish()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        binding.vpPhoto.removeOnPageChangeListener(onPageChangeListener)
    }

    /**
     * 优先查找系统相册应用的编辑器，将其设置为 intent 的目标组件。
     * 如果找不到系统相册应用，则保持原始 intent（系统会弹出选择器或使用默认编辑器）。
     */
    private fun querySystemGalleryEditor(pm: android.content.pm.PackageManager, intent: Intent) {
        val resolveInfoList = pm.queryIntentActivities(
            intent,
            PackageManager.MATCH_DEFAULT_ONLY or PackageManager.GET_RESOLVED_FILTER
        )
        val galleryApp = resolveInfoList.firstOrNull { info ->
            isSystemGalleryApp(info.activityInfo.packageName)
        }
        if (galleryApp != null) {
            intent.setClassName(
                galleryApp.activityInfo.packageName,
                galleryApp.activityInfo.name
            )
            JL_Log.d(TAG, "querySystemGalleryEditor", "found system gallery editor: ${galleryApp.activityInfo.packageName}, " +
                        "activity=${galleryApp.activityInfo.name}")
        } else {
            JL_Log.d(TAG, "querySystemGalleryEditor", "no system gallery found among ${resolveInfoList.size} activities, " +
                        "fallback to default editor")
        }
    }

    /**
     * 判断指定包名是否为系统相册应用
     */
    private fun isSystemGalleryApp(packageName: String): Boolean {
        val galleryPackages = setOf(
            "com.android.gallery3d",           // AOSP / 通用
            "com.google.android.apps.photos",  // Google Photos / Pixel
            "com.samsung.android.gallery",     // Samsung
            "com.sec.android.gallery3d",       // Samsung (旧版)
            "com.miui.gallery",                // 小米
            "com.oppo.gallery3d",              // OPPO
            "com.oppo.gallery",              // OPPO
            "com.vivo.gallery",              // Vivo
            "com.coloros.gallery3d",           // ColorOS (OPPO/一加)
            "com.huawei.photos",               // 华为
            " com.huawei.gallery",
            "com.oneplus.gallery",             // 一加
            "com.sonyericsson.album",          // Sony
            "com.htc.album",                   // HTC
            "com.asus.gallery",                // ASUS
            "com.lge.gallery",                 // LG
            "com.meizu.media.gallery",         // 魅族
            "com.lenovo.scg",                  // 联想
            "com.zte.gallery"                  // 中兴
        )
        JL_Log.d(TAG, "isSystemGalleryApp", "checking if $packageName is a system gallery app")
        return packageName in galleryPackages
    }


    private fun queryAndReplaceLatestImage() {
        val targetPath = editingPath
        if (targetPath.isNullOrBlank()) {
            JL_Log.w(TAG, "queryAndReplaceLatestImage", "editingPath is null or blank, skip replace")
            return
        }
        doQueryAndReplaceLatestImage()
    }

    private var retryCount = 0

    private fun doQueryAndReplaceLatestImage() {
        val targetPath = editingPath
        if (targetPath.isNullOrBlank()) {
            JL_Log.w(TAG, "doQueryAndReplaceLatestImage", "editingPath is null or blank, skip replace")
            return
        }
        Thread {
            try {
                val latestImagePath = queryLatestImage()
                JL_Log.d(TAG, "doQueryAndReplaceLatestImage", "queryLatestImage result: $latestImagePath, retryCount=$retryCount")
                if (!latestImagePath.isNullOrBlank() && latestImagePath != targetPath) {
                    val sourceFile = java.io.File(latestImagePath)
                    if (sourceFile.exists()) {
                        val targetFile = java.io.File(targetPath)
                        val originalModified =
                            if (targetFile.exists()) targetFile.lastModified() else 0L
                        // step1: 新建 temp 文件，写入文件数据
                        val tempFile = java.io.File(targetPath + ".tmp")
                        sourceFile.inputStream().use { input ->
                            tempFile.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                        // step2: 设置 temp 文件的 lastModified
                        if (originalModified > 0) {
                            tempFile.setLastModified(originalModified)
                        } else {
                            tempFile.setLastModified(System.currentTimeMillis())
                        }
                        // step3: 删除原文件，重命名 temp 文件为目标文件
                        if (targetFile.exists()) {
                            val deleted = targetFile.delete()
                            JL_Log.d(TAG, "doQueryAndReplaceLatestImage", "deleted original target file=$targetPath, result=$deleted")
                        }
                        val renamed = tempFile.renameTo(targetFile)
                        JL_Log.d(TAG, "doQueryAndReplaceLatestImage", "renamed temp to target=$targetPath, result=$renamed, " +
                                    "copied ${sourceFile.length()} bytes from $latestImagePath")
                        retryCount = 0
                    } else {
                        JL_Log.w(TAG, "doQueryAndReplaceLatestImage", "latest image file not exists: $latestImagePath")
                    }
                    finishReplace()
                } else if (retryCount < 3) {
                    // 编辑器可能将图片保存到了新路径，MediaStore 还未扫描到，延迟重试
                    retryCount++
                    JL_Log.d(TAG, "doQueryAndReplaceLatestImage", "not found yet, retry after 800ms, retryCount=$retryCount")
                    Thread.sleep(800)
                    activity?.runOnUiThread {
                        doQueryAndReplaceLatestImage()
                    }
                } else {
                    JL_Log.d(TAG, "doQueryAndReplaceLatestImage", "max retries reached, treat as in-place edit")
                    retryCount = 0
//                    finishReplace()
                }
            } catch (e: Exception) {
                JL_Log.e(TAG, "doQueryAndReplaceLatestImage", "replace image error: ${e.message}")
                retryCount = 0
                finishReplace()
            }
        }.start()
    }

    private fun finishReplace() {
        hasEdited = true
        activity?.runOnUiThread {
            val resultIntent = Intent().apply {
                putExtra(IntentConst.EDITED_FILE_PATH, editingPath)
            }
            activity?.setResult(Activity.RESULT_OK, resultIntent)
            adapter.notifyEdited()
            JL_Log.d(TAG, "finishReplace", "adapter notified, UI refreshed, setResult=RESULT_OK, editedPath=$editingPath")
        }
    }

    private fun queryLatestImage(): String? {
        val context = context ?: return null
        // 减去 2 秒的缓冲，避免秒级精度导致遗漏同秒保存的图片
        val startTimeSec = editStartTime / 1000 - 2
        val projection = arrayOf(
            MediaStore.Images.Media.DATA,
            MediaStore.Images.Media.DATE_ADDED
        )
        val selection = "${MediaStore.Images.Media.DATE_ADDED} >= ?"
        val selectionArgs = arrayOf(startTimeSec.toString())
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"

        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            sortOrder
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val path =
                    cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATA))
                val dateAdded =
                    cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED))
                JL_Log.d(TAG, "queryLatestImage", "found latest image: path=$path, dateAdded=$dateAdded, startTimeSec=$startTimeSec")
                return path
            }
        }
        return null
    }

    private val onPageChangeListener = object : ViewPager.OnPageChangeListener {
        override fun onPageScrolled(
            position: Int,
            positionOffset: Float,
            positionOffsetPixels: Int
        ) {
        }

        override fun onPageSelected(position: Int) {
            val item = adapter.getItem(position)
            updateTitle(item.dateFormated, item.timeFormated)
        }

        override fun onPageScrollStateChanged(state: Int) {}
    }

    private fun updateTitle(date: String?, time: String?) {
        binding.tvFileDate.text = date
        binding.tvFileTime.text = time
    }

    private fun tryToEditFile(filePath: String) {
        val hasReadPermission = PermissionUtil.hasReadStoragePermission(requireContext())
        val hasWritePermission = PermissionUtil.hasWriteStoragePermission(requireContext())
        JL_Log.d(
            TAG, "tryToDownloadFile", "hasReadPermission : $hasReadPermission, " +
                    "hasWritePermission : $hasWritePermission"
        )
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && (!hasReadPermission || !hasWritePermission)) {
            showPermissionTipsDialog(getString(R.string.edit_media_permission_tips))
            readStoragePermissionAllowWithPermissionCheck(filePath)
            return
        }
        // 部分手机走媒体库权限，先尝试获取媒体库权限
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
//            val hasMediaPermission = PermissionUtil.hasMediaPermission(requireContext())
            val hasMediaPermission = PermissionUtils.hasSelfPermissions(
                context,
                Manifest.permission.READ_MEDIA_IMAGES
            )
            JL_Log.d(
                TAG, "tryToDownloadFile", "hasMediaPermission : $hasMediaPermission"
            )
            if (!hasMediaPermission) {
                showPermissionTipsDialog(getString(R.string.edit_media_permission_tips))
                readMediaPermissionAllowWithPermissionCheck(filePath)
                return
            }
        }
        // Android 10-12 (API 29-32)：分区存储下，通过 MediaStore 查询图片无需运行时权限，
        // 通过 FileProvider URI + FLAG_GRANT_READ_URI_PERMISSION 即可让编辑器读取文件，直接跳转
        goToEditFileActivity(filePath)
    }

    private fun goToEditFileActivity(filePath: String) {
        val uri = FileUtil.getUriByPath(requireContext(), filePath)
        JL_Log.d(TAG, "goToEditFileActivity", "getUriByPath result=$uri")
        uri?.let { imageUri ->
            val intent = Intent(Intent.ACTION_EDIT).apply {
                setDataAndType(imageUri, "image/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            // 优先查找系统相册应用
            val pm = requireContext().packageManager
            querySystemGalleryEditor(pm, intent)
            val hasActivity = intent.resolveActivity(pm) != null
            JL_Log.d(TAG, "goToEditFileActivity", "ACTION_EDIT intent resolveActivity=$hasActivity, package=${intent.`package`}")
            if (hasActivity) {
                JL_Log.d(TAG, "goToEditFileActivity", "launching edit image intent, uri=$imageUri")
                editingPath = filePath
                editStartTime = System.currentTimeMillis()
                editImageLauncher.launch(intent)
            } else {
                JL_Log.w(TAG, "goToEditFileActivity", "No activity found to handle ACTION_EDIT")
                editingPath = filePath
                editStartTime = System.currentTimeMillis()
                editImageLauncher.launch(intent)
            }
        } ?: JL_Log.w(TAG, "goToEditFileActivity", "uri is null, skip edit")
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
        goToEditFileActivity(filePath)
    }

    @OnShowRationale(value = [Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE])
    fun showRelationFromStoragePermission(request: PermissionRequest) {
        request.proceed()
    }

    @OnPermissionDenied(value = [Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE])
    fun onDeniedFromStoragePermission() {
        dismissPermissionTipsDialog()
        showTips(
            getString(
                R.string.tips_permission_denied,
                getString(R.string.read_write_storage_permission)
            )
        )
    }

    @NeedsPermission(value = [Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO])
    fun readMediaPermissionAllow(filePath: String) {
        dismissPermissionTipsDialog()
        goToEditFileActivity(filePath)
    }

    @OnShowRationale(value = [Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO])
    fun showRelationFromMediaPermission(request: PermissionRequest) {
        request.proceed()
    }

    @OnPermissionDenied(value = [Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO])
    fun onDeniedFromMediaPermission() {
        dismissPermissionTipsDialog()
        showTips(
            getString(
                R.string.tips_permission_denied,
                getString(R.string.read_write_image_and_video_permission)
            )
        )
    }
}