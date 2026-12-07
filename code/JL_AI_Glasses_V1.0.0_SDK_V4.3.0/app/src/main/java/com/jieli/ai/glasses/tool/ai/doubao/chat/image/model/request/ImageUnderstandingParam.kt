package com.jieli.ai.glasses.tool.ai.doubao.chat.image.model.request

import android.util.Base64
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig
import com.jieli.ai.glasses.tool.ai.doubao.chat.model.request.ThinkingConfig
import java.io.File
import java.util.Locale

/**
 * ImageUnderstandingParam - 图片理解请求参数
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 图片理解请求参数
 */
data class ImageUnderstandingParam(
    /**
     * 方舟 API Key
     */
    val apiKey: String,
    /**
     * 模型 ID (Model ID), 默认使用豆包视觉模型
     */
    val model: String = AIConfig.ARK_DEFAULT_MODEL,
    /**
     * 待理解的图片列表
     */
    val images: List<ImageInput>,
    /**
     * 提示词
     */
    val prompt: String,
    /**
     * 系统提示词 (可选)
     */
    val systemPrompt: String? = null,
    /**
     * 最大输出 Token 数 (可选)
     */
    val maxTokens: Int? = null,
    /**
     * 深度思考配置 (可选, 方舟 `thinking` 字段)
     *
     * **默认必须显式传 [ThinkingConfig.DISABLED]**: 图片理解用的是带思考的模型(如 `doubao-seed-2-1-pro-*`),
     * 不传该字段时由模型默认策略决定 —— 实测(2026-09-17)不传会先把思考链跑完, 首包被拖后 30s 以上,
     * 直接撞爆设备端 `AIChatConfig.timeout`。语音轮早就关了(见 [com.jieli.ai.glasses.tool.ai.doubao.chat.ChatClient] 的
     * `ChatClientConfig.thinking`), 本参数是让图片轮对齐同一口径。
     */
    val thinking: ThinkingConfig? = null
) {
    /**
     * 脱敏输出
     *
     * 本类会被整对象打进日志(见 `ImageUnderstanding.start`), 而 [apiKey] 是凭证、[images] 里是
     * 整段 `data:image/...;base64,...` —— data class 默认的 toString 会把 Key 和用户照片一起写进
     * 可导出分享的日志文件。
     */
    override fun toString(): String =
        "ImageUnderstandingParam(apiKey=***, model=$model, images=${images.size}, " +
                "prompt.length=${prompt.length}, thinking=${thinking?.type})"
}

/**
 * ImageInput - 图片输入
 */
data class ImageInput(
    /**
     * 图片地址: 公网 URL 或 data:image/{mime};base64,{data} 格式
     */
    val imageUrl: String,
    /**
     * 图片理解精细度: low / high / xhigh
     */
    val detail: String? = null,
    /**
     * 图片本地文件路径 (可选, 用于对话记录落库与删除会话时清理图片)
     */
    val filePath: String? = null
) {
    companion object {
        /**
         * 低精细度 (速度优先)
         */
        const val DETAIL_LOW = "low"

        /**
         * 高精细度 (细节优先)
         */
        const val DETAIL_HIGH = "high"

        /**
         * 超高精细度 (仅部分模型支持)
         */
        const val DETAIL_XHIGH = "xhigh"

        /**
         * 通过公网 URL 构建图片输入
         */
        fun fromUrl(url: String, detail: String? = null): ImageInput = ImageInput(url, detail)

        /**
         * 通过本地文件路径构建图片输入 (自动转换为 Base64)
         *
         * 注意: 会同步读取文件, 请勿在主线程调用
         */
        fun fromFile(path: String, detail: String? = null): ImageInput {
            val file = File(path)
            return fromBytes(file.readBytes(), resolveMimeType(file.name), detail).copy(filePath = path)
        }

        /**
         * 通过字节数据构建图片输入 (自动转换为 Base64)
         */
        fun fromBytes(bytes: ByteArray, mimeType: String, detail: String? = null): ImageInput {
            val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            return ImageInput("data:$mimeType;base64,$base64", detail)
        }

        /**
         * 根据文件扩展名解析 MIME 类型
         */
        private fun resolveMimeType(fileName: String): String {
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            return when (ext) {
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                "bmp", "dib" -> "image/bmp"
                "tif", "tiff" -> "image/tiff"
                "ico" -> "image/x-icon"
                "icns" -> "image/x-icns"
                "sgi" -> "image/sgi"
                "j2c", "j2k", "jp2", "jpc", "jpf", "jpx" -> "image/jp2"
                "heic", "heif" -> "image/heic"
                else -> "image/png"
            }
        }
    }
}
