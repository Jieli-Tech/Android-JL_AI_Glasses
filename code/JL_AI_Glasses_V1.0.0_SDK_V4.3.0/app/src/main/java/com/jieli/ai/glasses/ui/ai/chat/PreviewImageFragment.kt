package com.jieli.ai.glasses.ui.ai.chat

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.WindowCompat
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.databinding.FragmentPreviewImageBinding
import com.jieli.ai.glasses.ui.base.BaseFragment
import java.io.File


/**
 * PreviewImageFragment
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 查看大图界面 (AI对话记录里「拍照识图」的图片)
 * @since 2026/9/20
 */
class PreviewImageFragment : BaseFragment() {

    private lateinit var binding: FragmentPreviewImageBinding

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentPreviewImageBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val imagePath = arguments?.getString(Constants.KEY_IMAGE_PATH)
        if (imagePath.isNullOrEmpty()) {
            finish()
            return
        }
        initUI(imagePath)
    }

    private fun initUI(imagePath: String) {
        // 本页是黑底全屏页, 状态栏图标必须用浅色: 宿主统一设的是深色图标, 在黑底上看不见
        activity?.window?.let {
            WindowCompat.getInsetsController(it, it.decorView).isAppearanceLightStatusBars = false
        }
        binding.btnBack.setOnClickListener { finish() }
        val file = File(imagePath)
        if (!file.isFile) {
            showError(getString(R.string.file_not_found))
            finish()
            return
        }
        binding.tvTitle.text = file.name
        Glide.with(this)
            .load(file)
            .diskCacheStrategy(DiskCacheStrategy.NONE)
            .into(binding.ivImage)
    }

}
