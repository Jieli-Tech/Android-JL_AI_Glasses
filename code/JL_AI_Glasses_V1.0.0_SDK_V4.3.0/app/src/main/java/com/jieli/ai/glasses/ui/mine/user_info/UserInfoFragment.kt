package com.jieli.ai.glasses.ui.mine.user_info

import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.util.Base64
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.bumptech.glide.signature.ObjectKey
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.databinding.FragmentUserInfoBinding
import com.jieli.ai.glasses.ui.CustomUCropActivity
import com.jieli.ai.glasses.ui.base.BasePhotoSelectFragment
import com.jieli.ai.glasses.ui.dialog.GenderSelectDialog
import com.jieli.ai.glasses.ui.widget.dialog.InputTextDialog
import com.jieli.bluetooth.utils.JL_Log
import com.yalantis.ucrop.UCrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 用户信息资料编辑界面
 *
 * @ClassName:      UserInfoFragment
 * @Description:     编辑用户头像、用户名、性别、生日
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/20 17:11
 */
class UserInfoFragment : BasePhotoSelectFragment() {

    private lateinit var binding: FragmentUserInfoBinding
    private lateinit var viewModel: UserInfoViewModel

    /**
     * 接收 UCrop 裁剪结果
     */
    private val cropLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val resultUri = UCrop.getOutput(result.data!!)
            resultUri?.let { uri ->
                //照片转换成base64
                uriToBase64WithGlide(uri) { base64Image ->
                    base64Image?.let {
                        viewModel.updateAvatar(base64Image)
                    }
                }
            }
        } else if (result.resultCode == UCrop.RESULT_ERROR) {
            val cropError = UCrop.getError(result.data!!)
            JL_Log.e(TAG, "cropLauncher", "UCrop error: $cropError")
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentUserInfoBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[UserInfoViewModel::class]
        initUI()
        addObserve()
        viewModel.loadUserInfo()
    }

    /**
     * 照片选择结果，跳转到裁剪界面
     */
    override fun onPhotoSelected(uri: Uri) {
        launchUCrop(uri)
    }

    private fun addObserve() {
        viewModel.userInfoStateMLD.observe(viewLifecycleOwner) { state ->
            //正在同步用户信息
            when (state?.state) {
                StateResult.STATE_WORKING -> {
                    showLoading()
                }

                StateResult.STATE_STOP -> {
                    dismissLoading()
                    if (state.code == 0 && state.data != null) {
                        // 更新成功
                    } else {
                        // 获取失败，显示提示
                        val msg = state.message ?: getString(R.string.sms_code_error)
                        showTips(msg)
                    }
                }
            }
        }
        viewModel.usernameMLD.observe(viewLifecycleOwner) { username ->
            binding.tvUserNameValue.text = username
        }
        viewModel.avatarMLD.observe(viewLifecycleOwner) { avatarBase64 ->
            val base64Image = if (avatarBase64.startsWith("data:image")) {
                avatarBase64  // 已有前缀
            } else {
                "data:image/jpeg;base64,$avatarBase64"  // 添加前缀
            }
            Glide.with(this)
                .load(base64Image)
                .placeholder(R.drawable.ic_avatar_deafult)
                .error(R.drawable.ic_avatar_deafult)
                .circleCrop()
                .into(binding.ivAvatar)
        }
        viewModel.genderMLD.observe(viewLifecycleOwner) { gender ->
            binding.tvGenderValue.text =
                if (gender == 1) getString(R.string.male) else getString(R.string.female)
        }
//        viewModel.birthdayMLD.observe(viewLifecycleOwner) { birthday ->
//            binding.tvBirthdayValue.text = birthday
//        }
    }

    private fun initUI() {
        binding.btnBack.setOnClickListener {
            finish()
        }
        binding.clAvatar.setOnClickListener {
            if (!viewModel.checkLoginState()) {
                showTips(getString(R.string.please_login))
                return@setOnClickListener
            }
            openImagePicker()
        }

        binding.clUserName.setOnClickListener {
            if (!viewModel.checkLoginState()) {
                showTips(getString(R.string.please_login))
                return@setOnClickListener
            }
            //  修改用户名
            InputTextDialog.show(
                fragmentManager = childFragmentManager,
                title = getString(R.string.user_name),
                hint = getString(R.string.user_name_hint),     // placeholder
                prefillText = viewModel.usernameMLD.value ?: "", // 预填值
                maxLength = 20,
                onConfirm = { _, newText ->
                    viewModel.updateUsername(newText)
                }
            )

        }

        binding.clGender.setOnClickListener {
            if (!viewModel.checkLoginState()) {
                showTips(getString(R.string.please_login))
                return@setOnClickListener
            }
            // 选择性别
            GenderSelectDialog.show(
                childFragmentManager,
                preSelected = viewModel.genderMLD.value ?: -1,
                onConfirm = { gender ->
                    viewModel.updateGender(gender)
                }
            )
        }

        binding.clBirthday.setOnClickListener {
        }
    }

    /**
     * 启动 UCrop 裁剪
     */
    private fun launchUCrop(sourceUri: Uri) {
        val destUri = Uri.fromFile(createCropDestFile())
        val uCrop = UCrop.of(sourceUri, destUri)
            .withAspectRatio(1f, 1f)
            .withMaxResultSize(512, 512)
            .withOptions(UCrop.Options().apply {
                // 圆形裁剪遮罩
                setCircleDimmedLayer(true)
                // 隐藏底部控件 - 包含旋转、缩放按钮及比例选择等）
//                setHideBottomControls(true)
                // 隐藏方形裁剪框，只显示圆形
                setShowCropFrame(false)
                setShowCropGrid(false)
                // 工具栏：黑色背景，白色图标，无标题
                setToolbarColor(
                    androidx.core.content.ContextCompat.getColor(
                        requireContext(),
                        android.R.color.black
                    )
                )
                setStatusBarColor(
                    androidx.core.content.ContextCompat.getColor(
                        requireContext(),
                        android.R.color.black
                    )
                )
                setToolbarWidgetColor(
                    androidx.core.content.ContextCompat.getColor(
                        requireContext(),
                        android.R.color.white
                    )
                )
                setToolbarTitle("")
                // 底部控件：白色
                setActiveControlsWidgetColor(
                    androidx.core.content.ContextCompat.getColor(
                        requireContext(),
                        android.R.color.white
                    )
                )
                // 整体背景黑色
                setRootViewBackgroundColor(
                    androidx.core.content.ContextCompat.getColor(
                        requireContext(),
                        android.R.color.black
                    )
                )
                // 遮罩层颜色
                setDimmedLayerColor(0xCC000000.toInt())
                // 自由缩放拖拽
                setFreeStyleCropEnabled(false)
            })
        val intent = uCrop.getIntent(requireContext())
        intent.setClass(requireContext(), CustomUCropActivity::class.java)
        cropLauncher.launch(intent)
//        cropLauncher.launch(uCrop.getIntent(requireContext()))
    }

    /**
     * 创建裁剪输出目标文件：唯一固定路径，每次裁剪覆盖前一次结果
     */
    private fun createCropDestFile(): File {
        val dir = requireContext().getExternalFilesDir(Environment.DIRECTORY_PICTURES)
            ?: requireContext().filesDir
        // 固定文件名，复用避免产生大量临时文件
        return File(dir, "avatar_cropped.png")
    }

    /**
     * 使用 Glide 将 Uri 转换为 Base64（IO 线程执行，结果通过回调返回）
     */
    private fun uriToBase64WithGlide(uri: Uri, onResult: (String?) -> Unit) {
        lifecycleScope.launch(Dispatchers.Main) {
            val base64 = withContext(Dispatchers.IO) {
                try {
                    val bitmap = Glide.with(this@UserInfoFragment)
                        .asBitmap()
                        .load(uri)
                        .signature(ObjectKey(System.currentTimeMillis())) // 每次不同，强制重新加载
                        .submit(256, 256)
                        .get()

                    val outputStream = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 70, outputStream)
                    val bytes = outputStream.toByteArray()
                    val result =
                        "data:image/jpeg;base64,${Base64.encodeToString(bytes, Base64.DEFAULT)}"

                    bitmap.recycle()
                    outputStream.close()
                    result
                } catch (e: Exception) {
                    JL_Log.e(TAG, "图片转Base64失败: ${e.message}")
                    null
                }
            }
            onResult(base64)
        }
    }
}
