package com.jieli.ai.glasses.tool.record.uitl

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import com.jieli.ai.glasses.data.model.record.RecordType
import com.jieli.ai.glasses.tool.record.bean.RecordInfo
import com.jieli.ai.glasses.tool.record.bean.SubtitleInfo
import com.jieli.ai.glasses.tool.record.bean.SubtitleInfoList
import com.jieli.bluetooth.utils.JL_Log
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 字幕工具类
 *
 * @author zhanghuanming
 * @create 2026/8/7 16:17
 * @note 字幕文件解析 / 序列化
 */
object SubtitleUtil {

    private const val TAG = "SubtitleUtil"
    private val gson = Gson()

    /**
     * 解析字幕文件为 SubtitleInfoList
     * JSON 格式：
     * [{"content":"今天天气。","endTime":5868,"personNum":"1","sentenceId":0,"startTime":3060}]
     *
     * @param file 字幕文件
     * @return SubtitleInfoList，解析失败返回空列表的 SubtitleInfoList
     */
    @JvmStatic
    fun parse(file: File): SubtitleInfoList {
        if (!file.exists()) {
            JL_Log.w(TAG, "parse", "字幕文件不存在: ${file.absolutePath}")
            return SubtitleInfoList()
        }
        return try {
            val json = file.readText()
            val type = object : com.google.gson.reflect.TypeToken<List<SubtitleInfo>>() {}.type
            val list: List<SubtitleInfo> = gson.fromJson(json, type)
            JL_Log.i(TAG, "parse", "字幕解析成功: ${list.size} 条")
            SubtitleInfoList().apply {
                subtitleList.addAll(list)
            }
        } catch (e: Exception) {
            JL_Log.e(TAG, "parse", "字幕解析失败: ${e.message}")
            SubtitleInfoList()
        }
    }

    /**
     * SubtitleInfoList 序列化为 JSON 字符串
     * @return JSON 数组字符串
     */
    @JvmStatic
    fun toJson(subtitleList: SubtitleInfoList): String {
        return gson.toJson(subtitleList.subtitleList)
    }

    /**
     * 将 SubtitleInfoList 序列化写入文件
     * @param file 目标文件
     * @param subtitleList 字幕列表
     * @return 是否写入成功
     */
    @JvmStatic
    fun writeToFile(file: File, subtitleList: SubtitleInfoList): Boolean {
        return try {
            file.writeText(toJson(subtitleList))
            JL_Log.i(TAG, "writeToFile", "字幕写入成功: ${file.absolutePath}")
            true
        } catch (e: Exception) {
            JL_Log.e(TAG, "writeToFile", "字幕写入失败: ${e.message}")
            false
        }
    }

    /**
     * 将字幕信息按说话人分组
     * @return Map<personNum, List<SubtitleInfo>>
     */
    @JvmStatic
    fun groupBySpeaker(subtitleList: SubtitleInfoList): Map<String, List<SubtitleInfo>> {
        return subtitleList.subtitleList.groupBy { it.personNum }
    }

    /**
     * 解析 豆包流式识别的原始 JSON 结果为字幕列表
     *
     * JSON 格式（payload_msg 内容）：
     * {
     *   "code": 0,
     *   "event": 0,
     *   "is_last_package": true,
     *   "payload_sequence": 42,
     *   "payload_size": 2631,
     *   "payload_msg": {
     *     "audio_info": { "duration": 8040 },
     *     "result": {
     *       "additions": { "log_id": "..." },
     *       "text": "您好，我是您的 AI 助手。",
     *       "utterances": [
     *         {
     *           "additions": { "speaker_id": "0" },
     *           "definite": true,
     *           "end_time": 2000,
     *           "start_time": 280,
     *           "text": "您好，我是您的 AI 助手。"
     *         }
     *       ]
     *     }
     *   }
     * }
     *
     * 也兼容外层包含 payload_msg 的结构：
     * { "payload_msg": { "result": {...} } }
     *
     * @param rawJson 豆包流式识别返回的原始 JSON（payload_msg 内容）
     * @return SubtitleInfoList，解析失败返回空列表
     */
    @JvmStatic
    fun parseDouBaoStreamRawJsonToSubtitleList(rawJson: String): SubtitleInfoList {
        if (rawJson.isEmpty()) {
            JL_Log.w(TAG, "parseDouBaoStreamRawJsonToSubtitleList", "rawJson 为空")
            return SubtitleInfoList()
        }
        return try {
            var root = gson.fromJson(rawJson, JsonObject::class.java)
                ?: return SubtitleInfoList()

            // 兼容外层包裹了 payload_msg
            if (root.has("payload_msg") && root.get("payload_msg").isJsonObject) {
                root = root.getAsJsonObject("payload_msg")
            }

            val list = SubtitleInfoList()
            var sentenceId = 0

            // 解析 result（object 或 array 两种格式）
            if (root.has("result")) {
                val resultElement = root.get("result")
                when {
                    resultElement.isJsonArray -> {
                        // result 是数组 [{text, utterances: [...]}, ...]
                        val results = resultElement.asJsonArray
                        for (i in 0 until results.size()) {
                            parseResultObject(results.get(i).asJsonObject, list, sentenceId)
                            sentenceId = list.subtitleList.size
                        }
                    }

                    resultElement.isJsonObject -> {
                        // result 是对象 {text, utterances: [...]}
                        parseResultObject(resultElement.asJsonObject, list, sentenceId)
                    }
                }
            }

            JL_Log.i(TAG, "parseDouBaoStreamRawJsonToSubtitleList", "豆包流式结果解析成功: ${list.subtitleList.size} 条字幕")
            list
        } catch (e: Exception) {
            JL_Log.e(TAG, "parseDouBaoStreamRawJsonToSubtitleList", "豆包流式结果解析失败: ${e.message}")
            SubtitleInfoList()
        }
    }

    /**
     * 解析单个 result 对象，提取 utterances
     *
     * **空文本不产出条目**：静音录音（没说话/只有底噪）服务端会回 `{"result":{"text":""}}` ——
     * 既没有 utterances、`text` 也是空串。照旧走「回退：无分句信息，使用全文」就会塞进一条
     * `content=""` 的字幕，上层看到「列表非空」便判成转写成功，界面上就是「转写成功」+ 一片空白
     * （现场 2026-10-16 日志 `现场录音-4`，见 TranscribeAudioTask.onAsrCompleted 的注释）。
     */
    private fun parseResultObject(
        resultObj: JsonObject, list: SubtitleInfoList, startSentenceId: Int
    ) {
        var sentenceId = startSentenceId

        if (resultObj.has("utterances") && resultObj.get("utterances").isJsonArray) {
            val utterances = resultObj.getAsJsonArray("utterances")
            for (j in 0 until utterances.size()) {
                val u = utterances.get(j).asJsonObject
                val content = stringOrEmpty(u, "text")
                if (content.isBlank()) continue
                val personNum = u.get("additions")?.asJsonObject?.get("speaker_id")?.asString
                    ?: u.get("person_num")?.asString
                    ?: u.get("speaker")?.asString
                    ?: "1"
                // 格式化处理：将 0,1,2 转换为 1,2,3
                val formattedPersonNum = personNum.toIntOrNull()?.let {
                    (it + 1).toString()
                } ?: personNum
                list.subtitleList.add(
                    SubtitleInfo(
                        content = content,
                        startTime = u.get("start_time")?.asLong ?: 0L,
                        endTime = u.get("end_time")?.asLong ?: 0L,
                        personNum = formattedPersonNum,
                        sentenceId = sentenceId++
                    )
                )
            }
        } else if (resultObj.has("text")) {
            // 回退：无分句信息，使用全文
            val content = stringOrEmpty(resultObj, "text")
            if (content.isNotBlank()) {
                list.subtitleList.add(
                    SubtitleInfo(
                        content = content,
                        startTime = 0L,
                        endTime = 0L,
                        personNum = "1",
                        sentenceId = sentenceId++
                    )
                )
            }
        }
    }

    /**
     * 取字符串字段；字段缺失或为 JSON `null` 时给空串
     *
     * 直接 `get(key).asString` 在字段是 `JsonNull` 时会抛 UnsupportedOperationException —— 而这里的
     * 异常会被上层 catch 成「解析出 0 条」，与「静音没识别到」混在一起，排查时分不清。
     */
    private fun stringOrEmpty(obj: JsonObject, key: String): String {
        val element = obj.get(key) ?: return ""
        return if (element.isJsonPrimitive) element.asString else ""
    }


    /**
     * 基于 recordInfo 和字幕列表转换为 Word 文档（.docx）
     *
     * 文档结构（参考「现场录音-1.docx」模板）：
     *   第一行：时长   日期 · 类型（如 "00:10   07月24日 17:34 · 现场"）
     *   第二行：标题（displayName，大字号）
     *   之后：每条字幕渲染为「说话人N（绿色）+ 内容（黑色）」
     *
     * @param recordInfo 录音记录
     * @param list       字幕列表
     * @return 生成的 docx 文件（位于 recordInfo.folder 下），失败返回 null
     */
    @JvmStatic
    fun convertWord(recordInfo: RecordInfo, list: SubtitleInfoList): File? {
        return try {
            val documentXml = buildDocumentXml(recordInfo, list)
            // 展示名可能含 `/` 等非法字符，落到文件名前必须清洗（与音频/字幕同一口径）
            val outputFile = File(
                recordInfo.folder,
                "${RecordFileNameUtil.sanitizeFileName(recordInfo.displayName)}.docx"
            )

            ZipOutputStream(FileOutputStream(outputFile)).use { zos ->
                writeZipEntry(zos, "[Content_Types].xml", CONTENT_TYPES_XML)
                writeZipEntry(zos, "_rels/.rels", RELS_XML)
                writeZipEntry(zos, "word/_rels/document.xml.rels", DOCUMENT_RELS_XML)
                writeZipEntry(zos, "word/document.xml", documentXml)
                writeZipEntry(zos, "word/settings.xml", SETTINGS_XML)
                writeZipEntry(zos, "docProps/app.xml", APP_XML)
                writeZipEntry(zos, "docProps/core.xml", CORE_XML)
            }

            JL_Log.i(TAG, "convertWord", "Word 文档生成成功: ${outputFile.absolutePath}")
            outputFile
        } catch (e: Exception) {
            JL_Log.e(TAG, "convertWord", "生成 Word 文档失败: ${e.message}")
            null
        }
    }

    /* ---------------------------------------- *
     * Word 文档 XML 构建
     * ---------------------------------------- */

    /**
     * 构造 document.xml 内容
     */
    private fun buildDocumentXml(recordInfo: RecordInfo, list: SubtitleInfoList): String {
        val dateStr = SimpleDateFormat("MM月dd日 HH:mm", Locale.CHINA)
            .format(Date(recordInfo.timestamp))
        val typeStr = if (recordInfo.type == RecordType.LIVE_RECORDING) "现场" else "通话"

        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
        sb.append("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">")
        sb.append("<w:body>")

        // 第一行：时长 + 日期 + 类型
        sb.append(
            buildParagraph(
                "${recordInfo.durationFormatted}   $dateStr · $typeStr",
                "000000",
                "28"
            )
        )
        // 第二行：标题
        sb.append(buildParagraph(recordInfo.displayName, "000000", "48"))
        // 字幕：说话人 + 内容
        for (subtitle in list.subtitleList) {
            sb.append(buildParagraph("说话人${subtitle.personNum}", "31A645", "28"))
            sb.append(buildParagraph(subtitle.content, "000000", "32"))
            subtitle.translatedContent?.let {
                sb.append(buildParagraph(it, "000000", "32"))
            }
        }

        sb.append("</w:body>")
        sb.append("</w:document>")
        return sb.toString()
    }

    /**
     * 构造单个段落：左对齐 + 指定颜色 + 指定字号（半磅）
     */
    private fun buildParagraph(text: String, color: String, size: String): String {
        return "<w:p><w:pPr><w:jc w:val=\"left\"/></w:pPr>" +
                "<w:r><w:rPr><w:color w:val=\"$color\"/><w:sz w:val=\"$size\"/></w:rPr>" +
                "<w:t>${escapeXml(text)}</w:t></w:r></w:p>"
    }

    /**
     * XML 特殊字符转义
     */
    private fun escapeXml(text: String): String {
        return text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }

    /**
     * 写入单个 zip entry（UTF-8 编码）
     */
    private fun writeZipEntry(zos: ZipOutputStream, entryName: String, content: String) {
        zos.putNextEntry(ZipEntry(entryName))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    /* ---------------------------------------- *
     * docx 固定结构文件
     * ---------------------------------------- */

    private const val CONTENT_TYPES_XML =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
                "<Override PartName=\"/word/settings.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.settings+xml\"/>" +
                "<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>" +
                "<Override PartName=\"/docProps/app.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.extended-properties+xml\"/>" +
                "</Types>"

    private const val RELS_XML =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
                "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties\" Target=\"docProps/app.xml\"/>" +
                "<Relationship Id=\"rId3\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/>" +
                "</Relationships>"

    private const val DOCUMENT_RELS_XML =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/settings\" Target=\"settings.xml\"/>" +
                "</Relationships>"

    private const val SETTINGS_XML =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<w:settings xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"/>"

    private const val APP_XML =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\"><Application>Apache POI</Application></Properties>"

    private const val CORE_XML =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" " +
                "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" " +
                "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">" +
                "<dc:creator>Apache POI</dc:creator>" +
                "</cp:coreProperties>"
}