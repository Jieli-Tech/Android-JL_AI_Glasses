package com.jieli.ai.glasses.ui.widget.dialog.transcription

import com.jieli.ai.glasses.R

/**
 * 转写弹窗的语言项
 *
 * @param language  语种标签，云端识别/翻译直接吃它（如 `zh-CN`）；**String 一律叫 Language，
 *                  Int 才叫 Code**（与 `SubtitleTranslateLanguage(language: String, code: Int)` 一致）
 * @param nameResId 展示名
 */
internal data class LanguageOption(val language: String, val nameResId: Int)

/**
 * 源语种（识别用）
 *
 * 「自动」放在最后：它是兜底项，混在具体语种中间会让人以为要精确指定。
 */
internal val SOURCE_LANGUAGES = listOf(
    LanguageOption("zh-CN", R.string.language_chinese),
    LanguageOption("en-US", R.string.language_english),
    LanguageOption("yue-CN", R.string.language_cantonese),
    LanguageOption("ja-JP", R.string.language_japanese),
    LanguageOption("ko-KR", R.string.language_korean),
    LanguageOption("auto", R.string.language_auto),
)

/**
 * 目标语种（翻译用）
 *
 * 比源语种多了德/法/俄，少了粤语与自动：**识别支持的语言与翻译支持的语言不是同一套**，
 * 别照抄上面那张表。
 */
internal val TARGET_LANGUAGES = listOf(
    LanguageOption("zh-CN", R.string.language_chinese),
    LanguageOption("en-US", R.string.language_english),
    LanguageOption("ja-JP", R.string.language_japanese),
    LanguageOption("ko-KR", R.string.language_korean),
    LanguageOption("de-DE", R.string.language_german),
    LanguageOption("fr-FR", R.string.language_french),
    LanguageOption("ru-RU", R.string.language_russian),
)

/**
 * 源语种的展示名
 *
 * 找不到时回落中文（与弹窗原有兜底一致）：源语种是识别侧给的标签，可能不在 App 的表里。
 */
internal fun sourceLanguageNameResId(language: String): Int =
    SOURCE_LANGUAGES.firstOrNull { it.language == language }?.nameResId ?: R.string.language_chinese

/**
 * 目标语种的展示名，找不到时回落英语
 */
internal fun targetLanguageNameResId(language: String): Int =
    TARGET_LANGUAGES.firstOrNull { it.language == language }?.nameResId ?: R.string.language_english

/**
 * 目标语种里第一个不是 [sourceLanguage] 的
 *
 * 目标语种列表本就排除源语种（翻成同一门语言没有意义），所以源语种一变就得重挑一个 ——
 * 旧选择可能正好等于新源语种，那就成了「中文 → 中文」。
 */
internal fun firstTargetLanguageExcept(sourceLanguage: String): String =
    TARGET_LANGUAGES.firstOrNull { it.language != sourceLanguage }?.language ?: "en-US"

/**
 * 目标语种的兜底修正：**只有与源语种撞了才重挑**
 *
 * 别写成「翻译开关关着就无条件重挑」—— 源语种是「自动」时目标列表里本就没有它，重挑会把默认的
 * 英语顶成中文，用户打开翻译开关看到的就是「自动 → 中文」。
 */
internal fun resolveTargetLanguage(sourceLanguage: String, targetLanguage: String): String =
    if (targetLanguage == sourceLanguage) {
        firstTargetLanguageExcept(sourceLanguage)
    } else {
        targetLanguage
    }
