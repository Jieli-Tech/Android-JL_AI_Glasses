package com.jieli.ai.glasses.tool.record.constant

/**
 *
 * @ClassName:      SubtitleTranslateLanguage
 * @Description:     字幕转写语言枚举
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/8/7 14:56
 */
enum class SubtitleTranslateLanguage(val language: String, val code: Int) {
    //自动
    AUTO("auto", 0),

    //中文
    CHINESE("zh-CN", 1),

    //英文
    ENGLISH("en-US", 2),

    //粤语
    CHINESE_YUE("yue-CN", 3),

    //日文
    JAPANESE("ja-JP", 4),

    //韩语
    KOREAN("ko-KR", 5),

    //德语
    GERMAN("de-DE", 6),

    //法语
    FRENCH("fr-FR", 7),

    //俄语
    RUSSIAN("ru-RU", 8),

    //未知
    UNKNOWN("unknown", -1);

    companion object {
        private val languageMap = values().associateBy { it.language }
        private val codeMap = values().associateBy { it.code }

        /**
         * 根据 language 获取对应的枚举值
         * @param language 语言代码
         * @return 对应的枚举值，如果找不到返回 UNKNOWN
         */
        fun fromLanguage(language: String?): SubtitleTranslateLanguage {
            if (language.isNullOrEmpty()) return UNKNOWN
            // 忽略大小写匹配
            return languageMap[language]
                ?: languageMap[language.lowercase()]
                ?: UNKNOWN
        }

        /**
         * 根据 code 获取对应的枚举值
         * @param code 语言代码
         * @return 对应的枚举值，如果找不到返回 UNKNOWN
         */
        fun fromCode(code: Int): SubtitleTranslateLanguage {
            return codeMap[code] ?: UNKNOWN
        }

        /**
         * 安全获取枚举值，支持返回默认值
         */
        fun fromLanguageOrNull(language: String?): SubtitleTranslateLanguage? {
            if (language.isNullOrEmpty()) return null
            return languageMap[language]
                ?: languageMap[language.lowercase()]
        }

        /**
         * 安全获取枚举值，支持返回默认值
         */
        fun fromCodeOrNull(code: Int): SubtitleTranslateLanguage? {
            return codeMap[code]
        }
    }
}