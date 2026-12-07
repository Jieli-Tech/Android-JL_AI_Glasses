package com.jieli.ai.glasses.ui.function.translation.language

import android.content.Context
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.translation.LanguageItem
import com.jieli.ai.glasses.databinding.ViewSelectLanguageBinding
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.language.Language
import com.jieli.bluetooth.bean.translation.TranslationMode

/**
 * SelectLanguageViewHolder
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/11 15:50
 * note: 选择翻译语言持有者
 */
class SelectLanguageViewHolder(
    val context: Context,
    val binding: ViewSelectLanguageBinding,
    val translationMode: TranslationMode,
    var srcLanguageCode: String = Language.LANG_ZH,
    var destLanguageCode: String = Language.LANG_EN,
    val callback: () -> Unit
) {

    companion object {
        private const val ACTIVE_SRC = "src"
        private const val ACTIVE_DEST = "dest"
    }

    private lateinit var commonLanguageAdapter: CommonLanguageAdapter
    private lateinit var selectLanguageAdapter: SelectLanguageAdapter
    private lateinit var languageIndexAdapter: LanguageIndexAdapter

    private var activeSlot: String = ACTIVE_DEST


    init {
        initUI()
    }

    private fun initUI() {
        binding.btnSrcLanguage.setOnClickListener {
            activeSlot = ACTIVE_SRC
            updateLanguageUI()
        }

        binding.btnDestLanguage.setOnClickListener {
            activeSlot = ACTIVE_DEST
            updateLanguageUI()
        }

        binding.btnSwap.setOnClickListener {
            val tempLang = srcLanguageCode
            srcLanguageCode = destLanguageCode
            destLanguageCode = tempLang
            updateLanguageUI()
        }

        binding.btnConfirm.setOnClickListener {
            callback.invoke()
        }
        if (translationMode.mode == TranslationMode.MODE_FACE_TO_FACE_TRANSLATION) {
            binding.tvSrcSide.text = context.getString(R.string.mobile_side)
            binding.tvDestSide.text = context.getString(R.string.glasses_side)
            srcLanguageCode = Language.LANG_EN
            destLanguageCode = Language.LANG_ZH
        } else {
            binding.tvSrcSide.text = context.getString(R.string.receiver_side)
            binding.tvDestSide.text = context.getString(R.string.player_side)
        }

        initCommonLanguageList()
        initAllLanguageList()
        initLanguageIndex()

        updateLanguageUI()
    }

    private fun initCommonLanguageList() {
        commonLanguageAdapter = CommonLanguageAdapter()
        commonLanguageAdapter.setOnItemClickListener { _, _, position ->
            val item = commonLanguageAdapter.getItem(position) ?: return@setOnItemClickListener
            if (commonLanguageAdapter.isSelectedItem(item)) return@setOnItemClickListener
            commonLanguageAdapter.selectedItem = item
            onLanguageSelected(item)
        }
        binding.rvCommonLanguage.layoutManager =
            LinearLayoutManager(context)
        binding.rvCommonLanguage.adapter = commonLanguageAdapter
        val commonLanguages = Language.getCommonLanguages(context)
            .map { LanguageItem(it.code, it.displayName, it.firstLetter) }
        commonLanguageAdapter.submitList(commonLanguages)
    }

    private fun initAllLanguageList() {
        selectLanguageAdapter = SelectLanguageAdapter()
        selectLanguageAdapter.setOnItemClickListener { _, _, position ->
            val item = selectLanguageAdapter.getItem(position) ?: return@setOnItemClickListener
            if (selectLanguageAdapter.isSelectedItem(item)) return@setOnItemClickListener
            selectLanguageAdapter.selectedItem = item
            onLanguageSelected(item)
        }
        binding.rvLanguage.layoutManager = LinearLayoutManager(context)
        binding.rvLanguage.adapter = selectLanguageAdapter
        val items = mutableListOf<LanguageItem>()
        for ((letter, languages) in Language.getAllLanguagesGrouped(context)) {
            for ((index, lang) in languages.withIndex()) {
                val header = if (index == 0) letter else null
                items.add(
                    LanguageItem(
                        lang.code,
                        lang.displayName,
                        lang.firstLetter,
                        header != null
                    )
                )
            }
        }
        selectLanguageAdapter.submitList(items)
    }

    private fun initLanguageIndex() {
        languageIndexAdapter = LanguageIndexAdapter()
        languageIndexAdapter.setOnItemClickListener { _, _, position ->
            val index = languageIndexAdapter.getItem(position) ?: return@setOnItemClickListener
            scrollToLetter(index)
        }
        binding.rvAlphabetIndex.layoutManager =
            LinearLayoutManager(context)
        binding.rvAlphabetIndex.adapter = languageIndexAdapter
        val letters = Language.getAllLanguagesGrouped(context).map { it.first }
        languageIndexAdapter.submitList(letters)
    }

    private fun onLanguageSelected(languageInfo: LanguageItem) {
        if (activeSlot == ACTIVE_SRC) {
            if (languageInfo.code == destLanguageCode) {
                // Swap if same as dest
                destLanguageCode = srcLanguageCode
            }
            srcLanguageCode = languageInfo.code
        } else {
            if (languageInfo.code == srcLanguageCode) {
                // Swap if same as src
                srcLanguageCode = destLanguageCode
            }
            destLanguageCode = languageInfo.code
        }
        updateLanguageUI()
    }

    private fun updateLanguageUI() {
        val srcInfo = Language.getLanguageInfo(context, srcLanguageCode)
        val destInfo = Language.getLanguageInfo(context, destLanguageCode)

        val isChooseSrc = activeSlot == ACTIVE_SRC
        binding.btnSrcLanguage.apply {
            text = srcInfo?.displayName ?: srcLanguageCode
            background = ContextCompat.getDrawable(
                context, if (isChooseSrc) {
                    R.drawable.bg_c6_white_l1_blue_shape
                } else {
                    R.drawable.bg_c6_white_shape
                }
            )
            setTextColor(
                ContextCompat.getColor(
                    context, if (isChooseSrc) {
                        R.color.blue_3D9AFF
                    } else {
                        R.color.text_color
                    }
                )
            )
        }
        binding.btnDestLanguage.apply {
            text = destInfo?.displayName ?: destLanguageCode
            background = ContextCompat.getDrawable(
                context, if (!isChooseSrc) {
                    R.drawable.bg_c6_white_l1_blue_shape
                } else {
                    R.drawable.bg_c6_white_shape
                }
            )
            setTextColor(
                ContextCompat.getColor(
                    context, if (!isChooseSrc) {
                        R.color.blue_3D9AFF
                    } else {
                        R.color.text_color
                    }
                )
            )
        }

        commonLanguageAdapter.setSelectedItemByCode(
            if (isChooseSrc) {
                srcLanguageCode
            } else {
                destLanguageCode
            }
        )

        selectLanguageAdapter.setSelectedItemByCode(
            if (isChooseSrc) {
                srcLanguageCode
            } else {
                destLanguageCode
            }
        )
    }

    private fun scrollToLetter(letter: String) {
        val position = selectLanguageAdapter.items.indexOfFirst { item ->
            item.firstLetter == letter
        }
        if (position >= 0) {
            binding.rvLanguage.smoothScrollToPosition(position)
        }
    }
}