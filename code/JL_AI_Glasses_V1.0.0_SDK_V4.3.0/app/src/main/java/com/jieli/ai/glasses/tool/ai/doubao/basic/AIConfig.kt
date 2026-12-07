package com.jieli.ai.glasses.tool.ai.doubao.basic

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.Strictness
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import java.util.concurrent.TimeUnit

/**
 * AIConfig
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: AI配置
 */
object AIConfig {

    val gson: Gson = GsonBuilder().setStrictness(Strictness.LENIENT).create()

    val httpClient: OkHttpClient = buildOKHttpClient()

    /**
     * 方舟 (图片理解/LLM) 专用 HTTP 客户端: 读/写超时更长, 应对大图 Base64 与慢响应
     */
    val arkHttpClient: OkHttpClient = buildArkHttpClient()

    /**
     * 机器翻译大模型专用 HTTP 客户端: 读/写超时 30s, 见 [buildMtHttpClient]
     */
    val mtHttpClient: OkHttpClient = buildMtHttpClient()

    /* ---------------------------------------- *
     * 操作码
     * ---------------------------------------- */
    const val OP_TRANSLATE = 0x4010
    const val OP_TTS = 0x4011
    const val OP_CHAT = 0x4012

    /* ---------------------------------------- *
     * 鉴权配置
     * ---------------------------------------- */
    const val KEY_ACTION = "Action"
    const val KEY_VERSION = "Version"
    const val KEY_HOST = "Host"
    const val KEY_X_DATE = "X-Date"
    const val KEY_X_CONTENT_SHA256 = "X-Content-Sha256"
    const val KEY_CONTENT_TYPE = "Content-Type"
    const val KEY_AUTHORIZATION = "Authorization"
    const val KEY_URL = "URL"

    const val METHOD_GET = "GET"
    const val METHOD_POST = "POST"

    /** 新版控制台统一 API Key 请求头 (openspeech 语音侧: TTS/ASR/AST/MT 共用) */
    const val HEADER_API_KEY = "X-Api-Key"

    /* ---------------------------------------- *
     * 翻译配置 (语音流翻译 SpeechTranslate)
     * ---------------------------------------- */
    const val TRANSLATE_API = "SpeechTranslate"
    const val TRANSLATE_VERSION = "2020-06-01"
    const val TRANSLATE_PATH = "/api/translate/speech/v1/"
    const val TRANSLATE_HOST = "translate.volces.com"
    const val TRANSLATE_SERVICE = "translate"
    const val TRANSLATE_REGION = "cn-north-1"

    /* ---------------------------------------- *
     * 机器翻译大模型 (文本翻译) 配置
     * ---------------------------------------- */
    const val MT_API_URL = "https://openspeech.bytedance.com/api/v3/machine_translation/matx_translate"
    const val MT_RESOURCE_ID = "volc.speech.mt"
    const val MT_HEADER_RESOURCE_ID = "X-Api-Resource-Id"
    const val MT_HEADER_REQUEST_ID = "X-Api-Request-Id"
    const val MT_CODE_SUCCESS = 20000000

    /* ---------------------------------------- *
     * 语音合成 V3 配置 (单向流式 WebSocket)
     * ---------------------------------------- */
    const val TTS_API_URL = "wss://openspeech.bytedance.com/api/v3/tts/unidirectional/stream"
    const val TTS_HEADER_API_KEY = "X-Api-Key"
    const val TTS_HEADER_RESOURCE_ID = "X-Api-Resource-Id"
    const val TTS_HEADER_REQUEST_ID = "X-Api-Request-Id"
    /** 豆包语音合成大模型资源 ID (新版控制台 X-Api-Key 鉴权, seed-tts-2.0 = 模型2.0 音色)。*/
    const val TTS_RESOURCE_ID = "seed-tts-2.0"

    /* ---------------------------------------- *
     * 大模型对话 (图片理解) 配置
     * ---------------------------------------- */
    const val ARK_API_URL = "https://ark.cn-beijing.volces.com/api/v3/chat/completions"
    const val ARK_DEFAULT_MODEL = "doubao-seed-2-1-pro-260628" //"doubao-seed-2-0-mini-260428"

    /**
     * 图片理解专用模型 (与语音对话 [ARK_DEFAULT_MODEL]、联网搜索 [ARK_SEARCH_MODEL] 分开)
     *
     * 语音对话可以慢慢来，识图不行：设备端在 `ENTER` 时给定了等待超时（实测 **30s**），
     * 从 App 发「云端处理 START」起算，超时就 `ExitAIChatMode(REASON_TIMEOUT)` 把整轮作废。
     * 而 `doubao-seed-2-1-pro-*` 是**带深度思考**的模型，实测（2026-09-17）识图请求 30s 都没返回，
     * 直接把会话踢掉。所以识图固定用最快的 mini（量级 ≈8s，与联网搜索同一档）。
     *
     * 换更高质量的视觉模型时要一并确认两件事：
     * 1) 该模型是否支持 `thinking` 字段（不支持却传了会 400，见 [ThinkingConfig]）；
     * 2) 端到端耗时是否仍小于设备端 `AIChatConfig.timeout` —— 否则还要做限频续期。
     */
    const val ARK_IMAGE_MODEL = "doubao-seed-2-0-mini-260428"

    /* ---------------------------------------- *
     * 联网搜索 (方舟 Responses API + 联网内容插件)
     * ---------------------------------------- */
    /**
     * 方舟 Responses API 地址
     *
     * 方舟的**联网内容插件**只在 Responses API 上提供 (`tools: [{"type":"web_search"}]`),
     * Chat Completions 的 tools 只认自定义函数 —— 想用内置联网只能走这个端点
     * (官方文档《Web Search(联网内容插件)》)。控制台需先开通「联网内容插件」才能用。
     */
    const val ARK_RESPONSES_URL = "https://ark.cn-beijing.volces.com/api/v3/responses"

    /**
     * 联网搜索用的模型 (与对话模型分开)
     *
     * 联网搜索是「工具内再调一次大模型」: 整体耗时几乎由这个模型决定 —— 文档给出的量级:
     * `doubao-seed-2-0-mini-260428` ≈ 8s、`deepseek-v4-flash-*` ≈ 15s、`doubao-seed-2-1-pro-*` ≈ 70s。
     * 语音链路等不起 70s, 所以默认取最快的 mini; 想要更全的覆盖可换 flash/pro, 但要同步放大
     * `DefaultToolHandler` 的搜索超时与轮次看门狗预算。
     */
    const val ARK_SEARCH_MODEL = "doubao-seed-2-0-mini-260428"

    /**
     * 单轮搜索最多使用的关键词数 (1~50, 默认 5): 越大搜得越广、也越慢越贵
     */
    const val ARK_SEARCH_MAX_KEYWORD = 2

    /* ---------------------------------------- *
     * 同声传译 AST v2.0 API 配置
     * ---------------------------------------- */
    const val AST_HOST = "openspeech.bytedance.com"
    const val AST_PATH = "/api/v4/ast/v2/translate"
    const val AST_RESOURCE_ID = "volc.service_type.10053"

    /** AST v2 模式 */
    const val AST_MODE_S2T = "s2t"  // Speech-to-Text
    const val AST_MODE_S2S = "s2s"  // Speech-to-Speech（含 TTS 输出）

    private fun buildOKHttpClient(): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
        return applyDebugLogging(builder).build()
    }

    /**
     * 方舟 HTTP 客户端: 连接 10s, 读/写 60s (应对大图与长回复)
     */
    private fun buildArkHttpClient(): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
        return applyDebugLogging(builder).build()
    }

    /**
     * 机器翻译大模型 HTTP 客户端: 连接 10s, 读/写 30s
     *
     * **不能复用 [httpClient]**（读超时 10s）：那是给 ASR/TTS 定的，而大模型翻译实测翻译 2 句中文
     * 就要 10s 以上，10s 一到直接 SocketTimeoutException —— 现场表现为「翻译失败」，
     * 且异常曾被吞成一句固定文案，完全看不出是超时。
     */
    private fun buildMtHttpClient(): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
        return applyDebugLogging(builder).build()
    }

    private fun applyDebugLogging(builder: OkHttpClient.Builder): OkHttpClient.Builder {
        if (com.jieli.ai.glasses.BuildConfig.DEBUG) {
            builder.addInterceptor(
                HttpLoggingInterceptor().setLevel(HttpLoggingInterceptor.Level.BODY)
            )
        }
        return builder
    }
}
