package com.jieli.ai.glasses.tool.record.bean

/**
 * 字幕信息
 *
 * @author zhanghuanming
 * @create 2026/8/7 16:10
 * @note 对应字幕文件中单条字幕的 JSON，Gson 反序列化
 * JSON 格式：
 * {"content":"今天天气。","endTime":5868,"personNum":"1","sentenceId":0,"startTime":3060}
 */
data class SubtitleInfo(
    /** 字幕文本内容 */
    val content: String = "",
    /** 结束时间（毫秒） */
    val endTime: Long = 0,
    /** 说话人编号（如 "1"、"2"） */
    val personNum: String = "",
    /** 句子序号 */
    val sentenceId: Int = 0,
    /** 开始时间（毫秒） */
    val startTime: Long = 0,
    /** 翻译后的文本（可选，默认为空） */
    var translatedContent: String? = null,
)

class SubtitleInfoList {
    /** 字幕列表 */
    val subtitleList: MutableList<SubtitleInfo> = mutableListOf()
}