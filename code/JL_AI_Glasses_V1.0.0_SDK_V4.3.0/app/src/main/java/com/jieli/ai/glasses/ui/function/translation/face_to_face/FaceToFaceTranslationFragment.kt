package com.jieli.ai.glasses.ui.function.translation.face_to_face

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.os.bundleOf
import androidx.lifecycle.Observer
import androidx.recyclerview.widget.LinearLayoutManager
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.ai.glasses.databinding.FragmentFaceToFaceTranslationBinding
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.language.Language
import com.jieli.ai.glasses.ui.base.BaseActivity
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.function.translation.TranslateViewModel
import com.jieli.ai.glasses.ui.function.translation.basic.BasicTranslationFragment
import com.jieli.ai.glasses.ui.widget.dialog.TipsDialog
import com.jieli.ai.glasses.ui.widget.visualizer.LongPressRecordView
import com.jieli.ai.glasses.util.TranslateUtil
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.ai.glasses.util.gone
import com.jieli.ai.glasses.util.show
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.utils.JL_Log

/**
 * FaceToFaceTranslationFragment
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 面对面翻译界面
 */
class FaceToFaceTranslationFragment : BasicTranslationFragment() {

    private lateinit var binding: FragmentFaceToFaceTranslationBinding
    private lateinit var recordView: LongPressRecordView
    private lateinit var recordAdapter: TranslationRecordAdapter

    /** 翻译记录观察者 */
    private val translationRecordObserver = Observer<OpResult<TranslationRecord>?> { result ->
        if (null == result || !isFragmentValid) return@Observer
        if (!result.isSuccess()) {
            showError(TranslateViewModel.buildErrorTips(requireContext(), result))
            return@Observer
        }
        val record = result.data ?: return@Observer
        var position = recordAdapter.itemIndexOfFirst(record)
        if (position == -1) {
            recordAdapter.add(record)
            position = recordAdapter.itemIndexOfFirst(record)
        } else {
            recordAdapter.getItem(position)?.let { cache ->
                cache.srcText = record.srcText
                cache.srcLanguage = record.srcLanguage
                cache.srcFilePath = record.srcFilePath
                cache.srcFileDuration = record.srcFileDuration
                cache.destText = record.destText
                cache.destLanguage = record.destLanguage
                cache.destFilePath = record.destFilePath
                cache.destFileDuration = record.destFileDuration
                recordAdapter.notifyItemChanged(position)
            }
        }
        val isItemVisible: Boolean =
            ViewUtil.isItemVisible(binding.rvTranslationRecord, position, true)
        JL_Log.d(
            TAG, "translationRecord",
            ("data size : ${recordAdapter.items.size}, position : $position, isItemVisible : $isItemVisible")
        )
        if (!isItemVisible) {
            binding.rvTranslationRecord.scrollToPosition(position)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentFaceToFaceTranslationBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        recordView.listener = null
    }

    override fun getTranslationMode(): Int = TranslationMode.MODE_FACE_TO_FACE_TRANSLATION

    override fun addObservers() {
        super.addObservers()
        viewModel.translationRecordMLD.observeForever(translationRecordObserver)
        viewModel.workTimeMLD.observe(viewLifecycleOwner) { time ->
            if (!isFragmentValid) return@observe
            binding.viewToolBar.tvTitle.text = TranslateUtil.formatDuration(time ?: 0)
        }
        viewModel.deviceRecordStateMLD.observe(viewLifecycleOwner) { state ->
            if (null == state || !isFragmentValid) return@observe
            if (state.state == StateResult.STATE_WORKING) {
                updateDeviceRecordState(true)
            } else if (state.state == StateResult.STATE_STOP) {
                updateDeviceRecordState(false)
                if (!state.isSuccess()) {
                    showError(
                        BluetoothViewModel.printOpFailedMsg(
                            requireContext(),
                            state.op, state.code, state.message
                        )
                    )
                }
            }
        }
        viewModel.saveSessionRecordMLD.observe(viewLifecycleOwner) { result ->
            if (!isFragmentValid || null == result) return@observe
            val sessionId = result.data
            if (result.isSuccess() && sessionId != null) {
                CommonActivity.startActivity(
                    requireContext(), FaceToFaceRecordFragment::class.java.canonicalName,
                    bundleOf(Constants.KEY_TRANSLATION_SESSION_ID to sessionId)
                )
            }
            // 收尾回调已到，无论有没有会话都要关页；失败(会话被删/无有效记录)时不能让页面停着
            // 等基类的兜底超时
            finish()
        }
    }

    override fun removeObservers() {
        super.removeObservers()
        viewModel.translationRecordMLD.removeObserver(translationRecordObserver)
    }

    override fun initUI() {
        super.initUI()
        if (requireActivity() is BaseActivity) {
            (requireActivity() as BaseActivity).onBackPressedIntercept = {
                exitFragment()
                true
            }
        }
        recordView = LongPressRecordView(
            requireActivity(),
            viewModel.getMac(viewModel.device),
            binding.viewLongPressRecord
        )
        recordView.listener = object : LongPressRecordView.OnRecordEventListener {
            override fun onStateChange(state: Int) {
                if (state == LongPressRecordView.STATE_IDLE) {
                    binding.btnSwitchLanguage.show()
                    binding.btnDeviceRecord.show()
                } else {
                    binding.btnSwitchLanguage.gone()
                    binding.btnDeviceRecord.gone()
                }
            }

            override fun onRecordFile(filePath: String?) {
                filePath?.let { viewModel.writePcmFile(it) }
            }
        }

        binding.viewToolBar.ivTranslationDirection.setImageResource(R.drawable.ic_two_way_gray)
        binding.viewToolBar.btnBack.setOnClickListener { exitFragment() }
        binding.viewToolBar.tvSrcLanguage.text =
            Language.getDisplayName(requireContext(), srcLanguage)
        binding.viewToolBar.tvDestLanguage.text =
            Language.getDisplayName(requireContext(), destLanguage)
        binding.viewToolBar.btnVolumeCtrl.gone()

        binding.btnSwitchLanguage.setOnClickListener {

        }
        binding.btnDeviceRecord.setOnClickListener {
            if (!viewModel.isTranslating()) return@setOnClickListener
            if (viewModel.isDeviceRecoding()) {
                viewModel.stopDeviceRecording()
            } else {
                viewModel.startDeviceRecording()
            }
        }

        recordAdapter = TranslationRecordAdapter()
        binding.rvTranslationRecord.layoutManager = LinearLayoutManager(requireContext())
        binding.rvTranslationRecord.adapter = recordAdapter

        binding.btnSwitchLanguage.apply {
            isEnabled = false
            isClickable = false
        }
    }

    private fun exitFragment() {
        if (viewModel.isTranslating()) {
            TipsDialog.Builder().apply {
                content(getString(R.string.exit_face_to_face_translation))
                cancelBtn(color = R.color.blue_3D9AFF)
                confirmBtn(
                    listener = { _, _ ->
                        JL_Log.i(TAG, "exitFragment", "User actively exits translation mode.")
                        viewModel.exitMode()
                    }
                )
            }.build().show(childFragmentManager, TipsDialog::class.java.simpleName)
        } else {
            finish()
        }
    }

    private fun updateDeviceRecordState(isRecording: Boolean) {
        recordView.setOperationEnabled(!isRecording)
        if (isRecording) {
            Glide.with(GlassesApplication.application)
                .asGif()
                .placeholder(R.drawable.ic_stop_record_black)
                .load(R.drawable.anim_device_record)
                .skipMemoryCache(true)
                .diskCacheStrategy(DiskCacheStrategy.NONE)
                .into(binding.ivDeviceRecord)
        } else {
            binding.ivDeviceRecord.setImageResource(R.drawable.ic_headset_record_black)
        }
        binding.tvDeviceRecord.text =
            if (isRecording) getString(R.string.stop_device_record) else getString(
                R.string.control_glasses
            )
    }

}
