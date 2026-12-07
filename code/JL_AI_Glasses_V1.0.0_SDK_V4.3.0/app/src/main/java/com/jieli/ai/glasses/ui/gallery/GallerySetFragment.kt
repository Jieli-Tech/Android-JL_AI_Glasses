package com.jieli.ai.glasses.ui.gallery

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.FragmentGallerySetBinding
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.util.MediaStoreUtil
import com.jieli.ai.glasses.util.PermissionUtil
import com.jieli.bluetooth.utils.JL_Log
import permissions.dispatcher.NeedsPermission
import permissions.dispatcher.OnPermissionDenied
import permissions.dispatcher.OnShowRationale
import permissions.dispatcher.PermissionRequest
import permissions.dispatcher.RuntimePermissions

/**
 *
 * @ClassName:      GallerySetFragment
 * @Description:     相册设置
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/20 11:03
 */
@RuntimePermissions
class GallerySetFragment : BaseFragment() {

    private lateinit var binding: FragmentGallerySetBinding

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentGallerySetBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initUI()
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

    private fun initUI() {
        binding.viewToolBar.tvTitle.text = getString(R.string.gallery_set)
        binding.viewToolBar.btnLeft.setOnClickListener { finish() }

        binding.sAutoSave.setCheckedNoEvent(ConfigKit.getInstance().isGalleryAutoSaveEnabled())
        binding.sAutoSave.setOnCheckedChangeListener { _, isChecked ->
            if (!isChecked) {
                //关掉不需要任何权限
                setAutoSaveEnabled(false)
                //正在跑的补录也停掉：手上那个文件写完就收，后面的不再拷
                MediaStoreUtil.stopSyncGalleryToAlbum()
                return@setOnCheckedChangeListener
            }
            if (hasAlbumWritePermission()) {
                enableAutoSave()
            } else {
                //结果由下面的 @NeedsPermission / @OnPermissionDenied 收
                writeStoragePermissionAllowWithPermissionCheck()
            }
        }
    }

    /**
     * 是否有「把内部文件写进系统相册」的权限
     *
     * Android 10(Q) 起写自己插入的 MediaStore 条目不需要任何运行时权限（App 就是那些条目的属主），
     * 只有 API 28 及以下才要 WRITE_EXTERNAL_STORAGE。**别用通用的 hasWriteStoragePermission 判**：
     * 那权限在 API 30+ 已被系统忽略，检查结果恒为 false，会把开关永远卡在「没权限」。
     */
    private fun hasAlbumWritePermission(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
                PermissionUtil.hasWriteStoragePermission(requireContext())

    /**
     * 打开自动保存：写配置 + 后台把已有的内部文件补录进相册
     *
     * 补录不挂在本页面上（用户可能马上退出去），由 [MediaStoreUtil] 自己的作用域跑。
     */
    private fun enableAutoSave() {
        setAutoSaveEnabled(true)
        MediaStoreUtil.syncGalleryToAlbum()
    }

    private fun setAutoSaveEnabled(enabled: Boolean) {
        ConfigKit.getInstance().setFunctionEnabled(ConfigKit.FUNC_GALLERY_AUTO_SAVE, enabled)
    }

    // region 相册写入权限

    @NeedsPermission(value = [Manifest.permission.WRITE_EXTERNAL_STORAGE])
    fun writeStoragePermissionAllow() {
        JL_Log.i(TAG, "writeStoragePermissionAllow", "granted")
        enableAutoSave()
    }

    @OnShowRationale(value = [Manifest.permission.WRITE_EXTERNAL_STORAGE])
    fun showRationaleFromStoragePermission(request: PermissionRequest) {
        request.proceed()
    }

    /**
     * 拒绝（含「不再询问」）就把开关退回 false
     *
     * 开着开关却写不进相册，只会让用户以为保存成功了。
     */
    @OnPermissionDenied(value = [Manifest.permission.WRITE_EXTERNAL_STORAGE])
    fun onDeniedFromStoragePermission() {
        JL_Log.w(TAG, "onDeniedFromStoragePermission", "storage permission denied")
        binding.sAutoSave.setCheckedNoEvent(false)
        showTips(
            getString(
                R.string.tips_permission_denied,
                getString(R.string.read_write_storage_permission)
            )
        )
    }
}
