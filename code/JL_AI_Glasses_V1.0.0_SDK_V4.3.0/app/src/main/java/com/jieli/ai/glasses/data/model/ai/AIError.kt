package com.jieli.ai.glasses.data.model.ai

/**
 * AIError — 统一 AI 操作错误码
 * @author zqjasonZhong
 * @since 2026/7/21
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 所有 AI 模块共用的错误码常量，按来源分类以便快速定位问题
 */
object AIError {

    /** 成功 */
    const val SUCCESS = 0

    // ======================== 认证类 (1000-1099) ========================

    /** 缺少认证凭证 */
    const val AUTH_MISSING = 1001

    /** 认证凭证无效或已过期 */
    const val AUTH_INVALID = 1002

    /** 无权限访问该服务 */
    const val AUTH_PERMISSION_DENIED = 1003

    // ======================== 网络类 (1100-1199) ========================

    /**
     * 网络类错误码区间（含端点）
     *
     * 给上层按区间判定「是不是网络问题」用（见 `TranslateViewModel.isNetworkError`）。
     * 新增网络类错误码请落在本区间内，判定方不必跟着改。
     */
    val NETWORK_RANGE = 1100..1199

    /** WebSocket/HTTP 连接失败 */
    const val NETWORK_CONNECT_FAILED = 1101

    /** 连接意外断开 */
    const val NETWORK_DISCONNECTED = 1102

    /** 请求超时 */
    const val NETWORK_TIMEOUT = 1103

    // ======================== 协议类 (1200-1299) ========================

    /** 服务端响应解析失败 */
    const val PROTOCOL_PARSE_ERROR = 1201

    /** 收到非预期的消息类型 */
    const val PROTOCOL_UNEXPECTED = 1202

    // ======================== 服务端类 (1300-1399) ========================

    /** 服务端通用错误 */
    const val SERVER_ERROR = 1300

    /** 服务端会话失败 */
    const val SERVER_SESSION_FAILED = 1301

    /** 服务繁忙 */
    const val SERVER_BUSY = 1302

    /**
     * 服务端没有返回任何翻译结果
     *
     * 文件翻译整段提交后一条结果都没收到(典型: 服务端 -500 INTERNAL_ERROR 被静默忽略),
     * 由 AITranslationImpl 收尾时兜底上报, 避免界面「没有翻译也没有提示」。
     */
    const val SERVER_NO_RESULT = 1303

    // ======================== 参数类 (1400-1499) ========================

    /** 参数无效 */
    const val PARAM_INVALID = 1401

    /** 不支持的参数值 */
    const val PARAM_UNSUPPORTED = 1402

    /**
     * 录音/音频文件里没有有效语音
     *
     * 本地提前拦截的空录音(如长按刚过判定就松手): 不发起翻译请求, 否则服务端必回
     * err_code 1012 "No valid data found in input audio"。
     */
    const val PARAM_NO_VALID_AUDIO = 1403

    // ======================== 内部类 (1500-1599) ========================

    /** 内部未知错误 */
    const val INTERNAL_ERROR = 1501

    /** 操作进行中，拒绝新请求 */
    const val INTERNAL_BUSY = 1502

    /** 未知错误（向后兼容旧代码中的 -1） */
    const val UNKNOWN = -1
}
