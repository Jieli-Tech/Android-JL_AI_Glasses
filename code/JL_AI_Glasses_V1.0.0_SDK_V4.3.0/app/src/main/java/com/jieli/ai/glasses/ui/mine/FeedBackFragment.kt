package com.jieli.ai.glasses.ui.mine

import android.bluetooth.BluetoothDevice
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.FragmentFeedbackBinding
import com.jieli.ai.glasses.ui.base.BasePhotoSelectFragment
import com.jieli.ai.glasses.ui.widget.dialog.CategorySelectDialog
import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice
import com.jieli.bluetooth.impl.rcsp.RCSPController

/**
 *
 * @ClassName:      FeedBackFragment
 * @Description:     意见反馈
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/23 14:41
 */
class FeedBackFragment : BasePhotoSelectFragment() {
    companion object {
        fun newInstance() = FeedBackFragment()
        private const val MAX_IMAGE_COUNT = 3
        private const val MAX_TEXT_LENGTH = 200
    }

    private lateinit var binding: FragmentFeedbackBinding

    /** 已选择的图片 URI 列表，最多 3 张 */
    private val selectedImages = mutableListOf<Uri>()

    /** 当前选中的问题分类 */
    private var selectedCategory: String? = null

    private val rcspController = RCSPController.getInstance()!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentFeedbackBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.btnBack.setOnClickListener { finish() }
        initUI()
    }

    fun getHistoryList(): List<HistoryBluetoothDevice> =
        rcspController.historyBluetoothDeviceList ?: emptyList()

    fun getUsingDevice(): BluetoothDevice? = rcspController.usingDevice

    fun getCurrentHistory(): HistoryBluetoothDevice? {
        return getUsingDevice()?.let {
            rcspController.findHistoryBluetoothDevice(it.address)
        } ?: run {
            getHistoryList().let { list ->
                if (list.isEmpty()) {
                    null
                } else {
                    list.first()
                }
            }
        }
    }

    /**
     * 照片选择结果，直接显示在图片控件上
     */
    override fun onPhotoSelected(uri: Uri) {
        addImage(uri)
    }

    private fun initUI() {
        val device = getCurrentHistory()
        binding.tvDeviceValue.text = device?.name ?: getString(R.string.app_name)
        binding.tvCharCount.text = getString(R.string.character_count_format, 0)
        val categories = resources.getStringArray(R.array.feedback_categories)
        val items = categories.toList()
        selectedCategory = items.firstOrNull()
        // 问题分类点击
        binding.clProblemCategory.setOnClickListener {
            showCategorySelector()
        }

        // 文字输入监听，更新字数统计
        binding.etDescription.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val length = s?.length ?: 0
                binding.tvCharCount.text = getString(R.string.character_count_format, length)
                if (length >= MAX_TEXT_LENGTH) {
                    showTips(getString(R.string.feedback_text_limit))
                }
            }
        })

        // 添加图片按钮
        binding.flAddImage.setOnClickListener {
            if (selectedImages.size >= MAX_IMAGE_COUNT) {
                showTips(getString(R.string.feedback_image_limit))
                return@setOnClickListener
            }
            openImagePicker()
        }

        // 图片1关闭按钮
        binding.ivClose1.setOnClickListener { removeImage(0) }
        // 图片2关闭按钮
        binding.ivClose2.setOnClickListener { removeImage(1) }
        // 图片3关闭按钮
        binding.ivClose3.setOnClickListener { removeImage(2) }

        // 提交按钮
        binding.btnSubmit.setOnClickListener {
            submitFeedback()
        }
    }

    /**
     * 添加图片到列表
     */
    private fun addImage(uri: Uri) {
        if (selectedImages.size >= MAX_IMAGE_COUNT) return
        selectedImages.add(uri)
        refreshImageViews()
    }

    /**
     * 移除指定位置的图片
     */
    private fun removeImage(index: Int) {
        if (index < 0 || index >= selectedImages.size) return
        selectedImages.removeAt(index)
        refreshImageViews()
    }

    /**
     * 刷新图片显示区域
     */
    private fun refreshImageViews() {
        val imageViews = listOf(
            Triple(binding.flImage1, binding.ivImage1, binding.ivClose1),
            Triple(binding.flImage2, binding.ivImage2, binding.ivClose2),
            Triple(binding.flImage3, binding.ivImage3, binding.ivClose3)
        )

        for (i in imageViews.indices) {
            val (container, imageView, closeBtn) = imageViews[i]
            if (i < selectedImages.size) {
                container.visibility = View.VISIBLE
                imageView.setImageURI(selectedImages[i])
                closeBtn.visibility = View.VISIBLE
            } else {
                container.visibility = View.GONE
            }
        }
    }

    /**
     * 显示问题分类选择弹窗
     */
    private fun showCategorySelector() {
        val categories = resources.getStringArray(R.array.feedback_categories)
        val items = categories.toList()
        // 打开弹窗时，默认选中第一项（与主页面"眼镜系统/蓝牙连接"对应）
        CategorySelectDialog.show(
            childFragmentManager,
            items,
            selectedCategory ?: items.firstOrNull()
        ) { category ->
            selectedCategory = category
            binding.tvProblemCategoryValue.text = category
        }
    }

    /**
     * 提交反馈
     */
    private fun submitFeedback() {
        val description = binding.etDescription.text?.toString()?.trim() ?: ""
        if (description.isEmpty()) {
            showTips(getString(R.string.feedback_desc_required))
            return
        }
        if (selectedCategory.isNullOrEmpty()) {
            showTips(getString(R.string.feedback_category_required))
            return
        }

        // TODO: 调用接口提交反馈
        showTips(getString(R.string.feedback_submit_success))
        finish()
    }
}
