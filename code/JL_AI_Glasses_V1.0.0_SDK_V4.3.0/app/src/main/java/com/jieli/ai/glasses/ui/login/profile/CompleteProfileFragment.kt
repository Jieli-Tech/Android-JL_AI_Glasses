package com.jieli.ai.glasses.ui.login.profile

import android.app.DatePickerDialog
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.databinding.FragmentCompleteProfileBinding
import com.jieli.ai.glasses.tool.http.UserConfigKit
import com.jieli.ai.glasses.ui.MainActivity
import com.jieli.ai.glasses.ui.base.BaseFragment
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * 完善资料页面
 * 注册成功后引导用户完善用户名、性别、生日信息
 *
 * @ClassName:      CompleteProfileFragment
 * @Description:     完善资料页面
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/23
 */
class CompleteProfileFragment : BaseFragment() {

    companion object {
        fun newInstance() = CompleteProfileFragment()
    }

    private lateinit var binding: FragmentCompleteProfileBinding
    private lateinit var viewModel: CompleteProfileViewModel

    /** 当前选中的性别: -1=未选择, 0=女, 1=男 */
    private var selectedGender: Int = -1

    /** 当前选中的生日 */
    private var selectedBirthday: String = ""

    /** 日期格式化 */
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

    /** 日期选择器最大日期（今天） */
    private val maxDate: Long
        get() = System.currentTimeMillis()

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentCompleteProfileBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[CompleteProfileViewModel::class.java]
        initUI()
        addObserver()
//        loadExistingData()
    }

    private fun initUI() {
        // 跳过按钮
        binding.tvSkip.setOnClickListener {
            goToMainActivity()
        }

        // 性别选择 - 男
        binding.btnGenderMale.setOnClickListener {
            selectedGender = 1
            updateGenderUI()
        }

        // 性别选择 - 女
        binding.btnGenderFemale.setOnClickListener {
            selectedGender = 0
            updateGenderUI()
        }

        // 生日选择
        binding.clBirthday.setOnClickListener {
            showDatePicker()
        }

        // 完成按钮
        binding.btnComplete.setOnClickListener {
            submitProfile()
        }
        selectedGender = 1
        updateGenderUI()
    }

    private fun addObserver() {
        viewModel.submitStateMLD.observe(viewLifecycleOwner) { state ->
            when (state?.state) {
                StateResult.STATE_WORKING -> {
                    showLoading()
                }

                StateResult.STATE_STOP -> {
                    dismissLoading()
                    if (state.code == 0) {
                        goToMainActivity()
                    } else {
                        showTips(state.message ?: getString(R.string.login_fail))
                    }
                }
            }
        }
    }

    /**
     * 加载已有的用户数据作为默认值
     */
    private fun loadExistingData() {
        val userConfigKit = UserConfigKit.getInstance()
        val username = userConfigKit.getUserName()
        if (username.isNotEmpty()) {
            binding.etUsername.setText(username)
        }

        val gender = userConfigKit.getGender()
        if (gender.isNotEmpty()) {
            selectedGender = gender.toIntOrNull() ?: -1
        }

        val birthday = userConfigKit.getBirthday()
        if (birthday.isNotEmpty() && birthday != "1970-01-01") {
            selectedBirthday = birthday
        }

        updateGenderUI()
        updateBirthdayUI()
    }

    /**
     * 更新性别选择 UI
     */
    private fun updateGenderUI() {
        val blueColor = ContextCompat.getColor(requireContext(), R.color.blue_3D9AFF)
        val grayColor = ContextCompat.getColor(requireContext(), R.color.gray_99000000)

        // 男
        if (selectedGender == 1) {
            binding.btnGenderMale.background =
                ContextCompat.getDrawable(requireContext(), R.drawable.bg_c8_blue_shape)
            binding.ivMaleIcon.setImageResource(R.drawable.ic_boy_white)
            binding.tvMaleLabel.setTextColor(
                ContextCompat.getColor(
                    requireContext(),
                    R.color.white
                )
            )
        } else {
            binding.btnGenderMale.background =
                ContextCompat.getDrawable(requireContext(), R.drawable.bg_c8_gray_f5f6fb_shape)
            binding.ivMaleIcon.setImageResource(R.drawable.ic_boy_gray)
            binding.tvMaleLabel.setTextColor(grayColor)
        }

        // 女
        if (selectedGender == 0) {
            binding.btnGenderFemale.background =
                ContextCompat.getDrawable(requireContext(), R.drawable.bg_c8_blue_shape)
            binding.ivFemaleIcon.setImageResource(R.drawable.ic_girl_white)
            binding.tvFemaleLabel.setTextColor(
                ContextCompat.getColor(requireContext(), R.color.white)
            )
        } else {
            binding.btnGenderFemale.background =
                ContextCompat.getDrawable(requireContext(), R.drawable.bg_c8_gray_f5f6fb_shape)
            binding.ivFemaleIcon.setImageResource(R.drawable.ic_girl_gray)
            binding.tvFemaleLabel.setTextColor(grayColor)
        }
    }

    /**
     * 更新生日显示 UI
     */
    private fun updateBirthdayUI() {
        if (selectedBirthday.isNotEmpty()) {
            binding.tvBirthdayValue.text = selectedBirthday
            binding.tvBirthdayValue.setTextColor(
                ContextCompat.getColor(requireContext(), R.color.text_color)
            )
        } else {
            binding.tvBirthdayValue.text = getString(R.string.birthday_date_format)
            binding.tvBirthdayValue.setTextColor(
                ContextCompat.getColor(requireContext(), R.color.gray_99000000)
            )
        }
    }

    /**
     * 显示日期选择器
     */
    private fun showDatePicker() {
        val calendar = Calendar.getInstance()

        // 如果有已选日期，则默认选中该日期
        if (selectedBirthday.isNotEmpty()) {
            try {
                val date = dateFormat.parse(selectedBirthday)
                if (date != null) {
                    calendar.time = date
                }
            } catch (_: Exception) {
                // 解析失败则使用默认日期 2000-01-01
                calendar.set(2000, Calendar.JANUARY, 1)
            }
        } else {
            // 默认选中 2000-01-01
            calendar.set(2000, Calendar.JANUARY, 1)
        }

        val year = calendar.get(Calendar.YEAR)
        val month = calendar.get(Calendar.MONTH)
        val day = calendar.get(Calendar.DAY_OF_MONTH)

        DatePickerDialog(
            requireContext(),
            { _, selectedYear, selectedMonth, selectedDay ->
                calendar.set(selectedYear, selectedMonth, selectedDay)
                selectedBirthday = dateFormat.format(calendar.time)
                updateBirthdayUI()
            },
            year, month, day
        ).apply {
            // 设置最大日期为今天
            datePicker.maxDate = maxDate
        }.show()
    }

    /**
     * 提交用户资料
     */
    private fun submitProfile() {
        val username = binding.etUsername.text.toString().trim()
        if (username.isEmpty()) {
            showTips(getString(R.string.user_name_hint))
            return
        }

        // 如果未选择生日，使用默认值
        if (selectedBirthday.isEmpty()) {
            selectedBirthday = "1970-01-01"
        }

        viewModel.submitProfile(username, selectedGender)
    }

    /**
     * 跳转到主页
     */
    private fun goToMainActivity() {
        finish(200) {
            startActivity(Intent(requireContext(), MainActivity::class.java))
        }
    }
}
