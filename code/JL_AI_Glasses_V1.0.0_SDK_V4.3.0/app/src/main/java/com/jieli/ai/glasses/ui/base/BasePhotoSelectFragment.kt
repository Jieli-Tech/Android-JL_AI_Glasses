package com.jieli.ai.glasses.ui.base

import android.Manifest
import android.net.Uri
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.ui.widget.dialog.SelectPhotoDialog
import com.jieli.bluetooth.utils.JL_Log
import permissions.dispatcher.NeedsPermission
import permissions.dispatcher.OnNeverAskAgain
import permissions.dispatcher.OnPermissionDenied
import permissions.dispatcher.OnShowRationale
import permissions.dispatcher.RuntimePermissions
import java.io.File

/**
 * 照片选择基类
 *
 * 复用「拍照 / 从相册选择」的完整链路：来源弹窗、运行时权限申请、临时文件与 FileProvider。
 * 子类只需实现 [onPhotoSelected] 拿到图片 Uri，自行决定裁剪或直接展示。
 *
 * @ClassName:      BasePhotoSelectFragment
 * @Description:     照片选择（拍照 / 相册）能力基类
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/10/10
 */
@RuntimePermissions
abstract class BasePhotoSelectFragment : BaseFragment() {
    companion object {
        /** 拍照临时文件目录名（位于应用外部私有目录下） */
        private const val PHOTO_DIR_NAME = "photo"
    }

    /** 拍照输出的临时文件 Uri */
    private var photoUri: Uri? = null

    /** 拍照合约：拍照成功后将 Uri 回调给子类 */
    private val takePhotoLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = photoUri
        if (success && uri != null) {
            onPhotoSelected(uri)
        } else {
            JL_Log.w(TAG, "takePhoto", "camera capture failed")
        }
    }

    /** 相册选择合约：选中后将 Uri 回调给子类 */
    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onPhotoSelected(uri)
        } else {
            JL_Log.w(TAG, "pickImage", "no image selected")
        }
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

    /**
     * 照片选择结果，拍照与相册选择共用
     *
     * @param uri 图片 Uri
     */
    protected abstract fun onPhotoSelected(uri: Uri)

    /**
     * 弹出照片来源选择弹窗（拍照 / 从相册选择）
     */
    protected fun openImagePicker() {
        SelectPhotoDialog.show(
            childFragmentManager,
            onTakePhoto = {
                takePhotoWithPermissionCheckWithPermissionCheck()
            },
            onSelectFromAlbum = {
                pickImage()
            }
        )
    }

    // ==================== 拍照权限处理 ====================

    @NeedsPermission(value = [Manifest.permission.CAMERA])
    fun takePhotoWithPermissionCheck() {
        takePhoto()
    }

    @OnShowRationale(value = [Manifest.permission.CAMERA])
    fun onTakePhotoShowRationale() {
        showPermissionTipsDialog(getString(R.string.camera_permission_rationale))
    }

    @OnPermissionDenied(value = [Manifest.permission.CAMERA])
    fun onTakePhotoPermissionDenied() {
        showTips(getString(R.string.camera_permission_denied))
    }

    @OnNeverAskAgain(value = [Manifest.permission.CAMERA])
    fun onTakePhotoNeverAskAgain() {
        showPermissionTipsDialog(getString(R.string.camera_permission_never_ask))
        goToAppDetailsSettings()
    }

    // ==================== 相册选择 ====================

    /**
     * 从相册选择
     *
     * 走系统的 Photo Picker / 文件选择器（API 33 以下是 ACTION_OPEN_DOCUMENT 回退），
     * 返回的 Uri 自带临时读授权，**不需要** READ_EXTERNAL_STORAGE。之前先申请该权限，
     * 用户一旦拒绝反而把选图入口挡死了。
     */
    private fun pickImage() {
        pickImageLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    /**
     * 拍照
     */
    private fun takePhoto() {
        //外部存储未就绪时 getExternalFilesDir() 返回 null，此时退回 cacheDir，
        //否则直接用会退化成相对路径，FileProvider.getUriForFile 会因找不到匹配的 root 抛异常。
        //（provider_paths 只声明了 external-path 与 cache-path）
        val dir = requireContext().getExternalFilesDir(PHOTO_DIR_NAME)
            ?: File(requireContext().cacheDir, PHOTO_DIR_NAME)
        dir.mkdirs()
        val file = File(dir, "photo_${System.currentTimeMillis()}.jpg")
        photoUri = FileProvider.getUriForFile(
            requireContext(),
            "${requireContext().packageName}.provider",
            file
        )
        takePhotoLauncher.launch(photoUri)
    }
}
