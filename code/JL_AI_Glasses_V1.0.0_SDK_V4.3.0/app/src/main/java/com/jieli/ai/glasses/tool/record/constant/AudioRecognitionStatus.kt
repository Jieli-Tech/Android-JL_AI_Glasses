package com.jieli.ai.glasses.tool.record.constant

/**
 * **豆包云端**的识别任务状态码
 *
 * 这是**云端协议**的返回码（服务端原样返回），只在识别层（AudioFileRecognition）解码响应时用，
 * 用途是区分「处理中要继续轮询 / 客户端错误 / 服务端错误」。
 *
 * **App 侧不把它当错误码用**：对外回调与落库一律用 SDK 的
 * [com.jieli.bluetooth.constant.ErrorCode]（识别层在翻译时会把这里的码折成
 * `ErrorCode.SUB_ERR_OP_FAILED`，可读文案放在 message 里）。
 */
enum class AudioRecognitionStatus(
    val code: Int,
    val message: String,
    val description: String
) {
    // ==================== 成功状态 (0) ====================
    SUCCESS(
        code = 0,
        message = "成功",
        description = "音频识别任务处理成功"
    ),

    // ==================== 处理中状态 (1xx) ====================
    PROCESSING(
        code = 100,
        message = "正在处理中",
        description = "音频识别任务正在处理中"
    ),
    QUEUED(
        code = 101,
        message = "任务在队列中",
        description = "音频识别任务已提交，等待处理"
    ),
    SILENT_AUDIO(
        code = 102,
        message = "静音音频",
        description = "没有检测到人声，可能为静音或环境噪音"
    ),

    // ==================== 客户端错误 (2xx) ====================
    INVALID_PARAM(
        code = 200,
        message = "请求参数无效",
        description = "请求参数缺失必需字段 / 字段值无效 / 重复请求"
    ),
    EMPTY_AUDIO(
        code = 201,
        message = "空音频",
        description = "上传的音频文件为空或内容无效"
    ),
    INVALID_AUDIO_FORMAT(
        code = 202,
        message = "音频格式不正确",
        description = "音频格式不支持或已损坏"
    ),
    AUDIO_SIZE_EXCEEDED(
        code = 203,
        message = "超过音频大小限制",
        description = "上传的音频超过大小限制（<512M）"
    ),
    RATE_LIMIT_EXCEEDED(
        code = 204,
        message = "超过提交频率限制",
        description = "超过半小时允许提交的音频长度上限（默认500小时），请降低提交速度"
    ),

    // ==================== 服务端错误 (5xx) ====================
    SERVER_BUSY(
        code = 500,
        message = "服务器繁忙",
        description = "服务过载，无法处理当前请求"
    ),
    SERVER_INTERNAL_ERROR(
        code = 501,
        message = "服务内部处理错误",
        description = "服务端内部发生未知错误"
    );

    // ==================== 扩展方法 ====================
    companion object {
        /** 根据错误码查找对应的枚举 */
        fun fromCode(code: Int): AudioRecognitionStatus {
            return values().find { it.code == code } ?: SERVER_INTERNAL_ERROR
        }

        /** 判断是否为处理中状态（1xx） */
        fun isProcessing(code: Int): Boolean = code in 100..199

        /** 判断是否为客户端错误（2xx） */
        fun isClientError(code: Int): Boolean = code in 200..299

        /** 判断是否为服务端错误（5xx） */
        fun isServerError(code: Int): Boolean = code in 500..599
    }
}