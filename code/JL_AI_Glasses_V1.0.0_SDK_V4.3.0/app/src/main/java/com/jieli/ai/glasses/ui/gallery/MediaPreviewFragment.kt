package com.jieli.ai.glasses.ui.gallery

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.viewpager.widget.ViewPager
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.FragmentMediaPreviewBinding
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.gallery.adapter.MediaPageAdapter
import com.jieli.ai.glasses.ui.gallery.bean.JlFileInfo
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.ai.glasses.util.IntentConst
import com.jieli.ai.glasses.util.PermissionUtil
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.show
import com.jieli.bluetooth.utils.JL_Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import permissions.dispatcher.NeedsPermission
import permissions.dispatcher.OnPermissionDenied
import permissions.dispatcher.OnShowRationale
import permissions.dispatcher.PermissionRequest
import permissions.dispatcher.PermissionUtils
import permissions.dispatcher.RuntimePermissions

/**
 *
 * @ClassName:      MediaPreviewFragment
 * @Description:     媒体预览（图片 + 视频 ViewPager），集成图片编辑能力
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/29 14:10
 */
@RuntimePermissions
class MediaPreviewFragment : BaseFragment() {

    companion object {

        /**
         * 距末尾还有几页时开始续读
         */
        private const val LOAD_MORE_THRESHOLD = 3
    }

    private lateinit var binding: FragmentMediaPreviewBinding
    private lateinit var adapter: MediaPageAdapter
    private var selectPosition = 0
    private var previousPosition = 0
    private var selectFileInfo: JlFileInfo? = null
    private var hideToolbar = false
    private var isVideo = false

    /**
     * 退后台时被自动暂停的页下标，-1 表示当前没有
     *
     * 只记「我们主动暂停的」那一个：用户自己按下的暂停不该在回前台时被续上。
     */
    private var autoPausedPosition = -1

    /**
     * 续读用的分页器
     *
     * 相册网格是惰性分页的，传给预览的只有「已加载前缀」；[pager] 从网格读到的游标位置继续往下读，
     * 否则预览滑到已加载边界就到头了。
     */
    private var pager: GalleryPager? = null
    private var category: Int = GalleryVM.CATEGORY_ALL
    private var isLoadingMore = false
    private var isAllLoaded = false

    /**
     * 进入预览页时是不是竖屏
     *
     * 决定全屏/返回的语义：
     * - 竖屏进入：全屏是「主动切横屏」，返回先退出全屏，再返回才关页面；
     * - 横屏进入：用户本来就横着拿，全屏没有意义，按钮不生效，返回直接关页面。
     */
    private var enterPortrait = true

    // region 图片编辑

    private var editingPath: String? = null
    private var editStartTime = 0L
    private var hasEdited = false
    private var retryCount = 0

    private val editImageLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        JL_Log.d(TAG, "editImageLauncher", "resultCode=${result.resultCode}, RESULT_OK=${Activity.RESULT_OK}")
        JL_Log.d(TAG, "editImageLauncher", "edit completed, querying latest image to replace $editingPath")
        queryAndReplaceLatestImage()
    }

    // endregion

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
            list?.run { adapter = MediaPageAdapter(requireContext(), this) }

            //续读游标：从网格读到的位置接着往下读，滑到末尾才不会被截断
            category = it.getInt(IntentConst.PAGER_CATEGORY, GalleryVM.CATEGORY_ALL)
            pager = GalleryPager.create(requireContext()).apply {
                seek(
                    GalleryPager.Cursor(
                        folder = it.getInt(IntentConst.PAGER_FOLDER_INDEX, 0),
                        file = it.getInt(IntentConst.PAGER_FILE_INDEX, 0),
                    )
                )
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentMediaPreviewBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        //只在进入页面时记一次：之后用户怎么转屏都不改这次会话的语义
        enterPortrait =
            resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        selectFileInfo?.let {
            updateTitle(it.dateFormated, it.timeFormated)
            isVideo = it.isVideo
            updateToolbar()
        }
        binding.vpMedia.adapter = adapter
        binding.vpMedia.addOnPageChangeListener(onPageChangeListener)
        previousPosition = selectPosition
        binding.vpMedia.setCurrentItem(selectPosition)

        if (selectFileInfo?.isVideo == true) {
            adapter.resumeVideo(selectPosition)
        }

        adapter.setOnClickListener { _ ->
            hideToolbar = !hideToolbar
            updateToolbar()
        }
        adapter.setFullscreenClick {
            onFullscreenClick()
        }
        binding.ivBack.setOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
        binding.ivEdit.setOnClickListener {
            val currentItem = adapter.getItem(binding.vpMedia.currentItem)
            JL_Log.d(TAG, "onViewCreated", "tvEdit clicked, currentItem path=${currentItem.path}, name=${currentItem.name}")
            this.tryToEditFile(currentItem.path ?: "")
        }
        // 返回语义按「进入页面时的方向」定：
        // - 竖屏进入：横屏是主动切的全屏，返回先退出全屏，再按一次才关页面；
        // - 横屏进入：本来就没有全屏概念，返回直接关页面。
        //
        // 退出全屏必须强制竖屏：只设 SCREEN_ORIENTATION_USER 时，手机仍横拿就不会真的转回来，
        // 界面毫无变化，返回会被当成"失效"（现场连续多次 startBackNavigation 都没关掉预览）。
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner) {
            val isLandscape =
                resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            if (enterPortrait && isLandscape) {
                changeOrientation()
            } else {
                requireActivity().finish()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        //回前台只续播退后台时被自动暂停的那一个，用户自己按下的暂停不动
        if (autoPausedPosition >= 0) {
            adapter.resumeVideo(autoPausedPosition)
            autoPausedPosition = -1
        }
    }

    override fun onStop() {
        super.onStop()
        //此前这条路径只由 ViewPager 翻页驱动暂停，没有任何生命周期钩子，退后台会一直响
        if (adapter.pauseVideo(previousPosition)) {
            autoPausedPosition = previousPosition
            JL_Log.d(TAG, "onStop", "auto paused video at $previousPosition")
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        autoPausedPosition = -1
        binding.vpMedia.removeOnPageChangeListener(onPageChangeListener)
        adapter.destroy()
    }

    // region 工具栏

    private fun updateTitle(date: String?, time: String?) {
        binding.tvFileDate.text = date
        binding.tvFileTime.text = time
    }

    private fun updateToolbar() {
        if (hideToolbar) binding.clPlayerTopBar.gone() else binding.clPlayerTopBar.show()
        if (isVideo) binding.ivEdit.gone() else binding.ivEdit.show()
        if (isVideo) {
            if (!hideToolbar) {
                adapter.showPlayBar(previousPosition)
            } else {
                adapter.hidePlayBar(previousPosition)
            }
        }
    }

    // endregion

    // region ViewPager 页面切换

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
            isVideo = item.isVideo
            updateToolbar()
            if (previousPosition != position) {
                adapter.pauseVideo(previousPosition)
                previousPosition = position
            }
            if (isVideo) {
                adapter.resumeVideo(position)
            }
            loadMoreIfNeeded(position)
        }

        override fun onPageScrollStateChanged(state: Int) {}
    }

    /**
     * 滑到接近末尾时续读下一页
     *
     * 网格是惰性分页的，传进来的只有「已加载前缀」；不续读的话滑到这里就到头了。
     * 用 `light = true` 读：预览只用到路径与日期，跳过视频时长解析（那是逐文件开销的大头）。
     */
    private fun loadMoreIfNeeded(position: Int) {
        if (isAllLoaded || isLoadingMore) return
        if (position < adapter.count - LOAD_MORE_THRESHOLD) return
        val pager = pager ?: return
        isLoadingMore = true
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val result = pager.readPage(category, GalleryPager.PAGE_SIZE, light = true)
            withContext(Dispatchers.Main) {
                isLoadingMore = false
                if (!isAdded || view == null) return@withContext
                pager.commit(result)
                isAllLoaded = result.exhausted
                if (result.files.isEmpty()) return@withContext
                JL_Log.d(TAG, "loadMoreIfNeeded", "append ${result.files.size} items, exhausted=$isAllLoaded")
                adapter.appendItems(result.files)
            }
        }
    }

    // endregion

    // region 屏幕旋转

    /**
     * 全屏按钮
     *
     * 只有「竖屏进入」的会话才有全屏语义；横屏进入时用户本来就横着拿，按钮不生效。
     */
    private fun onFullscreenClick() {
        if (!enterPortrait) {
            JL_Log.i(TAG, "onFullscreenClick", "entered in landscape, ignore fullscreen toggle")
            return
        }
        changeOrientation()
    }

    private fun changeOrientation() {
        val orientation = resources.configuration.orientation
        val isLandscape = orientation == Configuration.ORIENTATION_LANDSCAPE
        JL_Log.i(TAG, "changeOrientation", "orientation=$orientation, isLandscape=$isLandscape")
        if (isLandscape) {
            // 横屏 → 退出全屏：必须**强制竖屏**。设 SCREEN_ORIENTATION_USER 时，手机仍横拿就不会
            // 真的转回竖屏，界面毫无变化——返回键和全屏按钮都会看起来"失灵"。
            binding.vpMedia.isScrollable = true
            requireActivity().setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
            binding.btnFullscreen.show()
            binding.clPlayerTopBar.setBackgroundColor(
                ContextCompat.getColor(requireContext(), R.color.black)
            )
        } else {
            // 竖屏 → 进入全屏
            binding.vpMedia.isScrollable = false
            requireActivity().setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
            binding.btnFullscreen.gone()
            binding.clPlayerTopBar.setBackgroundColor(Color.parseColor("#4F000000"))
        }
        adapter.changeOrientation(previousPosition, orientation)
    }

    // endregion

    // region 通知编辑刷新

    private fun notifyEdited() {
        hasEdited = true
        activity?.runOnUiThread {
            val resultIntent = Intent().apply {
                putExtra(IntentConst.EDITED_FILE_PATH, editingPath)
            }
            activity?.setResult(Activity.RESULT_OK, resultIntent)
            adapter.notifyEdited()
            JL_Log.d(TAG, "notifyEdited", "adapter notified, UI refreshed, setResult=RESULT_OK, editedPath=$editingPath")
        }
    }

    // endregion

    // region 图片编辑流程

    /**
     * 优先查找系统相册应用的编辑器
     */
    private fun querySystemGalleryEditor(pm: PackageManager, intent: Intent) {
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
            JL_Log.d(TAG, "querySystemGalleryEditor", "no system gallery found among ${resolveInfoList.size} activities, fallback to default editor")
        }
    }

    /**
     * 判断指定包名是否为系统相册应用
     */
    private fun isSystemGalleryApp(packageName: String): Boolean {
        val galleryPackages = setOf(
            "com.android.gallery3d",
            "com.google.android.apps.photos",
            "com.samsung.android.gallery",
            "com.sec.android.gallery3d",
            "com.miui.gallery",
            "com.oppo.gallery3d",
            "com.oppo.gallery",
            "com.vivo.gallery",
            "com.coloros.gallery3d",
            "com.huawei.photos",
            " com.huawei.gallery",
            "com.oneplus.gallery",
            "com.sonyericsson.album",
            "com.htc.album",
            "com.asus.gallery",
            "com.lge.gallery",
            "com.meizu.media.gallery",
            "com.lenovo.scg",
            "com.zte.gallery"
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
                        val originalModified = if (targetFile.exists()) targetFile.lastModified() else 0L
                        val tempFile = java.io.File(targetPath + ".tmp")
                        sourceFile.inputStream().use { input ->
                            tempFile.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                        if (originalModified > 0) {
                            tempFile.setLastModified(originalModified)
                        } else {
                            tempFile.setLastModified(System.currentTimeMillis())
                        }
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
                    notifyEdited()
                } else if (retryCount < 3) {
                    retryCount++
                    JL_Log.d(TAG, "doQueryAndReplaceLatestImage", "not found yet, retry after 800ms, retryCount=$retryCount")
                    Thread.sleep(800)
                    activity?.runOnUiThread {
                        doQueryAndReplaceLatestImage()
                    }
                } else {
                    JL_Log.d(TAG, "doQueryAndReplaceLatestImage", "max retries reached, treat as in-place edit")
                    retryCount = 0
                }
            } catch (e: Exception) {
                JL_Log.e(TAG, "doQueryAndReplaceLatestImage", "replace image error: ${e.message}")
                retryCount = 0
                notifyEdited()
            }
        }.start()
    }

    private fun queryLatestImage(): String? {
        val context = context ?: return null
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
                val path = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATA))
                val dateAdded = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED))
                JL_Log.d(TAG, "queryLatestImage", "found latest image: path=$path, dateAdded=$dateAdded, startTimeSec=$startTimeSec")
                return path
            }
        }
        return null
    }

    fun tryToEditFile(filePath: String) {
        val hasReadPermission = PermissionUtil.hasReadStoragePermission(requireContext())
        val hasWritePermission = PermissionUtil.hasWriteStoragePermission(requireContext())
        JL_Log.d(
            TAG, "tryToDownloadFile",
            "hasReadPermission : $hasReadPermission, hasWritePermission : $hasWritePermission"
        )
        //只认 Q 以下：API 30+ 的 WRITE_EXTERNAL_STORAGE 已被系统忽略，在这里强判会让
        //Android 10/11 每次编辑都弹权限框、申请又永远被拒，编辑入口彻底用不了
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            (!hasReadPermission || !hasWritePermission)
        ) {
            showPermissionTipsDialog(getString(R.string.edit_media_permission_tips))
            readStoragePermissionAllowWithPermissionCheck(filePath)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasMediaPermission = PermissionUtils.hasSelfPermissions(
                context,
                Manifest.permission.READ_MEDIA_IMAGES
            )
            JL_Log.d(TAG, "tryToDownloadFile", "hasMediaPermission : $hasMediaPermission")
            if (!hasMediaPermission) {
                showPermissionTipsDialog(getString(R.string.edit_media_permission_tips))
                readMediaPermissionAllowWithPermissionCheck(filePath)
                return
            }
        }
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
            val pm = requireContext().packageManager
            querySystemGalleryEditor(pm, intent)
            val hasActivity = intent.resolveActivity(pm) != null
            JL_Log.d(TAG, "goToEditFileActivity", "ACTION_EDIT intent resolveActivity=$hasActivity, package=${intent.`package`}")
            editingPath = filePath
            editStartTime = System.currentTimeMillis()
            editImageLauncher.launch(intent)
        } ?: JL_Log.w(TAG, "goToEditFileActivity", "uri is null, skip edit")
    }

    // endregion

    // region 权限处理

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

    // endregion
}
