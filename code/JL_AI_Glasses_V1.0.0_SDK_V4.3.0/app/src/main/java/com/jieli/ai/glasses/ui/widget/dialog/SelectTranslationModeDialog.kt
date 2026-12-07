package com.jieli.ai.glasses.ui.widget.dialog

import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.DialogSelectTranslationModeBinding
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.constant.Constants

/**
 * SelectTranslationModeDialog
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/10 16:44
 * note: 选择翻译模式对话框
 */
class SelectTranslationModeDialog private constructor(builder: Builder) : CommonDialog(builder) {

    private lateinit var binding: DialogSelectTranslationModeBinding


    override fun createView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        DialogSelectTranslationModeBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initUI()
    }

    private fun initUI() {
        if (builder !is Builder) return
        binding.viewFaceToFaceTranslation.root.setBackgroundResource(R.drawable.bg_c8_gray_shape)
        binding.viewSimultaneousInterpretation.root.setBackgroundResource(R.drawable.bg_c8_gray_shape)

        binding.btnClose.setOnClickListener {
            dismissAllowingStateLoss()
        }

        ViewUtil.updateSettingsText(
            binding.viewFaceToFaceTranslation, getString(R.string.face_to_face_translation),
            getString(R.string.face_to_face_translation_desc), null,
            R.drawable.ic_face_to_face_translation_orange, true
        ) { _ ->
            builder.callback.invoke(
                TranslationMode(
                    TranslationMode.MODE_FACE_TO_FACE_TRANSLATION,
                    Constants.AUDIO_TYPE_OPUS
                )
            )
            dismissAllowingStateLoss()
        }

        ViewUtil.updateSettingsText(
            binding.viewSimultaneousInterpretation, getString(R.string.simultaneous_interpreting),
            getString(R.string.simultaneous_interpreting_desc), null,
            R.drawable.ic_simultaneous_translation_blue, true
        ) { _ ->
            builder.callback.invoke(
                TranslationMode(
                    TranslationMode.MODE_RECORDING_TRANSLATION,
                    Constants.AUDIO_TYPE_OPUS
                ).setRecordingStrategy(TranslationMode.STRATEGY_CUSTOM_RECORDING)
            )
            dismissAllowingStateLoss()
        }
    }


    class Builder(val callback: (translationMode: TranslationMode) -> Unit) :
        CommonDialog.Builder() {

        init {
            widthRate = 1.0f
            gravity = Gravity.BOTTOM
            cancelable = false
        }

        override fun build(): SelectTranslationModeDialog = SelectTranslationModeDialog(this)

    }
}