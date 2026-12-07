package com.jieli.ai.glasses.tool.ai.doubao.translate.model.language

import android.content.Context
import com.jieli.ai.glasses.R

/**
 * LanguageInfo - UI display data for a language
 */
data class LanguageInfo(
    val code: String,
    val displayName: String,
    val firstLetter: String
)

/**
 * Language
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 语言定义 - 支持中英文多语言
 */
object Language {
    const val LANG_ZH = "zh"
    const val LANG_ZH_HANT = "zh-Hant"
    const val LANG_EN = "en"
    const val LANG_JA = "ja"
    const val LANG_ES = "es-mx"
    const val LANG_ID = "id"
    const val LANG_PT_BR = "pt-br"

    // Additional languages for full list
    const val LANG_AR = "ar"
    const val LANG_BG = "bg"
    const val LANG_PL = "pl"
    const val LANG_FA = "fa"
    const val LANG_DA = "da"
    const val LANG_FR = "fr"
    const val LANG_FI = "fi"
    const val LANG_LA = "la"
    const val LANG_MS = "ms"
    const val LANG_RU = "ru"
    const val LANG_KO = "ko"
    const val LANG_DE = "de"
    const val LANG_TH = "th"
    const val LANG_VI = "vi"
    const val LANG_IT = "it"
    const val LANG_PT = "pt"
    const val LANG_NL = "nl"
    const val LANG_SV = "sv"
    const val LANG_TR = "tr"

    /** Codes for commonly used languages shown at top */
    val COMMON_LANGUAGE_CODES = setOf(LANG_ZH, LANG_EN, LANG_JA)

    /** Map language code to string resource ID */
    private val LANG_NAME_RES_MAP: Map<String, Int> = mapOf(
        LANG_AR to R.string.lang_ar,
        LANG_BG to R.string.lang_bg,
        LANG_PL to R.string.lang_pl,
        LANG_FA to R.string.lang_fa,
        LANG_DA to R.string.lang_da,
        LANG_DE to R.string.lang_de,
        LANG_RU to R.string.lang_ru,
        LANG_FR to R.string.lang_fr,
        LANG_FI to R.string.lang_fi,
        LANG_KO to R.string.lang_ko,
        LANG_NL to R.string.lang_nl,
        LANG_LA to R.string.lang_la,
        LANG_MS to R.string.lang_ms,
        LANG_PT to R.string.lang_pt,
        LANG_PT_BR to R.string.lang_pt_br,
        LANG_JA to R.string.lang_ja,
        LANG_SV to R.string.lang_sv,
        LANG_TH to R.string.lang_th,
        LANG_TR to R.string.lang_tr,
        LANG_ES to R.string.lang_es_mx,
        LANG_IT to R.string.lang_it,
        LANG_EN to R.string.lang_en,
        LANG_ID to R.string.lang_id,
        LANG_VI to R.string.lang_vi,
        LANG_ZH to R.string.lang_zh,
        LANG_ZH_HANT to R.string.lang_zh_hant,
    )

    /** Get localized display name from resources using Context */
    fun getDisplayName(context: Context, code: String): String {
        val resId = LANG_NAME_RES_MAP[code] ?: return code
        return context.getString(resId)
    }

    /**
     * Get localized LanguageInfo using Context.
     * The first letter is computed from the display name for correct grouping.
     */
    fun getLanguageInfo(context: Context, code: String): LanguageInfo? {
        val info = getLanguageInfo(code) ?: return null
        val displayName = getDisplayName(context, info.code)
        if (displayName == code && !LANG_NAME_RES_MAP.containsKey(code)) return null
        return LanguageInfo(code, displayName, info.firstLetter)
    }

    /** Get LanguageInfo with Chinese hardcoded display names (backward compat) */
    fun getLanguageInfo(code: String): LanguageInfo? = ALL_LANGUAGES.firstOrNull { it.code == code }

    /** Get display name with hardcoded Chinese names (backward compat) */
    fun getDisplayName(code: String): String = getLanguageInfo(code)?.displayName ?: code

    fun getCommonLanguages(context: Context): List<LanguageInfo> {
        return COMMON_LANGUAGE_CODES.mapNotNull {
            getLanguageInfo(context, it)
        }
    }

    /**
     * Get the complete localized language list using Context.
     */
    fun getAllLanguages(context: Context): List<LanguageInfo> {
        return LANG_NAME_RES_MAP.keys.mapNotNull { code ->
            getLanguageInfo(context, code)
        }.sortedBy { it.firstLetter }
    }

    /**
     * Group localized languages by first letter, sorted alphabetically.
     * Uses Context for localized display names.
     */
    fun getAllLanguagesGrouped(context: Context): List<Pair<String, List<LanguageInfo>>> {
        return getAllLanguages(context)
            .groupBy { it.firstLetter }
            .toList()
            .sortedBy { it.first }
    }

    /** Chinese hardcoded language list (backward compat) */
    val ALL_LANGUAGES: List<LanguageInfo> = listOf(
        LanguageInfo(LANG_AR, "阿拉伯语", "A"),
        LanguageInfo(LANG_BG, "保加利亚语", "B"),
        LanguageInfo(LANG_PL, "波兰语", "B"),
        LanguageInfo(LANG_FA, "波斯语", "B"),
        LanguageInfo(LANG_DA, "丹麦语", "D"),
        LanguageInfo(LANG_DE, "德语", "D"),
        LanguageInfo(LANG_RU, "俄语", "E"),
        LanguageInfo(LANG_FR, "法语", "F"),
        LanguageInfo(LANG_FI, "芬兰语", "F"),
        LanguageInfo(LANG_KO, "韩语", "H"),
        LanguageInfo(LANG_NL, "荷兰语", "H"),
        LanguageInfo(LANG_LA, "拉丁语", "L"),
        LanguageInfo(LANG_MS, "马来语", "M"),
        LanguageInfo(LANG_PT, "葡萄牙语", "P"),
        LanguageInfo(LANG_PT_BR, "葡萄牙语(巴西)", "P"),
        LanguageInfo(LANG_JA, "日语", "R"),
        LanguageInfo(LANG_SV, "瑞典语", "R"),
        LanguageInfo(LANG_TH, "泰语", "T"),
        LanguageInfo(LANG_TR, "土耳其语", "T"),
        LanguageInfo(LANG_ES, "西班牙语", "X"),
        LanguageInfo(LANG_IT, "意大利语", "Y"),
        LanguageInfo(LANG_EN, "英语", "Y"),
        LanguageInfo(LANG_ID, "印尼语", "Y"),
        LanguageInfo(LANG_VI, "越南语", "Y"),
        LanguageInfo(LANG_ZH, "中文", "Z"),
        LanguageInfo(LANG_ZH_HANT, "中文(繁体)", "Z"),
    )

    /** Group languages by first letter (Chinese hardcoded, backward compat) */
    fun getAllLanguagesGrouped(): List<Pair<String, List<LanguageInfo>>> {
        return ALL_LANGUAGES
            .groupBy { it.firstLetter }
            .toList()
            .sortedBy { it.first }
    }

    fun getFaceToFaceTips(langCode: String): String = when (langCode) {
        LANG_ZH, LANG_ZH_HANT -> "请佩戴好耳机，单击下方按钮开始翻译"
        LANG_JA -> "ヘッドフォンを装着して、下のボタンをクリックして翻訳を開始してください。"
        else -> "Please put on your headphones and click the button below to start translating."
    }

    fun getCallTranslationTips(langCode: String): String = when (langCode) {
        LANG_ZH, LANG_ZH_HANT -> "你好，我的口语不好，会由翻译代我与你沟通，请见谅"
        LANG_JA -> "こんにちは。私の話し言葉はあまり上手ではないので、代わりに通訳があなたとコミュニケーションをとることになります。ご容赦ください。"
        else -> "Hello,my spoken language is not very good,so a translator will be communicating with you on my behalf.Please excuse me."
    }
}
