package com.jieli.ai.glasses.ui.function.translation.language

import android.bluetooth.BluetoothDevice
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.os.bundleOf
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.databinding.FragmentSelectLanguageBinding
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.base.DeviceCtrlFragment
import com.jieli.ai.glasses.ui.function.translation.TranslateViewModel
import com.jieli.ai.glasses.ui.function.translation.face_to_face.FaceToFaceTranslationFragment
import com.jieli.ai.glasses.ui.function.translation.record.RecordTranslationFragment
import com.jieli.bluetooth.bean.translation.TranslationMode

/**
 * SelectLanguageFragment
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 语言选择界面
 */
class SelectLanguageFragment : DeviceCtrlFragment() {

    private lateinit var binding: FragmentSelectLanguageBinding
    private lateinit var viewModel: BluetoothViewModel
    private lateinit var viewHolder: SelectLanguageViewHolder


    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentSelectLanguageBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    @Suppress("DEPRECATION")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val device = arguments?.getParcelable<BluetoothDevice>(Constants.KEY_BLUETOOTH_DEVICE)
        val translationMode =
            arguments?.getParcelable<TranslationMode>(Constants.KEY_TRANSLATION_MODE)
        if (device == null || translationMode == null) {
            finish()
            return
        }
        targetDevice = device
        viewModel = ViewModelProvider(this)[BluetoothViewModel::class]
        initUI(translationMode)
        addObservers()
    }

    override fun getBluetoothViewModel(): BluetoothViewModel = viewModel

    override fun addObservers() {
        super.addObservers()
    }

    private fun initUI(translationMode: TranslationMode) {
        binding.viewTopBar.tvTitle.text = getString(R.string.select_language)
        binding.viewTopBar.btnLeft.setOnClickListener { finish() }

        viewHolder = SelectLanguageViewHolder(
            requireContext(), binding.viewSelectLanguage,
            translationMode
        ) {
            goToTranslationFragment(
                viewHolder.translationMode,
                viewHolder.srcLanguageCode,
                viewHolder.destLanguageCode
            )
        }
    }


    private fun goToTranslationFragment(
        mode: TranslationMode,
        srcLanguageCode: String,
        destLanguageCode: String
    ) {
        val translationMode = mode.mode
        val targetFragment = when (translationMode) {
            TranslationMode.MODE_FACE_TO_FACE_TRANSLATION -> FaceToFaceTranslationFragment::class.java.canonicalName
                ?: ""

            TranslationMode.MODE_RECORDING_TRANSLATION -> RecordTranslationFragment::class.java.canonicalName
                ?: ""

            else -> ""
        }
        if (targetFragment.isEmpty()) return
        val bundle = bundleOf(
            Constants.KEY_BLUETOOTH_DEVICE to targetDevice,
            Constants.KEY_TRANSLATION_MODE to mode,
            Constants.KEY_SRC_LANGUAGE_CODE to srcLanguageCode,
            Constants.KEY_DEST_LANGUAGE_CODE to destLanguageCode
        )
        CommonActivity.startActivity(requireContext(), targetFragment, bundle)
        finish()
    }
}
