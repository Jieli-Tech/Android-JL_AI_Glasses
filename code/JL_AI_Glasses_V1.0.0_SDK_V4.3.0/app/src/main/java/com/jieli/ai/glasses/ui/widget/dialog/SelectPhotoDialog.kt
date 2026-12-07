package com.jieli.ai.glasses.ui.widget.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.jieli.ai.glasses.databinding.DialogSelectPhotoBinding

/**
 * 选择照片弹窗：底部弹出，拍照 / 从手机相册选择 / 取消
 *
 * @ClassName:      SelectPhotoDialog
 * @Description:    选择头像来源弹窗
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/22
 */
class SelectPhotoDialog : DialogFragment() {
    private lateinit var binding: DialogSelectPhotoBinding
    private var onTakePhoto: (() -> Unit)? = null
    private var onSelectFromAlbum: (() -> Unit)? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        dialog?.requestWindowFeature(Window.FEATURE_NO_TITLE)
        binding = DialogSelectPhotoBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        isCancelable = false

        dialog?.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            val params = attributes
            params.width = WindowManager.LayoutParams.MATCH_PARENT
            params.height = WindowManager.LayoutParams.MATCH_PARENT
            attributes = params
        }

        binding.tvTakePhoto.setOnClickListener {
            onTakePhoto?.invoke()
            dismissAllowingStateLoss()
        }

        binding.tvSelectFromAlbum.setOnClickListener {
            onSelectFromAlbum?.invoke()
            dismissAllowingStateLoss()
        }

        binding.tvCancel.setOnClickListener {
            dismissAllowingStateLoss()
        }

        // 点击底部遮罩区域关闭
        binding.root.setOnClickListener {
            dismissAllowingStateLoss()
        }
    }

    companion object {
        private const val TAG = "SelectPhotoDialog"

        fun show(
            fragmentManager: FragmentManager,
            onTakePhoto: (() -> Unit)? = null,
            onSelectFromAlbum: (() -> Unit)? = null
        ) {
            if (fragmentManager.findFragmentByTag(TAG) == null) {
                SelectPhotoDialog().apply {
                    this.onTakePhoto = onTakePhoto
                    this.onSelectFromAlbum = onSelectFromAlbum
                }.show(fragmentManager, TAG)
            }
        }
    }
}
