package com.jieli.ai.glasses.data.model.chat

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * ChatFcResult - [ChatRecord.fcResult] 解析工具
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/15
 * note: fcResult 由 ChatClient 按工具个数落库, 有两种形态:
 *       - 单工具: 工具结果的原始 JSON, 拍照识图为 `{"imagePath":"...","imageResult":"..."}`;
 *       - 多工具: `[{"name":"take_photo","result":"{\"imagePath\":...}"}, ...]`, 其中 `result`
 *         是工具结果的 **JSON 字符串**(再解一层才是对象)。
 *       取图片路径时两种都要认 —— 只认单工具形态的话, 多工具轮次的图片在记录列表里展示不出来,
 *       删会话/删记录时也删不掉文件(见 AIChatRecordItem / ChatRepository), 成了孤儿。
 */
object ChatFcResult {

    /**
     * 图片本地路径字段名 (与 ChatClient 落库的 fcResult 约定一致)
     */
    private const val KEY_IMAGE_PATH = "imagePath"

    /**
     * 多工具形态里包工具结果的字段名
     */
    private const val KEY_RESULT = "result"

    /**
     * 提取图片本地路径
     *
     * @param fcResult [ChatRecord.fcResult] 原始字符串
     * @return 图片本地路径, 取不到返回空串
     */
    fun extractImagePath(fcResult: String): String {
        if (fcResult.isEmpty()) return ""
        return try {
            val root = JsonParser.parseString(fcResult)
            when {
                root.isJsonObject -> imagePathOf(root.asJsonObject)
                root.isJsonArray -> root.asJsonArray.firstNotNullOfOrNull { pathOfElement(it) }.orEmpty()
                else -> ""
            }
        } catch (e: Exception) {
            ""
        }
    }

    /**
     * 从数组元素里取图片路径 (元素可能是工具结果本身, 也可能是 `{name, result}` 包装)
     */
    private fun pathOfElement(element: JsonElement): String? {
        if (!element.isJsonObject) return null
        val obj = element.asJsonObject
        imagePathOf(obj).takeIf { it.isNotEmpty() }?.let { return it }
        // 多工具形态: 工具结果被塞进 result 字段(JSON 字符串), 要再解一层
        val nested = obj.get(KEY_RESULT)
        if (nested == null || !nested.isJsonPrimitive) return null
        return try {
            val inner = JsonParser.parseString(nested.asString)
            if (inner.isJsonObject) imagePathOf(inner.asJsonObject).takeIf { it.isNotEmpty() } else null
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 从工具结果对象里取图片路径
     */
    private fun imagePathOf(obj: JsonObject): String {
        val element = obj.get(KEY_IMAGE_PATH) ?: return ""
        return if (element.isJsonPrimitive) element.asString else ""
    }
}
