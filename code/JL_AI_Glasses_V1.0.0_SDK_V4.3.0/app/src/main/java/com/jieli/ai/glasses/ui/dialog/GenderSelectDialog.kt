package com.jieli.ai.glasses.ui.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.jieli.ai.glasses.databinding.DialogGenderSelectBinding
import com.jieli.ai.glasses.R

/**
 * 性别选择弹窗：底部弹出，可选男/女，选中高亮
 *
 * @ClassName:      GenderSelectDialog
 * @Description:     性别选择弹窗
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/23 11:25
 */
class GenderSelectDialog : DialogFragment() {
    private lateinit var binding: DialogGenderSelectBinding
    private var preSelected: Int = -1   // -1 无选中, 0 女, 1 男
    private var selectedGender: Int = -1
    private var onConfirm: ((Int) -> Unit)? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        dialog?.requestWindowFeature(Window.FEATURE_NO_TITLE)
        binding = DialogGenderSelectBinding.inflate(inflater, container, false)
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

        // 预选性别
        selectedGender = preSelected
        updateSelection()

        binding.ivClose.setOnClickListener {
            dismissAllowingStateLoss()
        }

        binding.clFemale.setOnClickListener {
            selectedGender = 0
            updateSelection()
        }

        binding.clMale.setOnClickListener {
            selectedGender = 1
            updateSelection()
        }

        binding.btnConfirm.setOnClickListener {
            onConfirm?.invoke(selectedGender)
            dismissAllowingStateLoss()
        }

        // 点击底部遮罩关闭
        binding.root.setOnClickListener {
            dismissAllowingStateLoss()
        }
    }

    /**
     * 刷新选中状态 UI
     */
    private fun updateSelection() {
        // 女
        val femaleSelected = selectedGender == 0
        binding.vFemaleSelected.visibility = if (femaleSelected) View.VISIBLE else View.GONE
        binding.tvFemaleLabel.setTextColor(
            if (femaleSelected) 0xFF3D9AFF.toInt() else 0xE6000000.toInt()
        )

        // 男
        val maleSelected = selectedGender == 1
        binding.vMaleSelected.visibility = if (maleSelected) View.VISIBLE else View.GONE
        binding.tvMaleLabel.setTextColor(
            if (maleSelected) 0xFF3D9AFF.toInt() else 0xE6000000.toInt()
        )
    }

    companion object {
        private const val TAG = "GenderSelectDialog"

        /** gender: 0 女, 1 男, 其他 无预选 */
        fun show(
            fragmentManager: FragmentManager,
            preSelected: Int = -1,
            onConfirm: ((Int) -> Unit)? = null
        ) {
            if (fragmentManager.findFragmentByTag(TAG) == null) {
                GenderSelectDialog().apply {
                    this.preSelected = preSelected
                    this.onConfirm = onConfirm
                }.show(fragmentManager, TAG)
            }
        }
    }
}
