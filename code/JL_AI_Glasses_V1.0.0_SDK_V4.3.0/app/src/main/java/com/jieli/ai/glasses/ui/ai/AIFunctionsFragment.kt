package com.jieli.ai.glasses.ui.ai

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.ai.AIFunctionItem
import com.jieli.ai.glasses.databinding.FragmentAiFunctionsBinding
import com.jieli.ai.glasses.ui.ai.adapter.AIFunctionAdapter
import com.jieli.ai.glasses.ui.ai.chat.AIChatRecordFragment
import com.jieli.ai.glasses.ui.ai.record.AIRecordFragment
import com.jieli.ai.glasses.ui.ai.translation.TranslationRecordFragment
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.base.CommonActivity

/**
 * AI功能列表页面
 *
 * @author zhanghuanming
 * @create 2026/8/5
 * @note 展示 AI 对话、AI 录音、AI 翻译等功能入口卡片
 */
class AIFunctionsFragment : BaseFragment() {

    companion object {
        fun newInstance(): AIFunctionsFragment = AIFunctionsFragment()
    }

    private lateinit var binding: FragmentAiFunctionsBinding
    private val adapter: AIFunctionAdapter by lazy {
        AIFunctionAdapter { item ->
            onFunctionClick(item)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentAiFunctionsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initRecyclerView()
        loadData()
    }

    private fun initRecyclerView() {
        binding.rvAIFunctions.layoutManager = LinearLayoutManager(requireContext())
        binding.rvAIFunctions.adapter = adapter
    }

    private fun loadData() {
        val items = listOf(
            AIFunctionItem(
                id = 0,
                title = getString(R.string.ai_chat),
                desc = getString(R.string.ai_chat_record),
                bgColor = "#E1DFF9",
                textColor = "#7B70DA",
                illustrationRes = R.drawable.ic_ai_func_talk
            ),
            AIFunctionItem(
                id = 1,
                title = getString(R.string.ai_record),
                desc = getString(R.string.ai_record_record),
                bgColor = "#D8E9FF",
                textColor = "#2C86E7",
                illustrationRes = R.drawable.ic_ai_func_record
            ),
            AIFunctionItem(
                id = 2,
                title = getString(R.string.ai_translate),
                desc = getString(R.string.ai_translate_record),
                bgColor = "#F9ECDF",
                textColor = "#E07228",
                illustrationRes = R.drawable.ic_ai_func_translate
            )
        )
        adapter.submitList(items)
    }

    private fun onFunctionClick(item: AIFunctionItem) {
        // TODO: 处理各功能的点击跳转
        when (item.id) {
            0 -> {
                // AI对话
                CommonActivity.startActivity(
                    requireContext(),
                    AIChatRecordFragment::class.java.canonicalName,
                )
            }

            1 -> {
                // AI录音
                CommonActivity.startActivity(
                    requireContext(),
                    AIRecordFragment::class.java.canonicalName,
                )
            }

            2 -> {
                // AI翻译
                CommonActivity.startActivity(
                    requireContext(),
                    TranslationRecordFragment::class.java.canonicalName
                )
            }
        }
    }
}
