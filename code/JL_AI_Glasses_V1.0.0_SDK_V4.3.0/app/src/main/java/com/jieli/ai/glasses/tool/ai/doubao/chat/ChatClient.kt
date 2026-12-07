package com.jieli.ai.glasses.tool.ai.doubao.chat

import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jieli.ai.glasses.BuildConfig
import com.jieli.ai.glasses.data.local.repository.ChatRepository
import com.jieli.ai.glasses.data.model.chat.ChatRecord
import com.jieli.ai.glasses.data.model.chat.ChatSession
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig
import com.jieli.ai.glasses.tool.ai.doubao.chat.ChatClient.Companion.FALLBACK_ANSWER
import com.jieli.ai.glasses.tool.ai.doubao.chat.ChatClient.Companion.TURN_TOKEN_END
import com.jieli.ai.glasses.tool.ai.doubao.chat.ChatClient.Companion.TURN_TOKEN_KEEP
import com.jieli.ai.glasses.tool.ai.doubao.chat.debug.AsrAudioDumper
import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.Tool
import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.ToolCall
import com.jieli.ai.glasses.tool.ai.doubao.chat.image.ImageUnderstanding
import com.jieli.ai.glasses.tool.ai.doubao.chat.image.OnImageUnderstandingCallback
import com.jieli.ai.glasses.tool.ai.doubao.chat.image.model.request.ImageInput
import com.jieli.ai.glasses.tool.ai.doubao.chat.image.model.request.ImageUnderstandingParam
import com.jieli.ai.glasses.tool.ai.doubao.chat.image.model.response.ImageUnderstandingResult
import com.jieli.ai.glasses.tool.ai.doubao.chat.llm.ChatLlm
import com.jieli.ai.glasses.tool.ai.doubao.chat.llm.OnChatLlmCallback
import com.jieli.ai.glasses.tool.ai.doubao.chat.llm.model.request.ChatLlmParam
import com.jieli.ai.glasses.tool.ai.doubao.chat.llm.model.response.ChatLlmResult
import com.jieli.ai.glasses.tool.ai.doubao.chat.model.request.ChatMessage
import com.jieli.ai.glasses.tool.ai.doubao.chat.model.request.ThinkingConfig
import com.jieli.ai.glasses.tool.ai.doubao.chat.vad.LocalVad
import com.jieli.ai.glasses.tool.ai.doubao.chat.vad.WebRtcVad
import com.jieli.ai.glasses.tool.ai.doubao.recognition.AudioStreamRecognition
import com.jieli.ai.glasses.tool.ai.doubao.recognition.OnStreamRecognitionResultCallback
import com.jieli.ai.glasses.tool.ai.doubao.recognition.model.request.StreamRecognitionParam
import com.jieli.ai.glasses.tool.ai.doubao.tts.AssistantVoice
import com.jieli.ai.glasses.tool.ai.doubao.tts.Sentence
import com.jieli.ai.glasses.tool.ai.doubao.tts.TtsGenerator
import com.jieli.ai.glasses.tool.ai.doubao.tts.TtsStreamPlayer
import com.jieli.ai.glasses.tool.ai.doubao.tts.model.RequestParams
import com.jieli.ai.glasses.tool.ai.doubao.tts.model.TtsRequest
import com.jieli.ai.glasses.tool.ai.doubao.tts.model.User
import com.jieli.ai.glasses.tool.translate.player.AudioPlayer
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * ChatClientConfig - 对话客户端配置
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: ASR / LLM / TTS 三套鉴权与模型配置
 */
data class ChatClientConfig(
    /**
     * 豆包流式语音识别 (ASR) API Key (openspeech)
     */
    val asrApiKey: String,
    /**
     * 方舟 ARK API Key (Chat Completions)
     */
    val arkApiKey: String,
    /**
     * LLM 模型 ID (Model ID)
     */
    val model: String = AIConfig.ARK_DEFAULT_MODEL,
    /**
     * 深度思考配置 (默认关闭)
     *
     * 语音链路对首包延迟极敏感: 开启思考时实测「发请求→首 token」要 7s / 20s, 关闭后思考阶段不再
     * 占用等待时间。换成不支持 thinking 的模型(如 xxx-thinking 系列)时必须改为 null, 否则方舟报 400。
     */
    val thinking: ThinkingConfig? = ThinkingConfig.DISABLED,
    /**
     * ASR 模型版本, 为空时使用默认版本
     */
    val asrResourceId: String? = null,
    /**
     * ASR 识别语种, 为空则自动检测 (支持中英文等)
     */
    val asrLanguage: String? = null,
    /**
     * 系统提示词 (可选)
     */
    val systemPrompt: String? = null,
    /**
     * Function Calling 工具列表
     */
    val tools: List<Tool> = emptyList(),
    /**
     * 工具执行器 (声明了 tools 时必须提供)
     */
    val toolHandler: ChatToolHandler? = null,
    /**
     * TTS 音色 (空串 = 跟随 AI 助手当前男女角色, 由 AssistantVoice.defaultVoice() 解析)
     */
    val voiceType: String = "",
    /**
     * 用户标识
     */
    val uid: String = "chat_client",
    /**
     * 设备地址 (用于 AI 对话记录落库, 为空时不保存记录)
     */
    val mac: String = "",
    /**
     * 当前是否有可用的网络通路 (判定见 `NetworkUtil.hasAvailableNetwork`)
     *
     * 网络类失败时据此分流：有网 = 弱网(设备播报 + 保持会话重试)，无网 = 带错误码收尾、由上层弹
     * 手机提示（见 `ChatClient.handleNetworkFailure`）。
     *
     * 做成**函数**而不是布尔快照：判定必须发生在失败那一刻，构造 ChatClient 时的快照会过期
     * （会话可能持续几分钟，中途断网/恢复）。
     *
     * 默认 `{ true }` = 一律当弱网处理（本类原来的行为），未注入的调用方与单测不受影响。
     * 本类是纯逻辑类、不碰 Context，所以判定由上层注入。
     */
    val networkAvailable: () -> Boolean = { true },
    /**
     * 端点检测主通道选择
     * true: 额外开启 ASR 服务端 VAD (下发 vad_signal + 静音时长), 由服务端判定说话结束
     * false: 不开服务端 VAD, 端点由设备端 VAD 命令 → [ChatClient.finishAudio] 判定
     */
    val useClientVad: Boolean = true,
    /**
     * 用服务端的逐句时间轴做端点 (「双保证」里的服务端那一路)
     *
     * true: ASR 地址切到双向流式 (`sauc/bigmodel`), 服务端才会**在录音过程中**回 `result.utterances[]`;
     *       本类据此判「最后一句已说完 ≥ [asrUtteranceSilenceMillis]」并触发端点。
     * false: 维持 `sauc/bigmodel_nostream` (流式输入 / 非流式输出)。
     *
     * 字段默认 false, 但**应用层当前恒传 true** (`AIChatManager.ASR_SERVER_ENDPOINT`) —— 实测
     * (2026-09-16) 这条路已生效, 且是本地 VAD 在噪声环境下失手时的第二道保险, 不能只在 Debug 开。
     *
     * 为什么必须换端点: 把线上日志里 5010 条响应全枚举过 —— `_nostream` 上非 final 响应的
     * `result.text` 只在收尾(last=true 之后)那两百多条里非空、`utterances` 只出现在
     * `audio_info.duration >= 19640ms` 的收尾 212 条里、请求带了 `vad_signal: true` 也从未回过
     * `vad` 字段 —— 该端点**服务端 VAD 实际不存在**, 拿不到任何实时信号。
     *
     * ⚠️ 两条路的实测分工 (2026-09-16):
     * - 本地 VAD 更快 (实测比服务端早约 1.7s 收尾), 但在噪声下不一定触发 (SNR ≈10dB 时释放帧
     *   `ratio` 只剩 3% 余量);
     * - 服务端这条的延迟 = [asrUtteranceSilenceMillis] ÷ 服务端吞吐 —— 实测服务端只有 0.5~0.6× 实时,
     *   即服务端的 1200ms 静音要花约 2.2s 墙上时钟, 且轮次越长落后越多。
     */
    val asrServerEndpoint: Boolean = false,
    /**
     * 服务端逐句时间轴的句尾静音时长 (毫秒), 仅 [asrServerEndpoint] = true 时生效
     *
     * 判据是 `服务端已处理时长(audio_info.duration) - 最后一句 end_time` —— **两个都取服务端读数**,
     * 不能用 App 的 `listenedMillis` 代替 (差着一个约 500ms 的管道延迟, 混用会在长句中间就切)。
     * 取值要大于句中自然停顿, 否则会把一句话切两段。
     */
    val asrUtteranceSilenceMillis: Int = 1200,
    /**
     * 是否启用本地 VAD 参与端点判定
     *
     * 端点从来不可能只靠服务端: 实测 `bigmodel_nostream` 这个 ASR 端点本身不做服务端 VAD ——
     * 即使下发了 `vad_signal` / `start_silence_time` / `vad_silence_time`, 服务端全程(20 秒)
     * 一次端点都没给, 只有收到 `last=true` 才吐最终结果。设备端 VAD 同样不触发。
     * 两个都不端点时, 本地若也不判, 就只能靠 [maxListenMillis] 硬等 ——
     * 实测出现过「用户 2.5s 就说完、干等到 20s 才收尾, 整轮 26s」, 用户体验完全不可用。
     *
     * 实现见 [com.jieli.ai.glasses.tool.ai.doubao.chat.vad.WebRtcVad]: WebRTC VAD (Google GMM)
     * + 自适应增益归一化 (本链路解码后 PCM 只有 -64dBFS 量级, 不放大 VAD 判不出来)。
     */
    val useLocalVad: Boolean = true,
    /**
     * 本地 VAD 连续有声达到该时长才算「用户开口」(毫秒)
     *
     * 开口去抖, 防止一声咔哒就 enterSpeech。取值要明显小于正常语句时长。
     */
    val vadSpeechOnsetMillis: Int = 300,
    /**
     * 本地 VAD 句尾静音时长 (毫秒), 即「说完之后多久触发端点」
     *
     * 同时下发给 ASR 服务端作 `vad_silence_time` (仅 [useClientVad] = true 时; 实测该端点不生效)。
     *
     * 1000 → 600 (2026-09-10): 用户反馈整轮还是偏慢。这个值直接决定「说完到端点」的延迟,
     * 每轮都要等一次。600ms 高于常用短指令的句中自然停顿, 但如果你说话习惯句间停顿较长,
     * 出现「一句话被切成两段」, 就把它调回 800~1000。
     */
    val vadSilenceMillis: Int = 1000,
    /**
     * 录音起始的静默窗口 (毫秒), 该窗口内不喂本地 VAD
     *
     * 设备开麦瞬间有一段高能量瞬态 (AGC 爬升/电路冲击), 会把 VAD 误判成「已开口」。
     * 一旦瞬态后隔了超过 [vadSilenceMillis] 才真正开口, VAD 就会在用户说话前提前端点 ——
     * 实测日志里 VAD 在 260ms 就报 onset, 而 ASR 给出的真实语音区间是 880~2320ms。
     *
     * 300 → 1500 (2026-10-13): 用 `AsrAudioDumper` 落盘的 WAV 逐 20ms 帧量了瞬态包络, 300ms 不够 ——
     * 瞬态从录音起始 ~260ms 起, 峰值帧 RMS 660~1730, 落到 -38dBFS 以下的时刻是
     * **520 / 540 / 760 / 940ms** (四个样本, 成功轮与失败轮都有同样的瞬态)。
     * 300ms 的跳过窗正好把 VAD 的起点切在瞬态上升段中间, 必然 latch → 追问轮大量空识别。
     * 取 1500ms: 覆盖实测最坏值(940ms)并留足余量应对不同固件/不同瞬态长度。
     *
     * **代价 = 盲区**: 这 1.5s 内本地 VAD 不工作, 期间开口只能靠云端 VAD(服务端 utterances 时间轴 +
     * [asrUtteranceSilenceMillis])收尾 —— 接得住, 但比本地 VAD 晚 1~2s。实测用户开口延迟 1.6~7.7s,
     * 所以盲区里落进的应答很少, 但仍存在; 想再压小就往下调(实测最坏 940ms, 1s 也够)。
     *
     * 注意: 本窗口**只影响开口判定, 不影响端点时机**(端点由句尾静音决定), 也**不丢音频** ——
     * 上行照常全程上送 ASR。用户在这 1.5s 内就把话说完的极端情况会退化到
     * [vadOnsetWaitExtraMillis] 那条窗口收尾, 文本仍由 ASR 正常给出, 只是慢一点。
     */
    val vadSkipStartMillis: Int = 1500,
    /**
     * 本地 VAD 前置静音等待时长 (毫秒) —— 端点最早只能在累计够该时长的音频之后报出
     *
     * 对应豆包 VAD 的「前置静音等待时间」(`start_silence_time`) 语义, 但作用不同: 服务端那个
     * 是「多久没开口就放弃」, 这个是「多久之内**不许**报出端点」。要防的是一条很常见的误掐路径:
     * 用户开口慢(思考/清嗓), 而开麦后的噪声/瞬态被 VAD 锁存成「已开口」, 接着一句没说的静音就
     * 凑满了 [vadSilenceMillis] → 端点提前触发, 用户还没开口就被掐断。
     *
     * 窗口内的端点不是丢弃而是挂起: 窗口内又出现语音 → 撤销(前面那次是误判), 本轮继续;
     * 窗口结束仍是静音 → 补报端点(那次多半是瞬态, 用户确实没说话)。所以窗口不会吞掉短句,
     * 只会把「自然端点落在窗口内的短句」推迟到窗口结束 —— 这是本项唯一代价, 取值越大多等越久。
     *
     * 计时起点是本地 VAD 开始喂帧处, 比录音起点晚 [vadSkipStartMillis]。
     * 取值建议 >= 2000 (盖住 300ms 开口去抖 + 1s 句尾静音 + 瞬态余波), 且 < [asrStartSilenceMillis],
     * 否则「一声都没检测到」的收尾会先于本窗口生效, 本项形同虚设。
     */
    val vadPreSilenceMillis: Int = 3000,
    /**
     * 本地 VAD 能量释放兜底的判据时长 (毫秒), 0 = 关闭该兜底
     *
     * WebRTC VAD 的 `isSpeech()` 是**锁存**语义: 进入语音后必须连续 [vadSilenceMillis] 帧被判成
     * 非语音才会翻回 false。2026-09-16 实测在上行底噪抬高后的链路上该条件永远凑不齐 —— 5 轮全部
     * 靠 [maxListenMillis] 20s 兜底, 而 ASR 服务端返回的逐句时间轴显示那几轮用户只说了 1.1~1.4s。
     * 也就是说「开口判得准、句尾判不出」, 且 latched 之后没有任何退路。
     *
     * 开启后由 [com.jieli.ai.glasses.tool.ai.doubao.chat.vad.EnergyReleaseDetector] 提供第二条
     * 句尾判据: 连续这么多毫秒「帧能量已回落到环境水平」(近端/远端能量比 < [vadReleaseRatio])
     * 就报端点。与 GMM 那条路是 **OR** 关系, 只会让端点更早, 不会更晚。
     *
     * 取值: 该判据本身自带约 0.3~0.5s 的收敛延迟 (远端跟踪器落回环境电平所需),
     * 所以这里可以取得比 [vadSilenceMillis] 略短; 取 0 则完全退回旧行为。
     */
    val vadReleaseMillis: Int = 1200,
    /**
     * 能量释放兜底的安静比例门限
     *
     * 当前帧 RMS 低于「本轮语音电平」(快升慢降的峰值保持器) 的该比例即认为这一帧不是语音。
     * 0.30 ≈ 低于说话时 10.5dB。**必须用当前链路实测的音频标定** —— 标定口径见
     * [com.jieli.ai.glasses.tool.ai.doubao.chat.vad.EnergyReleaseDetector] 的类注释。
     * 调小 = 更保守 (更慢、更难误掐), 调大 = 更快 (更易掐断)。
     */
    val vadReleaseQuietRatio: Double = 0.30,
    /**
     * 单轮最长**说话**时长 (毫秒) - 纯计时安全上限
     *
     * VAD / 设备端 / 服务端都失效时的最后兜底, 防止拾音一直不结束、ASR 按 duration 空转计费。
     * 正常路径由 [vadSilenceMillis] 在一句话说完后 1s 左右收尾, 走不到这里。
     *
     * **锚点是开口时刻**(尚未开口时退回录音起始): 开口前的等待(跳过瞬态 + 放弃窗口)不该吃掉说话预算,
     * 否则用户 7.5s 才开口就只剩 12.5s 可说了。所以本值衡量的是「实打实说了多久」。
     *
     * 20s 连续说话 ≈ 100+ 字, 且 [vadSilenceMillis] 会在任何自然停顿处收尾, 正常对话到不了;
     * 真到这一步说明用户在一口气长说, 会截断尾巴(ASR 只拿到已上送的部分)。要更宽松就调大本值。
     */
    val maxListenMillis: Int = 20000,
    /**
     * 开口等待窗口在服务端首部静音之上的宽限 (毫秒)
     *
     * 本轮允许「一声都没开口」的最长时间 = [asrStartSilenceMillis] + 本值(默认 5s + 3s = 8s):
     * 服务端自己的 `start_silence_time` 到期后会收口, 本值给它留 3s 余量, 避免 App 比服务端先放弃。
     *
     * **锚点是录音起始, 不是开口** —— 追问轮里这个窗口大部分被"用户消化 AI 应答"占掉, 所以它只能
     * 用来兜底"用户确实没说话", 不能拿来当"用户说得慢"的判据。真正的开口判据在本地 VAD 的
     * 连续帧确认(见 [vadSpeechOnsetMillis])。
     */
    val vadOnsetWaitExtraMillis: Int = 3000,
    /**
     * ASR 服务端 VAD 首部静音时长 (毫秒) —— 等待用户开口的最长时间
     *
     * 下发给服务端 `start_silence_time` (仅 [useClientVad] = true 时), 取值需在 1000~60000 之间。
     *
     * 2026-09-10 补充: 该参数下发给 `bigmodel_nostream` 后实测**不生效**(服务端不做端点),
     * 所以它同时被本地 VAD 复用为「用户压根没开口」的等待上限 ——
     * [com.jieli.ai.glasses.tool.ai.doubao.chat.vad.LocalVad.hasSpeech] 为 false(一声都没检测到)
     * 且已等满该时长时收尾, 避免空轮次一直占着麦克风。
     *
     * 只有在「完全没检测到语音」时才用它, 所以放宽/收紧都不会截断用户的话。
     */
    val asrStartSilenceMillis: Int = 5000,
    /**
     * 是否把送 ASR 的 PCM 原样落盘为 WAV (排查用)
     *
     * 服务端返回 `text=""` 时日志只能证明「送达了 N 秒音频」, 区分不了「人声太轻 / 录到的是噪声
     * 或上一轮 TTS 残留 / 解码数据错位」——必须拿到 PCM 才能判。开启后每轮落一个
     * `Android/data/<包名>/files/asr_dump/asr_s<会话ID>_r<轮次ID>_<时间戳>.wav`,
     * 内容与上送字节完全一致 —— 即设备解码后的原始 PCM (含端点时补的静音包), 不含
     * [com.jieli.ai.glasses.tool.ai.doubao.chat.vad.GainNormalizer] 那份 VAD 专用增益(它只作用于副本)。
     * dump 的意义就在于「等于 ASR 实际收到的字节」, 所以上行链路上不做任何增益。
     *
     * 默认只在 Debug 包开启; 排查完记得关掉, 否则每轮都会写磁盘。
     */
    val dumpAsrAudio: Boolean = BuildConfig.DEBUG,
    /**
     * 是否需要 TTS 合成
     * true: 逐句合成并通过 onTtsAudio 回调
     * false: 仅返回文本 (onAnswerDelta / onAnswer)
     */
    val needTts: Boolean = true,
    /**
     * 是否内部播放 TTS 音频
     * true: 边合成边播放, 并回调 PCM 数据
     * false: 仅合成并回调 PCM 数据, 由外部自行播放
     */
    val playTts: Boolean = true
)

/**
 * ChatToolResult - 工具执行结果
 */
data class ChatToolResult(
    /**
     * 工具结果: 回填 LLM 的 JSON 字符串, 或 isFinal=true 时的最终回答文本
     */
    val content: String,
    /**
     * 是否直接作为最终回答 (true: 不再调用 LLM, 直接用 content 播报)
     */
    val isFinal: Boolean = false,
    /**
     * 落库用结果 (为空时落库 [content])
     *
     * 与 [content] 共存的原因: isFinal=true 时 content 是**给用户听的文本**, 而记录里要存的是
     * **结构化结果** —— 拍照识图两者不同 (content=识图答案, fcResult={"imagePath","imageResult"}),
     * 记录列表与删会话清理都按 fcResult.imagePath 取图 (见 AIChatRecordItem / ChatRepository)。
     * 非 final 时通常不传, content 本身就是结构化 JSON。
     */
    val fcResult: String? = null
) {
    companion object {
        /**
         * 构建成功结果 (isFinal=false, 回填 LLM)
         *
         * @param data 成功数据 (JSON 字符串, 直接内嵌)
         */
        fun success(data: String = "{}"): ChatToolResult =
            ChatToolResult("{\"success\":true,\"data\":$data}")

        /**
         * 构建「直接播报」的成功结果 (isFinal=true: 播报 [message], 不再多跑一轮 LLM)
         *
         * 与 [failure] 成对: **凡是 isFinal 的结果都要带上结构化 `fcResult`** —— 只落一句播报话术的话,
         * 复盘对话记录时分不出这次工具调用到底成功没有(记录里 `fcResult` 会退化成 `content`)。
         * 失败侧由 [failure] 落 `{"success":false,"error","message"}`, 这里落
         * `{"success":true,"data":{...}}`。
         *
         * @param message 播报话术 —— 会**原样作为 TTS 播报内容**, 必须是能念出来的口语短句
         * @param data 结构化结果 (JSON 对象字符串, 如 `{"action":"start_recording"}`), 内嵌到 `data` 字段
         * @param fcResult 落库用结果, 需要**扁平结构**时传 (如拍照识图要把 `imagePath` 放在根上,
         *                 记录列表与删图逻辑才取得到); 为空时用上面的默认结构
         */
        fun successFinal(message: String, data: String = "{}", fcResult: String? = null): ChatToolResult =
            ChatToolResult(message, isFinal = true, fcResult = fcResult ?: "{\"success\":true,\"data\":$data}")

        /**
         * 构建失败结果 (isFinal=true: **直接播报失败话术**, 不再多跑一轮 LLM)
         *
         * @param code 错误码 (仅落库/日志用, 不播报)
         * @param message 失败话术 —— 会**原样作为 TTS 播报内容**, 必须是能念出来的口语短句
         * @param fcResult 落库用结果, 为空时落库上面那段错误 JSON (见 [ChatToolResult.fcResult])
         */
        fun failure(code: String, message: String, fcResult: String? = null): ChatToolResult {
            val errorJson =
                "{\"success\":false,\"error\":\"${escape(code)}\",\"message\":\"${escape(message)}\"}"
            // isFinal=true: 失败同样省掉一轮 LLM —— 话术由调用方给定, 比再问一次模型更可控也更快
            return ChatToolResult(message, isFinal = true, fcResult = fcResult ?: errorJson)
        }

        private fun escape(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")
    }
}

/**
 * ChatToolHandler - 工具执行器
 */
fun interface ChatToolHandler {
    /**
     * 执行工具
     *
     * @param name 工具名称
     * @param arguments 工具入参 (JSON 字符串)
     * @return 工具执行结果
     */
    fun execute(name: String, arguments: String): ChatToolResult
}

/**
 * OnChatClientCallback - 对话结果回调
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 所有回调统一运行在主线程, 可直接更新 UI
 */
interface OnChatClientCallback {
    /**
     * 对话开始 (ASR 开始监听)
     */
    fun onStart()

    /**
     * ASR 识别文本
     *
     * @param text 识别文本 (非最终结果为增量累积文本)
     * @param isFinal 是否为最终结果 (端点检测完成)
     */
    fun onAsrText(text: String, isFinal: Boolean)

    /**
     * 回复文本流式增量 (含 Function Calling 过程中的安抚语)
     */
    fun onAnswerDelta(text: String)

    /**
     * 完整回复结果 (Function Calling 已解析完成)
     */
    fun onAnswer(result: ChatLlmResult)

    /**
     * 合成语音 PCM 数据 (16k/mono/16bit), 用于播放或存档
     */
    fun onTtsAudio(pcm: ByteArray)

    /**
     * 合成过程中的 PCM 分片 (16k/mono/16bit), 边合成边回调.
     *
     * 仅在本端不播放、需要把 TTS 下发给设备时触发 ([ChatClientConfig.playTts] = false);
     * 供上层做流式编码, 不必等整句合成完成.
     *
     * @param seq 句序号 (同一轮内单调递增), 用于区分「哪一句」的分片 ——
     *            同一会话跨轮时 sessionID 不变, 只能靠本序号避免把上一轮的收尾打到这一轮
     * @param pcm 本片 PCM, 长度由服务端 WS 帧决定, 不保证编码帧对齐
     */
    fun onTtsAudioChunk(seq: Int, pcm: ByteArray) {
    }

    /**
     * 本句 TTS 结束 (成功/失败都会回调), 用于收尾流式编码会话.
     *
     * 与 [onTtsAudioChunk] 配对: 收到本回调即表示该 [seq] 不会再有新分片,
     * 应 flush 编码器中的残余尾片.
     *
     * @param seq 句序号, 与 [onTtsAudioChunk] 一致
     */
    fun onTtsAudioFinished(seq: Int) {
    }

    /**
     * LLM 阶段开始 (每次调用大模型前, 含 Function Calling 的追问轮)
     *
     * 上层据此与设备同步「云端开始处理」: 设备进入 PROCESSING 并取消等待看门狗。
     * 与 [onLlmStageEnd] 成对 —— 中间没有 END 就再发 START, 设备会回「操作进行中」把整轮判失败。
     */
    fun onLlmStageStart() {
    }

    /**
     * LLM 阶段结束 (模型返回; 返回 tool_calls 与返回最终答案都算结束)
     */
    fun onLlmStageEnd() {
    }

    /**
     * 单次工具执行结束 (本轮 FC 里每个工具各回调一次)
     *
     * 只有耗时工具 (联网搜索/拍照等) 才会在 [onLlmStageEnd] 之后另开一段「工具执行中」并声明自己的
     * 超时预算, 本回调用于把它收口; 该工具没开过这段时上层应忽略 (见上层 notifyCloudProcessingEnd
     * 的幂等实现)。一个 FC 轮里有多个耗时工具时各自 START/END 成对 —— 后一个的预算不会被前一个吞掉。
     */
    fun onToolStageEnd() {
    }

    /**
     * 对话结束
     *
     * @param code 结果码, ErrorCode.ERR_NONE 表示成功
     * @param message 描述信息
     * @param keepConversation 本轮结束后是否保持会话继续对话
     *                         (true: 期望用户继续追问; false: 答完即止)
     */
    fun onStop(code: Int, message: String?, keepConversation: Boolean)
}

/**
 * ChatClient - 语音对话编排器
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 串联 ASR → LLM(流式 SSE + FC) → TTS 的完整对话管线 (方案C M1/M2/M3)
 *       端点检测: 主通道是本地 VAD ([LocalVad]/[WebRtcVad]); 设备端 VAD 命令 → [finishAudio]
 *       与 [ChatClientConfig.maxListenMillis] 计时上限作兜底。ASR 服务端 VAD 实测不生效
 *       全双工打断 (M6) 尚未实现
 */
class ChatClient(val config: ChatClientConfig) {

    companion object {
        private const val TAG = "ChatClient"

        /**
         * 应答失败时的兜底回答
         */
        private const val FALLBACK_ANSWER = "小主人，我暂时还理解不了呢"

        /**
         * 追问轮没听清时的应答
         *
         * 与 [FALLBACK_ANSWER] 区分开: 「没听清」是让用户重说, 「理解不了」是这轮到此为止 ——
         * 两者的话术与后续动作(是否继续听)都不同, 不能共用一句。
         */
        private const val RETRY_ANSWER = "不好意思，我没听清，请再说一遍哦。"

        /**
         * 网络类失败时的应答
         *
         * 与前两句都不同: 既不是「没听清」(用户说了但没识别到), 也不是「理解不了」(模型答不上来),
         * 而是**链路根本不通**。这时让用户重说没有意义, 得让他知道是网络问题并稍后再试 —— 否则
         * 用户只会听到「我理解不了」而完全不知道发生了什么(实测网络中断时反复触发)。
         *
         * 注意: TTS 走云端合成, **完全断网时这句也播不出来**(见 [handleNetworkFailure])。它服务的是
         * 「链路抖动/部分不可达」这类 TTS 仍能工作的场景; 彻底断网由 AIChatManager 的手机提示兜底。
         */
        private const val NETWORK_ANSWER = "网络好像不太顺畅，等会儿再问我吧。"

        /**
         * 连续网络失败的重试上限
         *
         * 网络类失败**保持会话**让用户重试(见 [llmCallback]), 但不能无限保持: 网络长时间不通时
         * 用户会被困在一个「每次都只回一句网络提示」的会话里。连续失败超过本值就正常收尾退出,
         * 与 [MAX_BLANK_RETRY] 同一套思路。
         */
        private const val MAX_NETWORK_RETRY = 2

        /**
         * 连续空识别的重试上限 (追问轮专用)
         *
         * 超过就退回「道歉 + 正常收尾」, 避免用户一直不说话导致无限重试占着麦克风与 ASR 连接。
         * 设备侧 timeout(5s) 的空闲超时是第二道兜底。
         */
        private const val MAX_BLANK_RETRY = 2

        /**
         * 本轮 Function Calling 的轮次上限
         *
         * 模型每多要一轮工具, 就要多跑一次 LLM + 一次工具(拍照 40s / 联网搜索 20s / 识图 15s 都可能),
         * 而工具失败时回给模型的是 `{"error":...}`(非 final), 模型完全可以换个说法反复重试同一个失败工具 ——
         * 整轮会一直占着设备、ASR 连接与计费额度, 最后由 SDK 看门狗超时把这一轮判失败。
         * 正常流程 1~2 轮(拍照 → 回答)就结束了, 5 轮足够宽松。
         */
        private const val MAX_FC_ROUNDS = 5

        /**
         * 双向流式 ASR 地址 (边录边出增量文本与 utterances)
         *
         * 仅 [ChatClientConfig.asrServerEndpoint] = true 时使用; 默认地址见
         * [com.jieli.ai.glasses.tool.ai.doubao.recognition.AudioStreamRecognition] 的 `wsUrl` 字段。
         */
        private const val ASR_WS_URL_BIDIRECTIONAL =
            "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel"

        /**
         * 控制标签: 需要用户继续补充 (与 ChatPrompts.SYSTEM_PROMPT 约定一致, 附加在回答末尾)
         *
         * 字面量取自 [ChatRecord.REPLY_TAG_KEEP]: 同一份取值还要落库(`ChatRecord.replyTag`)供跨会话
         * 回灌历史判断"上一个自然收尾点", 两处必须一致, 所以只定义一次。
         */
        const val TURN_TOKEN_KEEP = ChatRecord.REPLY_TAG_KEEP

        /**
         * 控制标签: 回答已完整, 无需用户继续 (同上, 取自 [ChatRecord.REPLY_TAG_END])
         */
        const val TURN_TOKEN_END = ChatRecord.REPLY_TAG_END

        /**
         * 图片问答写入对话历史时的提问前缀（标记这轮提问是"拍着照片问的"）
         */
        private const val IMAGE_TURN_PREFIX = "[用户拍照并提问] "

        /**
         * 追问判定兜底: 句首追问词
         */
        private val ASK_PREFIXES = listOf(
            "请问", "请告诉我", "请补充", "您想", "能否", "能不能", "是不是"
        )

        /**
         * 追问判定兜底: 句内追问短语
         */
        private val ASK_PHRASES = listOf(
            "哪个", "哪一", "多少", "几点", "什么时候", "什么时间"
        )

        /**
         * 「当前时间」system 消息的前缀 (每轮刷新时用它定位历史里那条消息)
         */
        private const val TIME_MESSAGE_PREFIX = "当前时间："

        /**
         * 空闲阶段
         */
        private const val PHASE_IDLE = 0

        /**
         * ASR 拾音识别阶段
         */
        private const val PHASE_ASR = 1

        /**
         * LLM 流式应答阶段
         */
        private const val PHASE_LLM = 2

        /**
         * Function Calling 执行阶段 (不允许打断)
         */
        private const val PHASE_FC = 3

        /**
         * 已有完整问答 (含 TTS 播放中)
         */
        private const val PHASE_ANSWERED = 4

        /**
         * 图片理解阶段
         */
        private const val PHASE_IMAGE = 5

        /**
         * TTS 单句合成超时 (秒)
         */
        private const val TTS_TIMEOUT_SEC = 30L

        /**
         * 端点结束标记静音帧字节数 (~10ms @ 16k 16bit mono)
         */
        private const val SILENCE_CHUNK_SIZE = 320

        /**
         * PCM 字节速率 (16k 16bit mono = 32000 字节/秒)
         */
        private const val BYTES_PER_SECOND = 32000

        /**
         * 句子结束标点
         */
        private val SENTENCE_END = setOf('。', '！', '？', '!', '?', '；', ';', '…', '\n')

        /**
         * 多轮时等待上一轮本地 TTS 播完再宣告本轮结束的最长时间 (毫秒)
         *
         * 正常路径由 [TtsStreamPlayer.onPlayCompleted] 提前唤醒, 这里只是兜底
         * (播放线程异常/AudioTrack 创建失败等), 故取值宽松。
         */
        private const val TTS_DRAIN_WAIT_TIMEOUT_MS = 8000L
    }

    /**
     * 流式语音识别
     */
    private val asr = AudioStreamRecognition()

    /**
     * 大模型对话
     */
    private val llm = ChatLlm()

    /**
     * 图片理解
     */
    private val imageUnderstanding = ImageUnderstanding()

    /**
     * 语音合成 (单实例, 由 ttsExecutor 串行调度)
     */
    private val tts = TtsGenerator()

    /**
     * 流式播放器 (边合成边播放, 句间流水线)
     */
    private val streamPlayer = TtsStreamPlayer()

    /**
     * TTS 串行线程池
     */
    private val ttsExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    /**
     * 主线程 Handler (统一对外回调线程)
     */
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * 工作状态
     */
    private val workState = StateResult<Wrapper>(AIConfig.OP_CHAT)

    /**
     * 对话历史 (system/user/assistant/tool)
     */
    private val messages = mutableListOf<ChatMessage>()

    /**
     * 回复文本累积缓冲 (仅在 ChatLlm 工作线程访问)
     */
    private val answerBuffer = StringBuilder()

    /**
     * 是否处于拾音监听阶段
     */
    @Volatile
    private var listening = false

    /**
     * 待处理的工具调用 (FC 循环, 仅在 ChatLlm 工作线程访问)
     */
    private var pendingToolCalls: List<ToolCall>? = null

    /**
     * 待回填的 assistant 消息 (含 tool_calls)
     */
    private var pendingAssistantMessage: ChatMessage? = null

    /**
     * 本轮已接收的音频时长 (毫秒), 用于计时类的收尾兜底
     */
    @Volatile
    private var listenedMillis = 0L

    /**
     * 本轮检测到开口的时刻 (毫秒, 相对录音起始); 0 = 尚未开口
     *
     * 拾音计时上限 [ChatClientConfig.maxListenMillis] 按它起算, 不按录音起始 —— 否则开口前的等待
     * (跳过瞬态的 [ChatClientConfig.vadSkipStartMillis] + 放弃窗口) 会白吃掉说话预算:
     * 用户 7.5s 才开口时, 按录音起始算就只剩 12.5s 可说了。
     * 未开口时退回按录音起始算, 保证「VAD 完全失效」时仍有硬上限兜底。
     */
    @Volatile
    private var speechOnsetMillis = 0L

    /**
     * 本地 VAD ([ChatClientConfig.useLocalVad] = true 时创建, 跨轮复用)
     *
     * 未创建/创建失败时为 null, 此时端点只剩设备端 VAD 与计时兜底。
     */
    @Volatile
    private var localVad: LocalVad? = null

    /**
     * 服务端逐句时间轴里「最后一句的结束时刻」(毫秒, 相对本轮音频起点), -1 = 本轮还没有任何一句
     *
     * 与 [serverAudioDurationMs] 同一时基 (都是服务端的音频时钟), 所以「说完之后过了多久」=
     * `serverAudioDurationMs - 本值`。**两个都取服务端读数, 不能混用 [listenedMillis]** —— 原因见
     * [serverAudioDurationMs] 的注释。
     *
     * 在 ASR 回调线程(主线程)写、在 ASR 工作线程的 [writeAudio] 里读, 故为 volatile。
     * 仅 [ChatClientConfig.asrServerEndpoint] = true 时会被更新。
     */
    @Volatile
    private var serverUtteranceEndMs = -1L

    /**
     * 服务端「已处理到哪一毫秒」(`audio_info.duration`), 0 = 还没收到有效值
     *
     * **这是端点判定的时基, 不能用 [listenedMillis] 代替。** 两者差着一个约 500ms 的管道延迟
     * (网络 + 服务端处理), 而 `utterances[].end_time` 走的是服务端时钟:
     * 实测 (2026-09-16 14:05) 把 `listenedMillis` 当"现在"去减 `end_time`, 等于把服务端的处理延迟
     * 当成了「用户已经安静了这么久」—— 3 轮长句都在用户还在说的时候被切掉
     * (识别结果分别是「我想设置。」「我想设置下午。」「文中。」)。
     * 同一份日志里服务端自己的读数: 墙上时钟 2135ms 时 duration 才 1480ms、end_time 停在 1011ms,
     * 即服务端看来只安静了 469ms, 远没到 [ChatClientConfig.asrUtteranceSilenceMillis]。
     */
    @Volatile
    private var serverAudioDurationMs = 0L

    /**
     * 送 ASR 的 PCM 落盘器 (仅 [ChatClientConfig.dumpAsrAudio] = true 时创建)
     *
     * 每轮 [start] 时开一个新文件, 端点触发/打断/释放时收尾。
     */
    private val asrDumper: AsrAudioDumper? =
        if (config.dumpAsrAudio) AsrAudioDumper() else null

    /**
     * 本轮观测到的最大采样幅度 (峰值, 仅用于日志)
     */
    @Volatile
    private var peakAmplitude = 0

    /**
     * 本轮已统计样本的平方和与样本数 (仅用于日志, 算 RMS/dBFS)
     */
    @Volatile
    private var sumSquares = 0.0

    @Volatile
    private var sampleCount = 0L

    /**
     * 端点是否已触发 (防止客户端 VAD 与外部 finishAudio 重复触发)
     */
    @Volatile
    private var endpointTriggered = false

    /**
     * 上行音频与端点末包的发送锁 ([writeAudio] ↔ [triggerEndpoint])
     *
     * 两者可能来自不同线程: 音频在解码回调线程([AIChatManager.decoderCallback]), 设备端 VAD 报的末包
     * 在主线程。只靠 [endpointTriggered] 这种"先判后做"的标志挡不住插队 —— 本片已经判过"未端点"、
     * 还没交给 ASR 时被主线程插进末包, 上送顺序就变成「末包 → 尾音」: 服务端按负序号收尾后不再接受
     * 音频, 这段尾音被整个吃掉(听感上是话尾少字)。
     *
     * 锁只覆盖「判标志 + 交 ASR」这一步: [asr.sendAudio] 自身按调用顺序入队(单线程池/暂存列表),
     * 拿锁即可保证末包之后不再有音频包; 落盘等耗时动作一律留在锁外。
     */
    private val uplinkLock = Any()

    /**
     * 本轮是否已给出最终回答 (正常回答或兜底回答)
     *
     * LLM 失败时可能先后收到多次 `callbackStop` (实测 `12313 User cancels` 之后紧跟
     * `4113 StreamReset`), 每次都会走 [handleAnswerFailed] —— 没有这个守卫就会重复回调
     * onAnswer / 重复落库两条一模一样的兜底记录。
     */
    @Volatile
    private var answerFinalized = false

    /**
     * 上一轮的收尾结论 (是否保持会话), 由 [finishTurn] 记录
     *
     * **故意不在 [start] 里重置** —— 它要跨轮把上一轮的结论带进来: 空识别时据此判断「本轮是不是
     * 在回答上一轮的提问」。上一轮是追问(keep=true)而本轮一个字都没识别到时, 直接道歉并退出会话
     * 会让用户「刚被问的问题无处回答」, 应改为提示重说 + 保持会话。
     */
    private var lastTurnKeepConversation = false

    /**
     * 连续空识别次数 (仅追问轮重试用, 识别成功即清零)
     */
    private var blankRetryCount = 0

    /**
     * 连续网络失败次数 (跨轮累计, 直到**真正产出一次应答**才清零)
     *
     * 与 [blankRetryCount] 分开计: 「没听清」和「网络不通」是两类完全不同的失败, 混用一个计数会
     * 让其中一类提前把重试额度耗光。
     *
     * 清零点刻意放在 [handleFinalAnswer] / [handleToolFinalAnswer] 而不是「ASR 识别成功」处:
     * 识别成功发生在 LLM 失败**之前**, 挂在它上面会让额度每轮都被重置 —— 「ASR 连得上、LLM 一直
     * 失败」这种弱网就永远数不到 [MAX_NETWORK_RETRY], 用户被困在会话里出不来。
     */
    private var networkRetryCount = 0

    /**
     * 本轮是否已落库过用户提问 (助手应答的落库前置条件)
     *
     * 用户提问是在 ASR **识别出文本之后**才落库的, 所以空识别触发的那几次兜底话术
     * ([RETRY_ANSWER] / [FALLBACK_ANSWER]) 落库后会成为「没有对应提问的助手发言」—— 用户翻记录时
     * 看到一串「不好意思，我没听清，请再说一遍哦。」却找不到自己说了什么, 非常费解。
     * 那些话术是**修复性提示语**, 不是对话轮次, 只播报不落库。
     *
     * 由 [saveUserRecord] 置位, 每轮开头清零。
     */
    @Volatile
    private var userRecordSavedThisRound = false

    /**
     * 本轮的图片路径（图片理解轮 / FC 拍照轮拿到的设备回传图），每轮开头清零
     *
     * 只有一个用途：本轮**没走到正常落库**时（识图失败 → [handleAnswerFailed] 兜底话术），
     * 也要把这张图挂进那条兜底 assistant 记录里（见 [buildImageFcResult] 的 success=false 分支）。
     * 否则这张图没有任何记录引用 —— 删会话/删记录都清不到它，也没有兜底清理，就成了永久孤儿文件。
     *
     * FC 轮已经有工具结果（[fcResults]）带着图片，只有图片理解轮会用到它。
     */
    private var roundImagePath: String? = null

    /**
     * 设备侧会话号 (由上层在会话建立时通过 [setSessionID] 注入)
     *
     * 只用于日志与 asr_dump 的文件命名 —— 和设备端日志对照时认的号就是它。
     * **不用于落库**: 设备会话号每次连接从 1 重新开始(1~255), 直接当库内归属键会让「重连后的新会话」
     * 与「上一次连接里同号的那次会话」共用一批记录(列表里同一批消息挂在两条会话卡片下, 删一条连带
     * 删另一条)。落库一律用 [recordSessionId]。
     */
    @Volatile
    private var sessionID: Int = ChatSession.INVALID_SESSION_ID

    /**
     * 库内会话唯一键 ([ChatRecord.sessionID] / [ChatSession.sessionID] 存的就是它)
     *
     * 由上层在会话建立时生成并注入(见 `AIChatManager.createDbSession`), 与设备会话号分开,
     * 保证「同一次连接内唯一、跨连接也不撞」。
     */
    @Volatile
    private var recordSessionId: Int = ChatSession.INVALID_SESSION_ID

    /**
     * 当前轮次ID ([ChatRecord.INVALID_ROUND_ID] 表示本轮未开始, 每次 [start]/
     * [startImageUnderstanding] 递增, 从1开始; 与 [ChatRecord.roundID] 绑定)
     */
    @Volatile
    private var roundID: Int = ChatRecord.INVALID_ROUND_ID

    /**
     * 本轮对话 Function Calling 工具调用 (name + arguments)
     */
    private val fcCalls = mutableListOf<ToolCall>()

    /**
     * 本轮已执行的 FC 轮次数 (每进一次 [executeToolsAndContinue] 加一, 上限见 [MAX_FC_ROUNDS])
     */
    private var fcRoundCount = 0

    /**
     * 本轮对话 Function Calling 工具执行结果 (name + result)
     */
    private val fcResults = mutableListOf<Pair<String, String>>()

    /**
     * 当前工作阶段 (用于打断判定)
     */
    @Volatile
    private var phase: Int = PHASE_IDLE

    /**
     * 是否取消后续 TTS 播报 (打断/停止时置位)
     */
    @Volatile
    private var ttsCancelled = false

    /**
     * TTS 计数与 onStop 发射锁 (TTS 合成线程与 LLM 回调线程并发访问)
     */
    private val ttsCounterLock = Any()

    /**
     * 本轮待完成的 TTS 合成任务数 (>0 表示尚有 TTS 在合成, onStop 需等其全部结束)
     */
    private var pendingTtsCount = 0

    /**
     * 句序号计数器 (每句 TTS 递增), 随 [OnChatClientCallback.onTtsAudioChunk] /
     * [OnChatClientCallback.onTtsAudioFinished] 下发给上层.
     *
     * 跨轮必须唯一: 同一会话(keepConversation)内 sessionID 不变, 上层的流式编码会话
     * 只能靠本序号区分「这一句」与「上一句」, 避免上一句迟到的收尾把新一句的编码器提前 flush.
     */
    private val ttsSeq = AtomicInteger(0)

    /**
     * 本轮结束码/描述/是否保持会话 (finishTurn 暂存, 待 TTS 全部结束后经 onStop 回调)
     */
    private var pendingStopCode: Int = ErrorCode.ERR_NONE
    private var pendingStopMessage: String? = null
    private var pendingKeepConversation: Boolean = false

    /**
     * 本轮 onStop 是否已回调 (防止重复回调)
     */
    private var stopEmitted = false

    /**
     * 本轮 onStop 是否因「等待本地 TTS 播完」而推迟
     */
    @Volatile
    private var waitingPlaybackDrain = false

    /**
     * 等待本地 TTS 播完的超时兜底任务
     */
    private val playbackDrainTimeoutTask = Runnable {
        if (!waitingPlaybackDrain) return@Runnable
        JL_Log.w(
            TAG, "maybeEmitRoundStop",
            "wait local TTS drain timeout(${TTS_DRAIN_WAIT_TIMEOUT_MS}ms), emit round stop anyway." +
                    " playing=${streamPlayer.isPlaying}"
        )
        // 兜底必须直接宣告本轮结束: 若此处重入 [maybeEmitRoundStop], isPlaying 仍为 true 会再次走
        // defer 分支并重新上弦, 兜底形同虚设 —— 播放器一旦卡在 isPlaying=true, 本轮永远收不了尾。
        emitRoundStop("playbackDrainTimeout")
    }

    /**
     * 是否已释放 (release 后不可再使用)
     */
    @Volatile
    private var released = false

    /**
     * 本轮对话开始时间戳 (毫秒)
     */
    private var turnStartTime = 0L

    /**
     * 当前阶段开始时间戳 (毫秒)
     */
    private var phaseStartTime = 0L

    init {
        asr.setApiKey(config.asrApiKey)
        // TTS 与 ASR 共用同一 openspeech 语音侧 Key
        tts.setApiKey(config.asrApiKey)
        config.asrResourceId?.takeIf { it.isNotEmpty() }?.let { asr.setResourceId(it) }
        // 双向流式端点才会在录音过程中回增量文本/utterances (见 ChatClientConfig.asrServerEndpoint)
        if (config.asrServerEndpoint) asr.setWsUrl(ASR_WS_URL_BIDIRECTIONAL)
        streamPlayer.preemptHook = { AudioPlayer.getInstance().stop() }
        // 本地外放播完 → 唤醒被推迟的本轮结束(多轮场景, 见 maybeEmitRoundStop)
        streamPlayer.onPlayCompleted = {
            if (waitingPlaybackDrain) {
                mainHandler.post { maybeEmitRoundStop() }
            }
        }
    }

    fun isWorking(): Boolean = workState.state == StateResult.STATE_WORKING

    /**
     * 设置设备侧会话ID (由上层从设备配置中提取后调用)
     *
     * @param sessionID 设备侧会话ID
     */
    fun setSessionID(sessionID: Int) {
        this.sessionID = sessionID
    }

    /**
     * 设置库内会话唯一键 (由上层建会话时生成后调用, 见 [recordSessionId])
     */
    fun setRecordSessionId(recordSessionId: Int) {
        this.recordSessionId = recordSessionId
    }

    /**
     * 获取设备侧会话ID
     */
    fun getSessionID(): Int = sessionID

    /**
     * 获取当前轮次ID ([ChatRecord.INVALID_ROUND_ID] 表示本轮未开始)
     */
    fun getRoundID(): Int = roundID

    /**
     * 开始一轮对话 (进入拾音监听)
     *
     * @param callback 结果回调
     */
    fun start(callback: OnChatClientCallback) {
        if (released) {
            JL_Log.w(TAG, "start", "ChatClient is released.")
            callback.onStop(ErrorCode.SUB_ERR_OP_FAILED, "ChatClient is released.", false)
            return
        }
        if (isWorking()) {
            val code = ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS
            callback.onStop(code, ErrorCode.code2Msg(code), false)
            return
        }
        // 上一轮的 onStop 还欠着(本轮已 STOP, 但 onStop 可能还在等 TTS 合成/本地播完, 或被主线程队列压着):
        // 再往下走会把它的状态整体复位, 那个 onStop 就永久丢了 —— 上层靠它判定本轮收尾
        // (见 AIChatManager.handleClientRoundEnd: roundConcluded/会话退出都挂在这上面), 丢了下一次
        // start() 之前没人再喊它: 既不补开下一轮, 也不退会话。拦住本轮, 让调用方下一拍再来。
        if (hasPendingRoundStop()) {
            JL_Log.w(TAG, "start", "previous round stop is not emitted yet, refuse to start.")
            val code = ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS
            callback.onStop(code, ErrorCode.code2Msg(code), false)
            return
        }
        // Reset state so a previous turn's STOP state won't block this turn's callbacks.
        workState.state = StateResult.STATE_IDLE
        workState.data = Wrapper(callback)
        val now = System.currentTimeMillis()
        turnStartTime = now
        phaseStartTime = now
        // 新开一轮: 轮次ID递增, 本轮落库的对话记录归属该轮次
        roundID++
        // 语音轮没有图片: 清掉上一轮(可能是图片轮)留下的路径, 免得兜底记录挂上一张旧图
        roundImagePath = null
        pendingToolCalls = null
        pendingAssistantMessage = null
        peakAmplitude = 0
        listenedMillis = 0L
        speechOnsetMillis = 0L
        serverUtteranceEndMs = -1L
        serverAudioDurationMs = 0L
        userRecordSavedThisRound = false
        sumSquares = 0.0
        sampleCount = 0L
        endpointTriggered = false
        answerFinalized = false
        localVad?.reset()
        fcCalls.clear()
        fcRoundCount = 0
        fcResults.clear()
        ttsCancelled = false
        synchronized(ttsCounterLock) { stopEmitted = false }
        waitingPlaybackDrain = false
        mainHandler.removeCallbacks(playbackDrainTimeoutTask)
        // 本轮音频落盘 (仅 dumpAsrAudio 开启时有实际动作)
        asrDumper?.start(sessionID, roundID)
        // 与音频同目录的备注: 排查漏字/识别不到时, 音频只能听出「说到哪停了」, 判不出「为什么停」
        asrDumper?.note(
            "config",
            "localVad=${config.useLocalVad}, onset=${config.vadSpeechOnsetMillis}ms, " +
                    "silence=${config.vadSilenceMillis}ms, preSilence=${config.vadPreSilenceMillis}ms, " +
                    "skipStart=${config.vadSkipStartMillis}ms, startSilence=${config.asrStartSilenceMillis}ms, " +
                    "onsetWait=${config.asrStartSilenceMillis + config.vadOnsetWaitExtraMillis}ms, " +
                    "release=${config.vadReleaseMillis}ms, releaseRatio=${config.vadReleaseQuietRatio}, " +
                    "maxListen=${config.maxListenMillis}ms, " +
                    "serverEndpoint=${config.asrServerEndpoint}, " +
                    "utteranceSilence=${config.asrUtteranceSilenceMillis}ms, " +
                    "clientVad=${config.useClientVad}"
        )
        // 多轮场景必须在此打断上一轮残留的本地 TTS:
        // 新一轮会让设备重开麦克风拾音, 若上一轮应答还在播, 会被设备麦克风拾到(自激/误识别成用户说话)。
        // 调用方 AIChatManager.handleClientRoundEnd 保证本方法先于 onFinish 执行, 即"先停 TTS 再开麦"。
        streamPlayer.stop()
        if (TextUtils.isEmpty(config.asrApiKey)) {
            finishTurn(ErrorCode.SUB_ERR_PARAMETER, "ASR API Key is empty.")
            return
        }
        if (TextUtils.isEmpty(config.arkApiKey)) {
            finishTurn(ErrorCode.SUB_ERR_PARAMETER, "ARK API Key is empty.")
            return
        }
        addSystemPromptIfNeeded()
        ensureLocalVad()
        listening = true
        workState.state = StateResult.STATE_WORKING
        enterPhase(PHASE_ASR, "ASR")
        postToMain { it.onStart() }
        JL_Log.d(TAG, "start", "begin listening. messages=${messages.size}")
        asr.start(buildAsrParam(), asrCallback)
    }

    /**
     * 惰性创建本地 VAD (跨轮复用同一个 native 句柄)
     *
     * [ChatClientConfig.useLocalVad] = false 或 native 库加载失败时不创建, 端点退回
     * 设备端 VAD + 计时兜底。
     */
    private fun ensureLocalVad() {
        if (!config.useLocalVad) return
        if (localVad?.isReady == true) return
        // 上一个实例可能创建失败(engine=null), 丢掉重试
        localVad?.close()
        val vad = WebRtcVad(
            speechDurationMs = config.vadSpeechOnsetMillis,
            silenceDurationMs = config.vadSilenceMillis,
            preSilenceMs = config.vadPreSilenceMillis,
            releaseMillis = config.vadReleaseMillis,
            releaseQuietRatio = config.vadReleaseQuietRatio
        )
        vad.onSpeechStart = {
            if (speechOnsetMillis == 0L) speechOnsetMillis = listenedMillis
            JL_Log.d(TAG, "localVad", "speech onset detected. at=${listenedMillis}ms")
            asrDumper?.note("vad.onset", "at=${listenedMillis}ms")
        }
        vad.onSpeechEnd = {
            JL_Log.d(TAG, "localVad", "speech end detected. at=${listenedMillis}ms")
            asrDumper?.note("vad.end", "at=${listenedMillis}ms")
            triggerEndpoint(null, "localVad")
        }
        vad.reset()
        localVad = vad
        if (!vad.isReady) {
            JL_Log.e(TAG, "ensureLocalVad", "WebRTC VAD unavailable, fall back to timer only.")
        }
    }

    /**
     * 开始一次图片理解对话 (跳过 ASR, 直接 IMAGE_UNDERSTANDING → finish)
     *
     * @param images 待理解的图片列表
     * @param prompt 提示词 (用户想了解什么)
     * @param callback 结果回调
     */
    fun startImageUnderstanding(
        images: List<ImageInput>,
        prompt: String,
        callback: OnChatClientCallback
    ) {
        if (released) {
            JL_Log.w(TAG, "startImageUnderstanding", "ChatClient is released.")
            callback.onStop(ErrorCode.SUB_ERR_FUNC_NOT_INIT, "ChatClient is released.", false)
            return
        }
        if (isWorking()) {
            val code = ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS
            callback.onStop(code, ErrorCode.code2Msg(code), false)
            return
        }
        // 与 [start] 同一条门禁: 上一轮的 onStop 还没发出时不能开新轮 —— 下面的状态复位会把它吞掉
        if (hasPendingRoundStop()) {
            JL_Log.w(
                TAG, "startImageUnderstanding",
                "previous round stop is not emitted yet, refuse to start."
            )
            val code = ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS
            callback.onStop(code, ErrorCode.code2Msg(code), false)
            return
        }
        if (images.isEmpty()) {
            callback.onStop(ErrorCode.SUB_ERR_PARAMETER, "Images is empty.", false)
            return
        }
        if (prompt.isBlank()) {
            callback.onStop(ErrorCode.SUB_ERR_PARAMETER, "Prompt is empty.", false)
            return
        }
        if (TextUtils.isEmpty(config.arkApiKey)) {
            callback.onStop(ErrorCode.SUB_ERR_PARAMETER, "ARK API Key is empty.", false)
            return
        }
        // Reset state so a previous turn's STOP state won't block this turn's callbacks.
        workState.state = StateResult.STATE_IDLE
        workState.data = Wrapper(callback)
        val now = System.currentTimeMillis()
        turnStartTime = now
        phaseStartTime = now
        // 图片理解同样算一轮: 轮次ID递增, 本轮落库的对话记录归属该轮次
        roundID++
        // 记下本轮的图: 识图失败走兜底话术时, 这条图要挂进那条兜底记录里(见 [roundImagePath])
        roundImagePath = images.firstOrNull { !it.filePath.isNullOrEmpty() }?.filePath
        pendingToolCalls = null
        pendingAssistantMessage = null
        peakAmplitude = 0
        listenedMillis = 0L
        speechOnsetMillis = 0L
        serverUtteranceEndMs = -1L
        serverAudioDurationMs = 0L
        userRecordSavedThisRound = false
        sumSquares = 0.0
        sampleCount = 0L
        endpointTriggered = false
        answerFinalized = false
        localVad?.reset()
        fcCalls.clear()
        fcRoundCount = 0
        fcResults.clear()
        ttsCancelled = false
        synchronized(ttsCounterLock) { stopEmitted = false }
        streamPlayer.stop()
        listening = false
        workState.state = StateResult.STATE_WORKING
        enterPhase(PHASE_IMAGE, "IMAGE_UNDERSTANDING")
        postToMain { it.onStart() }
        // 先写用户提问记录 (prompt), 使用上层注入的设备会话ID与当前轮次ID
        saveUserRecord(prompt)
        val param = ImageUnderstandingParam(
            apiKey = config.arkApiKey,
            // 识图用专用快模型: 设备端 ENTER 给定了 30s 等待超时, 对话用的 pro 模型是带思考的、
            // 实测识图 30s 都没返回(见 AIConfig.ARK_IMAGE_MODEL)
            model = AIConfig.ARK_IMAGE_MODEL,
            images = images,
            prompt = prompt,
            // 复用同一套系统提示词: 其中的"末尾控制标签"(<KEEP>/<END>)同时用于图片理解,
            // 与语音轮口径一致 —— 追问与否都由 shouldKeepConversation 判定
            systemPrompt = config.systemPrompt,
            // 与语音轮同一口径关掉深度思考: 不传时由模型默认策略决定, 带思考的模型会把思考链先跑完,
            // 首包被拖后 30s 以上 → 直接撞爆设备端 AIChatConfig.timeout(见 2026-09-17 的日志)
            thinking = config.thinking
        )
        imageUnderstanding.start(param, object : OnImageUnderstandingCallback {
            override fun onStart() {}

            /**
             * 处理理解结果, 并返回「本轮结束后是否保持会话」给引擎
             *
             * 引擎不解释这个值, 只在收尾时透传给 [onStop] 的 keepConversation —— 判定口径留在本类
             * ([shouldKeepConversation]), 避免两端各判一套。
             */
            override fun onResult(result: ImageUnderstandingResult): Boolean {
                val rawContent = result.content
                // 标签约定在末尾, 故先用原文判定"是否追问", 再剥掉标签用于展示/播报/落库。
                // 图片轮只认标签(不做关键词兜底): 识图回答常带反问, 兜底会误判成"要追问"
                val keepConversation = shouldKeepConversation(rawContent, tokenOnly = true)
                val content = stripTurnToken(rawContent)
                if (content.isBlank()) {
                    // 模型只回了控制标签(或空): 与语音轮一致走兜底回答, 避免本轮没内容可播报。
                    // 兜底自己会收尾(handleAnswerFailed → finishTurn), 这里返回 keep 仅供引擎记账
                    handleAnswerFailed(ErrorCode.SUB_ERR_RESPONSE_BAD_RESULT, "Empty image answer.")
                    return keepConversation
                }
                // 记入对话历史: 追问轮是语音轮, 模型需要这次"看图得到什么"的上下文才能答上追问
                rememberImageTurn(prompt, content)
                saveImageAssistantRecord(result.copy(content = content))
                if (workState.state == StateResult.STATE_WORKING) {
                    postToMain {
                        it.onAnswer(
                            ChatLlmResult(
                                content = content,
                                toolCalls = null,
                                finishReason = result.finishReason,
                                promptTokens = result.promptTokens,
                                completionTokens = result.completionTokens,
                                totalTokens = result.totalTokens
                            )
                        )
                    }
                }
                // 判断是否 TTS 处理 (合成 + 播报识别结果)
                if (config.needTts && content.isNotBlank()) {
                    submitTts(content)
                }
                return keepConversation
            }

            override fun onStop(code: Int, message: String?, keepConversation: Boolean) {
                if (code != ErrorCode.ERR_NONE) {
                    if (isNetworkError(code)) {
                        // 网络类失败与语音轮同一口径: 带错误码收尾, 由 AIChatManager 按网络处境弹提示。
                        // 不走 [handleNetworkFailure] —— 那一轮要么重开语音轮(识图轮重开麦语义不对)、
                        // 要么依赖它内部的门禁, 而识图轮的状态机与语音轮不同, 不值得为此耦合。
                        // 本轮的图由 AIChatManager.handleClientRoundEnd(code != ERR_NONE) 的
                        // discardPendingImage 清理, 不会成为孤儿文件。
                        finishTurn(code, message)
                    } else {
                        // 非网络类失败 → 兜底回答 (内部写 assistant 兜底记录 + finishTurn)
                        handleAnswerFailed(code, message)
                    }
                    return
                }
                // keep=true: 等用户追问(设备播完 TTS 回 WAITING 后 SDK 重开麦, 走语音轮);
                // keep=false: 单轮收尾, 由 SDK 在下发队列清空后退出 AI 对话模式
                finishTurn(ErrorCode.ERR_NONE, "Success", keepConversation)
            }
        })
    }

    /**
     * 把一次图片问答写入对话历史（供后续「追问轮」使用）
     *
     * 图片本身不入历史 —— 整图 base64 会把上下文撑爆，且模型已经看过；
     * 只记「用户拍照时问的」与「看图看到的答案」，让追问（"它是什么颜色"）有上下文可依。
     */
    private fun rememberImageTurn(prompt: String, answer: String) {
        synchronized(messages) {
            messages.add(ChatMessage.user("$IMAGE_TURN_PREFIX$prompt"))
            messages.add(ChatMessage.assistant(answer))
        }
    }

    /**
     * 落盘设备推送过来的原始 OPUS（仅 [ChatClientConfig.dumpAsrAudio] = true 时生效）
     *
     * 与送 ASR 的 WAV **同名成对**（同轮、同 session、只差后缀 `.ops`），用于判断
     * 「设备推送 / BLE 传输 / 解码」哪一环有问题：WAV 是解码之后送 ASR 的字节，
     * 只能证明 App 送出去的是什么，判不出源头。
     *
     * 由上层 [AIChatManager.writeAudio] 在**解码之前**调用（设备偶发直给 PCM 时没有 OPUS，不落盘）。
     */
    fun appendUplinkOpus(data: ByteArray) {
        asrDumper?.appendOpus(data)
    }

    /**
     * 落盘这一片上行音频 (**只在真的送出去了**时调用)
     *
     * 写不进去也要留一条备注: 本类的意义是「落盘 = 送 ASR」。端点收尾与在途上送会撞上 ——
     * 某片刚交给 ASR、[triggerEndpoint] 就把 wav 收尾了, 那一片送出去了却没落盘,
     * 不记下来就会照着一段少了结尾的音频去判服务端。
     */
    private fun dumpUplinkAudio(data: ByteArray) {
        if (asrDumper?.append(data) == false) {
            asrDumper?.note(
                "wav.drop",
                "chunk sent but not dumped (wav already finalized), size=${data.size}"
            )
        }
    }

    /**
     * 写入拾音音频 (非最后一包)
     *
     * 本方法同时做两件事:
     * 1. 把**原始**音频喂给 ASR (增益归一化只作用于本地 VAD 的副本, 不改上送数据);
     * 2. 统计电平, 并在 [ChatClientConfig.useLocalVad] = true 时跑本地 VAD。
     *
     * 端点有四条收尾路径, 按优先级:
     * - 主路径: 本地 VAD 判出「说完」→ [vadSilenceMillis] 后触发端点
     *   (前置静音窗口 [vadPreSilenceMillis] 之内不认, 防止用户还没开口就被误判的瞬态切断;
     *   WebRTC GMM 锁存不放时由 [ChatClientConfig.vadReleaseMillis] 那条能量释放兜底接手);
     * - 主路径二: 服务端逐句时间轴判出「最后一句已说完」→ [ChatClientConfig.asrUtteranceSilenceMillis]
     *   后触发端点 (仅 [ChatClientConfig.asrServerEndpoint] = true, 即双向流式端点);
     * - 兜底一: 一声语音都没检测到, 且已等满 [asrStartSilenceMillis] → 收尾, 别一直占着麦克风;
     * - 兜底二: 开口后说满 [ChatClientConfig.maxListenMillis] → 强制收尾 (防 ASR 按 duration 空转计费)。
     *
     * @param data PCM/WAV 音频字节 (16k 16bit mono)
     */
    fun writeAudio(data: ByteArray) {
        if (!isWorking() || !listening || endpointTriggered || data.isEmpty()) return
        // 「判完未端点 → 交给 ASR」与端点末包互斥, 否则末包会被插到本片前面(见 [uplinkLock])
        val sent = synchronized(uplinkLock) {
            if (endpointTriggered) return
            // 上行不做任何增益: 设备解码后的 PCM 原样上送, 落盘的也就是这份原始音频 ——
            // 只有保持全链路无处理, 排查时听到的才是设备端真实采到的环境声。
            asr.sendAudio(data, false)
        }
        // 落盘只跟「真的送出去了」对齐: 建连期暂存溢出时 ASR 会丢包, 落盘照做的话
        // 「落盘 = 送 ASR」这个前提就不成立, 排查时会照着一段根本没上送的音频去判服务端
        if (sent) dumpUplinkAudio(data)
        trackLevel(data, data.size * 1000L / BYTES_PER_SECOND)

        val vad = localVad
        if (vad != null) {
            // 跳过录音起始的瞬态窗口: 开麦瞬间的高能量会把 VAD 误触发成「已开口」,
            // 若之后隔了超过句尾阈值才真开口, 就会在用户说话前提前端点 (见 vadSkipStartMillis)
            if (listenedMillis > config.vadSkipStartMillis) {
                vad.accept(data)
                if (endpointTriggered) return
            }
            // 只有 VAD 真的在跑时才用「没开口」上限收尾; VAD 不可用时 hasSpeech 恒为 false,
            // 若也照此收尾就会退化成「固定时长截断」—— 那正是要修的旧 bug。
            // 窗口 = 服务端首部静音 + 宽限(默认 5s + 3s): 服务端自己的 start_silence_time 到期会收口,
            // 这里留 3s 余量, 避免 App 比服务端先放弃。
            val onsetWaitMillis = config.asrStartSilenceMillis + config.vadOnsetWaitExtraMillis
            if (vad.isReady && !vad.hasSpeech && listenedMillis >= onsetWaitMillis) {
                JL_Log.w(
                    TAG, "writeAudio",
                    "no speech onset in ${listenedMillis}ms(>= ${onsetWaitMillis}ms), force endpoint."
                )
                triggerEndpoint(null, "noSpeech")
                return
            }
        }
        // 服务端逐句时间轴 (仅双向流式端点有): 最后一句说完到现在的时长够 [ChatClientConfig.asrUtteranceSilenceMillis]
        // 就收尾。这是「云端 VAD + 本地 VAD 双保证」里的云端那一路, 与本地 VAD 谁先满足谁触发。
        if (config.asrServerEndpoint) {
            val utteranceEnd = serverUtteranceEndMs
            // ⚠️ 时基必须是**服务端的** duration, 不能用 listenedMillis —— 差着一个约 500ms 的管道延迟,
            // 混用会把服务端处理延迟当成「用户已经安静了」, 在长句中间就切 (见 serverAudioDurationMs)
            val quietMs = serverAudioDurationMs - utteranceEnd
            if (utteranceEnd > 0 && serverAudioDurationMs > 0 &&
                quietMs >= config.asrUtteranceSilenceMillis
            ) {
                JL_Log.d(
                    TAG, "writeAudio",
                    "server utterance ended at ${utteranceEnd}ms, quiet for ${quietMs}ms " +
                            "(server clock), force endpoint."
                )
                triggerEndpoint(null, "serverUtterance(end=${utteranceEnd}ms, quiet=${quietMs}ms)")
                return
            }
        }
        // 纯计时安全上限: 所有 VAD 都不端点时兜底。
        // 锚点 = 开口时刻 (尚未开口则退回录音起始): 开口前的等待(跳过瞬态 + 放弃窗口)不该吃掉说话预算
        // —— 按录音起始算的话, 用户 7.5s 才开口就只剩 12.5s 可说了(见 speechOnsetMillis)。
        val onsetAt = speechOnsetMillis
        val speakMillis = listenedMillis - onsetAt
        if (speakMillis >= config.maxListenMillis) {
            JL_Log.w(
                TAG, "writeAudio",
                "listen ${listenedMillis}ms(onsetAt=${onsetAt}ms, speak=${speakMillis}ms) >= " +
                        "${config.maxListenMillis}ms, force endpoint."
            )
            triggerEndpoint(null, "maxListen")
        }
    }

    /**
     * 结束拾音 (外部端点触发: 设备端 VAD 命令)
     *
     * 主通道是本地 VAD ([localVad]); 本方法只在设备端 VAD 主动报端点时到达。
     * 上层 [com.jieli.ai.glasses.tool.chat.AIChatTurnDriver] 收到本回调后停止录音。
     *
     * @param data 最后一包音频, 为空时发送静音结束标记
     */
    fun finishAudio(data: ByteArray? = null) {
        triggerEndpoint(data, "device")
    }

    /**
     * 触发端点 (发送最后一包音频)
     *
     * @param data 最后一包音频, 为空时补一包静音作结束标记
     * @param reason 触发原因 (localVad / serverUtterance / noSpeech / maxListen / device), 仅用于日志与
     *               落盘备注 —— 区分「误掐」与「正常收尾」是排查漏字的关键
     */
    private fun triggerEndpoint(data: ByteArray?, reason: String) {
        // 「置端点标志 + 发末包」与 [writeAudio] 的上送同锁: 拿锁前在途的那一片必然已经交给 ASR,
        // 拿锁后到达的片会被下面的标志挡掉 —— 末包之后不再有任何音频包(见 [uplinkLock])
        var sent = false
        val last = synchronized(uplinkLock) {
            if (!isWorking() || !listening || endpointTriggered) return
            endpointTriggered = true
            val packet = data?.takeIf { it.isNotEmpty() } ?: ByteArray(SILENCE_CHUNK_SIZE)
            sent = asr.sendAudio(packet, true)
            packet
        }
        JL_Log.d(TAG, "triggerEndpoint", "endpoint triggered by $reason. ${levelSummary()}")
        asrDumper?.note("endpoint", "reason=$reason, ${levelSummary()}")
        // 与上送保持一致: 末包也要落盘(没真送出去就不落), 然后收尾本轮的 wav
        if (sent) dumpUplinkAudio(last)
        asrDumper?.finish()
    }

    /**
     * 统计本片 PCM 的时长与电平 (峰值 / 平方和)
     *
     * 电平统计与本轮端点决策无关, 只在端点触发时随 [levelSummary] 打一条日志 ——
     * 本地 VAD 当初就是因为没有这组数据才没法标定 (阈值 300 对实测电平永远够不到)。
     */
    private fun trackLevel(data: ByteArray, chunkMillis: Long) {
        listenedMillis += chunkMillis
        var max = 0
        var sumSq = 0.0
        var count = 0L
        var i = 0
        while (i + 1 < data.size) {
            val lo = data[i].toInt() and 0xFF
            val hi = data[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort().toInt()
            val abs = if (sample < 0) -sample else sample
            if (abs > max) max = abs
            sumSq += sample.toDouble() * sample
            count++
            i += 2
        }
        if (max > peakAmplitude) peakAmplitude = max
        sumSquares += sumSq
        sampleCount += count
    }

    /**
     * 本轮拾音电平摘要 (时长 / 峰值 / RMS), 用于后续本地 VAD 标定
     */
    private fun levelSummary(): String {
        val rms = if (sampleCount > 0) kotlin.math.sqrt(sumSquares / sampleCount) else 0.0
        val dbfs = if (rms > 0) 20 * kotlin.math.log10(rms / 32768.0) else Double.NEGATIVE_INFINITY
        return "listen=${listenedMillis}ms, peak=$peakAmplitude, " +
                "rms=${String.format(Locale.US, "%.1f", rms)}, " +
                "dbfs=${String.format(Locale.US, "%.1f", dbfs)}dBFS, " +
                "samples=$sampleCount"
    }

    /**
     * 释放资源 (release 后不可再使用)
     *
     * 停止 ASR/LLM/TTS, 关闭 TTS 线程池并停止播放
     */
    fun release() {
        if (released) return
        released = true
        waitingPlaybackDrain = false
        mainHandler.removeCallbacks(playbackDrainTimeoutTask)
        ttsCancelled = true
        listening = false
        asr.stop()
        // 这里是唯一的关池点: ChatLlm 的线程池跨轮复用, 请求收尾时关会把 FC 下一轮刚入队的任务丢掉
        llm.release()
        imageUnderstanding.stop()
        streamPlayer.release()
        tts.stop()
        AudioPlayer.getInstance().stop()
        // 本地 VAD 持有 native 句柄, 必须显式释放
        localVad?.close()
        localVad = null
        asrDumper?.note("release", "listen=${listenedMillis}ms, endpointTriggered=$endpointTriggered")
        asrDumper?.finish()
        if (!ttsExecutor.isShutdown) {
            ttsExecutor.shutdownNow()
        }
        JL_Log.d(TAG, "release", "released.")
    }

    /**
     * 清空对话历史
     */
    fun reset() {
        synchronized(messages) { messages.clear() }
    }

    /**
     * 注入上一段对话的历史（跨会话上下文延续）
     *
     * 设备每次按键发起的是**新会话**，而 [messages] 是实例字段、随会话销毁 —— 不注入的话，
     * 用户隔几秒再问一句，模型完全接不上上一句（实测：说完"随便说一首古诗"再问"表达了作者怎样的
     * 思想感情"，模型反问"你是想问哪篇文章或者哪首诗"）。上层因此从库里取最近的对话记录作为种子，
     * 让新会话接得上上一句（见 `AIChatManager.loadHistorySeed`）。
     *
     * 只在**首轮应答产出之前**生效：历史必须落在 system/时间消息之后、本轮提问之前，
     * 晚了就会插到本轮问答后面（顺序错乱），所以一旦已有 assistant 消息就直接丢弃 ——
     * 种子是锦上添花，乱了不如不要。
     *
     * @param history 按时间升序的历史消息（仅 user/assistant）
     */
    fun seedHistory(history: List<ChatMessage>) {
        if (history.isEmpty()) return
        synchronized(messages) {
            if (messages.any { it.role == ChatMessage.ROLE_ASSISTANT }) {
                JL_Log.w(TAG, "seedHistory", "already answered, drop seed. size=${history.size}")
                return
            }
            // 跳过前导的 system 消息（人设 + 当前时间）：历史紧跟其后，否则会被当成"用户的提问"
            var insertAt = 0
            while (insertAt < messages.size && messages[insertAt].role == ChatMessage.ROLE_SYSTEM) {
                insertAt++
            }
            messages.addAll(insertAt, history)
            JL_Log.i(
                TAG, "seedHistory",
                "inserted ${history.size} messages at $insertAt, total=${messages.size}"
            )
        }
    }

    /* ---------------------------------------- *
     * LLM 对话
     * ---------------------------------------- */

    private fun runLlmTurn() {
        answerBuffer.setLength(0)
        // 模型没有时间概念(知识截止于训练数据): 每轮把当前时间注入 system 消息, 它才答得出
        // "现在几点 / 今天几号 / 明天是周几"; 每轮刷新而不是开轮写一次 —— 一次会话可能持续很久
        refreshTimeMessage()
        val hasTools = config.tools.isNotEmpty()
        val param = ChatLlmParam(
            apiKey = config.arkApiKey,
            model = config.model,
            messages = snapshotMessages(),
            stream = true,
            tools = config.tools.takeIf { it.isNotEmpty() },
            toolChoice = if (hasTools) "auto" else null,
            thinking = config.thinking
        )
        JL_Log.d(TAG, "runLlmTurn", "messages=${param.messages.size}, hasTools=$hasTools")
        llm.start(param, llmCallback)
    }

    private fun handleFinalAnswer(result: ChatLlmResult) {
        val rawContent = result.content
        val content = stripTurnToken(rawContent)
        if (content.isBlank()) {
            handleAnswerFailed(ErrorCode.SUB_ERR_RESPONSE_BAD_RESULT, "Empty answer.")
            return
        }
        answerFinalized = true
        // 真正产出了应答 = 链路是通的, 网络重试额度清零
        // (不能挂在「ASR 识别成功」上: 那发生在 LLM 失败**之前**, 会让额度每轮被重置、永远数不到上限)
        networkRetryCount = 0
        // 本轮是否保持会话: 既要交给 finishTurn, 也要落库(跨会话回灌历史靠它找自然收尾点)
        val keepConversation = shouldKeepConversation(rawContent)
        synchronized(messages) { messages.add(ChatMessage.assistant(content)) }
        saveAssistantRecord(content, replyTag = replyTagOf(keepConversation))
        enterPhase(PHASE_ANSWERED, "ANSWERED")
        if (workState.state == StateResult.STATE_WORKING) {
            postToMain { it.onAnswer(result.copy(content = content)) }
        }
        val tail = answerBuffer.toString().trim()
        answerBuffer.setLength(0)
        // 先提交本轮 TTS, 再结束本轮(待 TTS 全部合成后 onStop 才回调), 并据此判断是否保持会话
        submitTts(tail)
        finishTurn(ErrorCode.ERR_NONE, "Success", keepConversation)
    }

    /* ---------------------------------------- *
     * Function Calling
     * ---------------------------------------- */

    private fun executeToolsAndContinue(toolCalls: List<ToolCall>) {
        // 轮次上限: 模型可能一直只调工具不给最终回答(工具失败时回给它的还不是 final), 每次追问都要
        // 再跑一次 LLM + 工具 —— 不设上限就会一直占着设备/ASR/计费, 直到 SDK 看门狗把整轮判失败
        fcRoundCount++
        if (fcRoundCount > MAX_FC_ROUNDS) {
            JL_Log.w(
                TAG, "executeToolsAndContinue",
                "too many FC rounds($fcRoundCount > $MAX_FC_ROUNDS), stop this turn."
            )
            handleAnswerFailed(
                ErrorCode.SUB_ERR_OP_FAILED,
                "too many function call rounds."
            )
            return
        }
        // phase 已在 onFinish 置为 FC, 此处处于 FC 循环内 (含后续 LLM 追问)
        val assistant = pendingAssistantMessage
        pendingAssistantMessage = null
        if (assistant != null) {
            synchronized(messages) { messages.add(assistant) }
        }
        var finalResult: ChatToolResult? = null
        toolCalls.forEach { toolCall ->
            val result = executeTool(toolCall)
            val id = toolCall.id
            if (id != null) {
                synchronized(messages) { messages.add(ChatMessage.tool(id, result.content)) }
            }
            fcCalls.add(toolCall)
            // 落库结果与回填模型的内容可能不同 (见 ChatToolResult.fcResult): 回给模型的是 content,
            // 记录里存的是 fcResult —— 拍照识图的 imagePath 只能靠 fcResult 传给记录列表与删图逻辑
            fcResults.add((toolCall.function?.name ?: "") to (result.fcResult ?: result.content))
            if (result.isFinal && finalResult == null) {
                finalResult = result
            }
            // 每个工具各成一段: 耗时工具(联网搜索/拍照)在里面开过 START 并带上自己的预算, 执行完就收口,
            // 下一个耗时工具再开一段 —— 这样后一个的预算不会被前一个吞掉。没开过段时上层按幂等忽略,
            // 快工具(音量/播放)也就不会为几十毫秒白推一对 START/END
            postToMain { it.onToolStageEnd() }
        }
        // 工具可能长时间阻塞(拍照等图可达十余秒): 期间会话被拆除(release)时不得再发起下一轮 ——
        // 会话记录已删除、TTS 线程池已关闭, 继续跑只会写出孤儿记录并抛 RejectedExecutionException
        if (released) {
            JL_Log.w(TAG, "executeToolsAndContinue", "ChatClient released during tool execution, abort.")
            return
        }
        if (finalResult != null) {
            handleToolFinalAnswer(finalResult)
        } else {
            runLlmTurn()
        }
    }

    private fun handleToolFinalAnswer(result: ChatToolResult) {
        val rawContent = result.content
        val content = stripTurnToken(rawContent)
        if (content.isBlank()) {
            handleAnswerFailed(ErrorCode.SUB_ERR_RESPONSE_BAD_RESULT, "Empty tool answer.")
            return
        }
        answerFinalized = true
        // 同上: FC 轮真正产出应答也算链路是通的
        networkRetryCount = 0
        // 同 [handleFinalAnswer]: 保持会话与否既要交给 finishTurn, 也要落库
        val keepConversation = shouldKeepConversation(rawContent)
        synchronized(messages) { messages.add(ChatMessage.assistant(content)) }
        saveAssistantRecord(content, replyTag = replyTagOf(keepConversation))
        enterPhase(PHASE_ANSWERED, "ANSWERED")
        if (workState.state == StateResult.STATE_WORKING) {
            postToMain { it.onAnswerDelta(content) }
            postToMain {
                it.onAnswer(
                    ChatLlmResult(
                        content = content,
                        toolCalls = null,
                        finishReason = "stop",
                        promptTokens = null,
                        completionTokens = null,
                        totalTokens = null
                    )
                )
            }
        }
        // 工具结果即最终回答: 先提交 TTS, 再结束本轮(待 TTS 全部合成后 onStop 才回调)
        submitTts(content)
        finishTurn(ErrorCode.ERR_NONE, "Success", keepConversation)
    }

    private fun executeTool(toolCall: ToolCall): ChatToolResult {
        val handler = config.toolHandler
        val name = toolCall.function?.name
        val arguments = toolCall.function?.arguments ?: "{}"
        if (handler == null || name == null) {
            return ChatToolResult("{\"error\":\"tool handler not available\"}")
        }
        return try {
            handler.execute(name, arguments)
        } catch (e: Exception) {
            ChatToolResult("{\"error\":\"${e.message ?: "tool execution failed"}\"}")
        }
    }

    /* ---------------------------------------- *
     * TTS
     * ---------------------------------------- */

    private fun enqueueTts(sentence: String) {
        submitTts(sentence)
    }

    /**
     * 提交一次 TTS 合成任务, 并计入本轮待完成计数。
     *
     * 任务结束时递减计数; 当本轮已结束([finishTurn])且计数归零时, 才回调 onStop,
     * 保证「本轮所有 onTtsAudio 先于 onStop」, 上层据此在 TTS 全部下发后再宣告本轮结束,
     * 避免 SDK 在 TTS 尚未入队时就回到 READY 重开设备录音。
     */
    private fun submitTts(sentence: String) {
        if (!config.needTts || sentence.isBlank()) return
        // 会话已释放(TTS 线程池已关): 再投递会抛 RejectedExecutionException, 并从回调栈里冒出去
        if (released || ttsExecutor.isShutdown) {
            JL_Log.w(TAG, "submitTts", "TTS executor unavailable, skip. released=$released")
            return
        }
        // 剥掉控制标签 (标签不播报); 剥后为空则跳过
        val clean = stripTurnToken(sentence)
        if (clean.isBlank()) return
        val seq = ttsSeq.incrementAndGet()
        synchronized(ttsCounterLock) { pendingTtsCount++ }
        JL_Log.d(TAG, "submitTts", "queued. seq=$seq, text=$clean")
        ttsExecutor.execute {
            try {
                if (!ttsCancelled) {
                    synthesizeAndDeliver(clean, seq)
                }
            } finally {
                // 本句收尾信号必须在 onStop 之前入队 (同在 ttsExecutor 线程, postToMain FIFO),
                // 上层据此 flush 流式编码器尾片, 保证「末片先于本轮结束」。
                // 放在 finally: 即使 synthesizeAndDeliver 抛异常/被中断也不会漏发,
                // 漏发会导致尾片永不 flush、设备停在 PLAYING。
                postToMain { it.onTtsAudioFinished(seq) }
                synchronized(ttsCounterLock) { pendingTtsCount-- }
                maybeEmitRoundStop()
            }
        }
    }

    /**
     * 边合成边播放: 分片流式送入播放器 (首片即播), 合成完成回调完整 PCM。
     *
     * 运行在 ttsExecutor 单线程 (合成串行); 分片/完成回调运行在 OkHttp reader 线程 (经 latch 同步),
     * 播放由 [TtsStreamPlayer] 的播放线程独立执行 (上一句播放时下一句已在合成缓冲, 句间流水线)。
     *
     * 需要把 TTS 下发给设备时 ([ChatClientConfig.playTts] = false), 分片还会经
     * [OnChatClientCallback.onTtsAudioChunk] 实时上抛, 供上层边收边编码下发, 不必等整句合成完。
     *
     * @param seq 本句序号, 原样带进分片/收尾回调
     */
    private fun synthesizeAndDeliver(text: String, seq: Int) {
        if (text.isBlank()) return

        // 计时/统计: 用于定位「应答有了但没播出来」卡在合成、播放还是被会话收尾掐断
        val synthAt = System.currentTimeMillis()
        var firstChunkAt = 0L
        var firstUploadAt = 0L
        var pcmBytes = 0

        val sentence = if (config.playTts) Sentence() else null
        sentence?.let { streamPlayer.enqueue(it) }

        val request = buildTtsRequest(text)
        val latch = CountDownLatch(1)
        var errCode = -1
        var errMsg: String? = null
        var pcm: ByteArray? = null
        tts.start(request) { stateResult ->
            when (stateResult.state) {
                StateResult.STATE_WORKING -> {
                    // 分片: 边收边送入播放器 (首片即播)
                    val pcmData = stateResult.data
                    if (pcmData != null && pcmData.isNotEmpty()) {
                        if (firstChunkAt == 0L) {
                            firstChunkAt = System.currentTimeMillis()
                            JL_Log.i(
                                TAG, "synthesizeAndDeliver",
                                "first pcm chunk in ${firstChunkAt - synthAt}ms. size=${pcmData.size}"
                            )
                        }
                        pcmBytes += pcmData.size
                        if (!ttsCancelled) {
                            sentence?.putChunk(pcmData)
                            // 设备下发路径: 分片同步上抛, 上层边收边编码下发 (首片不再等整句合成完)
                            if (!config.playTts) {
                                if (firstUploadAt == 0L) {
                                    firstUploadAt = System.currentTimeMillis()
                                }
                                postToMain { it.onTtsAudioChunk(seq, pcmData) }
                            }
                        }
                    }
                }

                StateResult.STATE_STOP -> {
                    errCode = stateResult.code
                    errMsg = stateResult.message
                    if (stateResult.isSuccess()) {
                        pcm = stateResult.data
                    }
                    latch.countDown()
                }
            }
        }

        var timedOut: Boolean
        try {
            timedOut = !latch.await(TTS_TIMEOUT_SEC, TimeUnit.SECONDS)
            if (timedOut) {
                errCode = ErrorCode.SUB_ERR_OPERATION_TIMEOUT
                errMsg = ErrorCode.code2Msg(errCode)
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            errCode = ErrorCode.SUB_ERR_IO_EXCEPTION
            errMsg = ErrorCode.code2Msg(errCode) + ", ${e.message}"
            timedOut = true
        }
        if (timedOut) {
            // 超时/中断: 强制停止并复位, 避免 TtsGenerator 仍处于 working 而拒绝后续排队任务
            JL_Log.w(TAG, "synthesizeAndDeliver", "TTS 合成超时, 强制停止, text=$text")
            tts.forceStop()
        }

        // 唯一决策点: 成功 → 通知句结束 + 回调完整 PCM; 否则 → 句结束
        val success = errCode == ErrorCode.ERR_NONE && !ttsCancelled && !timedOut
        val fullPcm: ByteArray? = pcm
        if (success && fullPcm != null && fullPcm.isNotEmpty()) {
            JL_Log.i(
                TAG, "synthesizeAndDeliver",
                "synth done in ${System.currentTimeMillis() - synthAt}ms. seq=$seq, bytes=$pcmBytes, " +
                        "playTts=${config.playTts}, " +
                        "firstChunk=${if (firstChunkAt > 0) firstChunkAt - synthAt else -1}ms, " +
                        "firstUpload=${if (firstUploadAt > 0) firstUploadAt - synthAt else -1}ms"
            )
            sentence?.finish(true)
            postToMain { it.onTtsAudio(fullPcm) }
        } else {
            sentence?.finish(false)
            JL_Log.w(
                TAG, "synthesizeAndDeliver",
                "TTS 合成失败: code=${CommonUtil.formatInt(errCode)}, msg=$errMsg, " +
                        "cancelled=$ttsCancelled, bytes=$pcmBytes, text=$text"
            )
        }
    }

    private fun buildTtsRequest(text: String): TtsRequest {
        // 未显式指定音色时跟随 AI 助手当前男女角色 (逐句解析, 切换后下一句即生效)
        val speaker = config.voiceType.ifEmpty { AssistantVoice.defaultVoice() }
        return TtsRequest(
            User(config.uid),
            RequestParams(text = text, speaker = speaker)
        )
    }

    /* ---------------------------------------- *
     * ASR
     * ---------------------------------------- */

    private fun buildAsrParam(): StreamRecognitionParam {
        val audioInfo = StreamRecognitionParam.AudioInfo.pcm16000()
        config.asrLanguage?.takeIf { it.isNotEmpty() }?.let { audioInfo.setLanguage(it) }
        val requestConfig = StreamRecognitionParam.RequestConfig.defaultStream()
        if (config.useClientVad) {
            requestConfig.setVadSignal(true)
                .setStartSilenceTime(config.asrStartSilenceMillis)
                .setVadSilenceTime(config.vadSilenceMillis)
        }
        return StreamRecognitionParam(
            StreamRecognitionParam.UserInfo(config.uid),
            audioInfo,
            requestConfig
        )
    }

    /**
     * 从非 final 的识别结果里取「最后一句 utterance 的结束时刻」
     *
     * 仅 [ChatClientConfig.asrServerEndpoint] = true 时调用。**不能在默认端点上调用**: 实测
     * (2026-09-16) `bigmodel_nostream` 的 `utterances` 只在收尾(收到 last=true 之后)才回来, 中途解析
     * 永远是空 —— 白付 JSON 解析开销, 还容易误以为是解析写错了。
     *
     * 结构 (2026-09-16 实测): `result.utterances[]`, 每项含 `start_time` / `end_time`(毫秒, 相对本轮
     * 音频起点)与 `definite`。这里只取最后一项的 `end_time` —— 它比 WebRTC GMM 判出的句尾准得多,
     * 也不受上行底噪影响。
     */
    private fun updateServerProgress(rawJson: String) {
        val root = try {
            JsonParser.parseString(rawJson).asJsonObject
        } catch (t: Throwable) {
            return
        }
        // 服务端「已经处理到哪一毫秒」—— 端点判定的时基, 必须先取 (它和 end_time 同一时钟)
        val duration = try {
            root.getAsJsonObject("audio_info")?.get("duration")?.asLong ?: 0L
        } catch (t: Throwable) {
            0L
        }
        if (duration > 0) serverAudioDurationMs = duration

        val utterances = root.getAsJsonObject("result")?.getAsJsonArray("utterances") ?: return
        if (utterances.size() == 0) return
        val last = utterances.get(utterances.size() - 1)
        if (!last.isJsonObject) return
        val endElement = last.asJsonObject.get("end_time") ?: return
        val endMs = try {
            endElement.asLong
        } catch (t: Throwable) {
            return
        }
        if (endMs <= serverUtteranceEndMs) return
        serverUtteranceEndMs = endMs
        JL_Log.d(
            TAG, "updateServerProgress",
            "last utterance ends at ${endMs}ms, serverDuration=${duration}ms, listened=${listenedMillis}ms"
        )
    }

    /* ---------------------------------------- *
     * 对话记录持久化
     * ---------------------------------------- */

    /**
     * 是否允许保存对话记录 (需要设备地址、有效设备会话ID与有效轮次ID)
     */
    private fun isRecordEnabled(): Boolean =
        config.mac.isNotEmpty() && recordSessionId > ChatSession.INVALID_SESSION_ID
                && roundID > ChatRecord.INVALID_ROUND_ID

    /**
     * 保存用户提问记录
     *
     * @param text 用户提问文本
     */
    private fun saveUserRecord(text: String) {
        if (!isRecordEnabled() || text.isBlank()) return
        val record = ChatRecord(
            mac = config.mac,
            sessionID = recordSessionId,
            roundID = roundID,
            role = ChatRecord.ROLE_USER,
            nickname = ChatRecord.NICKNAME_USER,
            chatContent = text,
            time = System.currentTimeMillis()
        )
        ChatRepository.getInstance().addChatRecord(record) { id ->
            JL_Log.d(TAG, "saveUserRecord", "id=$id, roundID=$roundID, text=$text")
        }
        // 就地置位 (不放进上面的回调): 回调跑在仓库的串行线程上, 依赖它的时序会让「本轮有没有提问」
        // 变成异步可见, 而下面 [saveAssistantRecord] 的判断就在调用线程上。写库本身是另一条串行线程,
        // 顺序由仓库保证, 这里只需要表达「本轮已经排入过一条用户记录」。
        userRecordSavedThisRound = true
    }

    /**
     * 保存 AI 应答记录 (含 Function Calling 调用详情与执行结果)
     *
     * @param content 应答文本
     * @param resultCode 应答结果码 (默认成功)
     * @param resultMessage 应答结果描述 (失败时记录错误描述)
     * @param fcResult FC 执行结果 (调用方给了就用它的)
     * @param replyTag 应答标签 [ChatRecord.REPLY_TAG_KEEP] / [ChatRecord.REPLY_TAG_END];
     *                 失败/兜底应答不传, 落到默认的 [ChatRecord.REPLY_TAG_UNKNOWN]
     */
    private fun saveAssistantRecord(
        content: String,
        resultCode: Int = ChatRecord.RESULT_CODE_SUCCESS,
        resultMessage: String = "",
        fcResult: String? = null,
        replyTag: String = ChatRecord.REPLY_TAG_UNKNOWN
    ) {
        if (!isRecordEnabled() || content.isBlank()) return
        // 没有对应提问就不落库: 空识别触发的那几次兜底话术是修复性提示语, 不是对话轮次。
        // 落库会让历史里出现「助手自说自话」(见 userRecordSavedThisRound)
        if (!userRecordSavedThisRound) {
            JL_Log.d(TAG, "saveAssistantRecord", "no user record this round, skip. roundID=$roundID")
            return
        }
        val record = ChatRecord(
            mac = config.mac,
            sessionID = recordSessionId,
            roundID = roundID,
            role = ChatRecord.ROLE_ASSISTANT,
            nickname = ChatRecord.NICKNAME_ASSISTANT,
            chatContent = content,
            fcContent = buildFcContent(),
            // 调用方给了就用它的(兜底记录要挂本轮的图), 否则用本轮工具结果
            fcResult = fcResult ?: buildFcResult(),
            resultCode = resultCode,
            resultMessage = resultMessage,
            replyTag = replyTag,
            time = System.currentTimeMillis()
        )
        ChatRepository.getInstance().addChatRecord(record) { id ->
            JL_Log.d(TAG, "saveAssistantRecord", "id=$id, roundID=$roundID, content=$content")
        }
    }

    /**
     * 本轮失败是否属于「网络/云端不可达」
     *
     * 判据取错误码而不是错误描述: ASR 的 WebSocket 断开/握手失败([AudioStreamRecognition] 的
     * callbackError)与 LLM 的 OkHttp IO 异常([ChatLlm] 的 IOException 分支)统一归到
     * [ErrorCode.SUB_ERR_IO_EXCEPTION], 一个码覆盖两条链路, 不必去匹配 "SocketException" /
     * "Unable to resolve host" 这类实现细节字符串(换个 HTTP 库就失效)。
     *
     * 注意该码也用于「服务端返回非 2xx」——对用户而言同样是「连不上服务, 等会儿再试」, 归为一类无妨。
     *
     * 两条链路的处置**刻意不同**:
     * - LLM 失败: 已识别到用户说了什么, 本轮有「回答」可言 —— 按网络处境再分流(见
     *   [handleNetworkFailure]): 弱网保持会话重试, 无可用网络带错误码收尾;
     * - ASR 失败: 连识别都没跑起来, 会话该结束。**不**走 [handleNetworkFailure] —— 那条路要开
     *   新一轮, 而 ASR 没成功就不会有 `onAsrText`, 也就没人给设备发「云端处理中」去取消它的等待
     *   看门狗(见 AIChatManager 的空识别分支), 设备会在兜底话术合成完之前就 timeout 退出;
     *   何况设备此时也未必停在 WAITING/RECORDING, 新一轮未必开得起来。用户侧由上层弹手机提示兜底。
     */
    private fun isNetworkError(code: Int): Boolean = code == ErrorCode.SUB_ERR_IO_EXCEPTION

    /**
     * 网络类失败按「网络处境」分流
     *
     * - 有可用网络(弱网): 设备播报 [NETWORK_ANSWER] 并**保持会话**, 给用户重试的机会;
     * - 无可用网络: 重试没有意义(且云端 TTS 也播不出来, 播了也是静默), 交给调用方带错误码收尾 ——
     *   由 AIChatManager 在会话结束时弹手机提示。
     *
     * 门禁与 [handleAnswerFailed] 完全一致, 且**必须排在消耗额度之前**: 会话拆除时的主动释放
     * ([release] → 12313 User cancels) 会同步走到这里, 那不是「失败」, 先扣额度会把真实的重试
     * 次数白白吃掉。
     *
     * @param code 失败错误码
     * @param message 失败描述
     * @return true = 已处置(本轮已收尾, 无需调用方再收尾); false = 调用方应走 [finishTurn] 收尾
     */
    private fun handleNetworkFailure(code: Int, message: String?): Boolean {
        if (released) return true // 会话已拆: 既不用收尾也不用提示
        if (workState.state != StateResult.STATE_WORKING) return true // 本轮已收尾: 丢弃重复失败回调
        if (answerFinalized) return true // 已经给过结论(兜底也算): 不重复
        if (!config.networkAvailable()) {
            JL_Log.w(
                TAG, "handleNetworkFailure",
                "no available network, end the turn. code=${CommonUtil.formatInt(code)}"
            )
            return false
        }
        if (networkRetryCount >= MAX_NETWORK_RETRY) {
            JL_Log.w(
                TAG, "handleNetworkFailure",
                "network retry exhausted($networkRetryCount/$MAX_NETWORK_RETRY), end the turn."
            )
            return false
        }
        networkRetryCount++
        JL_Log.w(
            TAG, "handleNetworkFailure",
            "weak network, keep the conversation. retry=$networkRetryCount/$MAX_NETWORK_RETRY"
        )
        handleAnswerFailed(code, message, keepConversation = true, fallbackText = NETWORK_ANSWER)
        return true
    }

    /**
     * 应答失败时给出兜底回答 (保存记录 + 播报)
     *
     * @param keepConversation 兜底后是否保持会话
     *   默认 false = 本轮即收尾 (ASR/LLM/TTS 出错时的既有行为);
     *   追问轮空识别传 true: 用户刚被提问, 应给重说的机会而不是关掉会话 (见 [lastTurnKeepConversation]);
     *   网络类失败传 true: 链路抖动不该直接结束对话, 给用户重试的机会 (见 [MAX_NETWORK_RETRY])
     * @param fallbackText 兜底话术, 默认 [FALLBACK_ANSWER]
     */
    private fun handleAnswerFailed(
        code: Int,
        message: String?,
        keepConversation: Boolean = false,
        fallbackText: String = FALLBACK_ANSWER
    ) {
        // 会话拆除时的主动释放 ([release] → llm.release → callbackStop 12313 User cancels)
        // 会同步走到这里, 但那不是应答失败: 不挡就会给一个没被回答的提问凭空落一条兜底记录
        // (实测: 语音轮次进行中被眼镜拍照键抢占, 设备把会话打成 IDLE, 记录里多出
        //  "小主人, 我暂时还理解不了呢")。[release] 里 released 先于 llm.release 置位。
        if (released) return
        if (workState.state != StateResult.STATE_WORKING) return
        // 一次失败可能连续回调多次 (实测 12313 User cancels 之后紧跟 4113 StreamReset):
        // 只认第一次, 否则兜底话术会重复回调 onAnswer / 重复落库两条一样的记录
        if (answerFinalized) return
        answerFinalized = true
        JL_Log.w(
            TAG,
            "handleAnswerFailed",
            "code: ${CommonUtil.formatInt(code)}, $message, use fallback. " +
                    "keepConversation=$keepConversation"
        )
        enterPhase(PHASE_ANSWERED, "ANSWERED")
        synchronized(messages) {
            if (messages.isNotEmpty() && messages.last().role == ChatMessage.ROLE_USER) {
                messages.add(ChatMessage.assistant(fallbackText))
            }
        }
        saveAssistantRecord(
            fallbackText,
            resultCode = code,
            resultMessage = message ?: "",
            // 图片轮的失败也要把这张图挂到记录上(与成功路径同构, 只是 success=false):
            // 不挂就没有任何记录引用它 —— 删会话/删记录都清不到, 也没有兜底清理, 就是永久孤儿文件。
            // FC 轮不覆盖: 那时 [fcResults] 里的工具结果已经带着图片了。
            fcResult = roundImagePath?.takeIf { fcResults.isEmpty() }
                ?.let { buildImageFcResult(it, fallbackText, success = false) }
        )
        postToMain {
            it.onAnswer(
                ChatLlmResult(
                    content = fallbackText,
                    toolCalls = null,
                    finishReason = "stop",
                    promptTokens = null,
                    completionTokens = null,
                    totalTokens = null
                )
            )
        }
        // 兜底话术已生成, 本轮视为完成 (真实错误码已写入应答记录 resultCode); TTS 异步播报
        submitTts(fallbackText)
        finishTurn(ErrorCode.ERR_NONE, "Success", keepConversation)
    }

    /**
     * 保存图片理解 assistant 记录 (使用上层注入的设备会话ID)
     */
    private fun saveImageAssistantRecord(
        result: ImageUnderstandingResult
    ) {
        if (!isRecordEnabled() || result.content.isBlank()) return
        // 同上: 没有提问就不落应答 (图片轮的提问是识图 prompt, 在 startImageUnderstanding 里落的)
        if (!userRecordSavedThisRound) {
            JL_Log.d(TAG, "saveImageAssistantRecord", "no user record this round, skip. roundID=$roundID")
            return
        }
        // 与失败路径同源: 本轮的图在 startImageUnderstanding 时已记进 [roundImagePath]
        val imagePath = roundImagePath.orEmpty()
        val record = ChatRecord(
            mac = config.mac,
            sessionID = recordSessionId,
            roundID = roundID,
            role = ChatRecord.ROLE_ASSISTANT,
            nickname = ChatRecord.NICKNAME_ASSISTANT,
            chatContent = result.content,
            fcResult = buildImageFcResult(imagePath, result.content, success = true),
            resultCode = ChatRecord.RESULT_CODE_SUCCESS,
            time = System.currentTimeMillis()
        )
        ChatRepository.getInstance().addChatRecord(record) { id ->
            JL_Log.d(TAG, "saveImageAssistantRecord", "id=$id, roundID=$roundID")
        }
    }

    /**
     * 构建图片理解 fcResult JSON
     *
     * 与 FC 拍照识图 (`DefaultToolHandler.buildImageFcResult`) **同构**: `success` 标明这轮识图有没有
     * 拿到答案, `imagePath` 必须在**根**上 —— 记录列表按它展示图片, 删会话/删记录时也按它删文件
     * (见 [com.jieli.ai.glasses.data.model.chat.ChatFcResult])。
     *
     * @param success 是否拿到了识图答案 (失败时也要落, 图片才能被记录引用、不会变成孤儿文件)
     */
    private fun buildImageFcResult(imagePath: String, imageResult: String, success: Boolean): String {
        return JsonObject().apply {
            addProperty("success", success)
            addProperty("imagePath", imagePath)
            addProperty("imageResult", imageResult)
        }.toString()
    }

    /**
     * 构建 Function Calling 调用详情 JSON (模型请求的 tool call name + arguments)
     */
    private fun buildFcContent(): String {
        if (fcCalls.isEmpty()) return ""
        val calls = fcCalls.mapNotNull { it.function }.map { fn ->
            JsonObject().apply {
                addProperty("name", fn.name ?: "")
                addProperty("arguments", fn.arguments ?: "{}")
            }
        }
        if (calls.isEmpty()) return ""
        return if (calls.size == 1) calls[0].toString() else JsonArray().apply {
            calls.forEach { add(it) }
        }.toString()
    }

    /**
     * 构建 Function Calling 执行结果 JSON
     * 单工具时直接存原始工具结果 (便于图片等工具解析, 如 ChatRepository.extractImagePath)
     */
    private fun buildFcResult(): String {
        if (fcResults.isEmpty()) return ""
        return if (fcResults.size == 1) {
            fcResults[0].second
        } else {
            JsonArray().apply {
                fcResults.forEach { (name, result) ->
                    add(JsonObject().apply {
                        addProperty("name", name)
                        addProperty("result", result)
                    })
                }
            }.toString()
        }
    }

    /* ---------------------------------------- *
     * 工具方法
     * ---------------------------------------- */

    /**
     * 将对外回调投递到主线程 (统一回调线程)
     */
    private fun postToMain(action: (OnChatClientCallback) -> Unit) {
        val cb = getCallback() ?: return
        mainHandler.post { action(cb) }
    }

    /**
     * 刷新对话历史里的「当前时间」system 消息
     *
     * 模型本身没有时间概念(知识截止于训练数据), 不注入就只能回"我没法知道现在几点"。放在
     * **system 消息**而不是拼进用户提问里: 提问文本要展示、要落库、要参与追问判定, 掺进这行
     * 会污染它们(也污染用户看到的记录)。
     *
     * 每轮 [runLlmTurn] 刷新一次: 一次会话可能聊很久, 会话开始时写死的"现在"会越来越偏。
     * 历史里始终只保留一条这样的消息(靠 [TIME_MESSAGE_PREFIX] 定位并就地改写), 不会越积越多。
     */
    private fun refreshTimeMessage() {
        // SimpleDateFormat 非线程安全, 每轮新建一个(一轮一次, 开销可忽略)
        val text = TIME_MESSAGE_PREFIX +
                SimpleDateFormat("yyyy-MM-dd HH:mm EEEE", Locale.CHINA).format(Date())
        synchronized(messages) {
            val index = messages.indexOfFirst {
                it.role == ChatMessage.ROLE_SYSTEM &&
                        (it.content as? String)?.startsWith(TIME_MESSAGE_PREFIX) == true
            }
            if (index >= 0) {
                messages[index] = messages[index].copy(content = text)
                return
            }
            // 首次: 紧跟主系统提示词(没有就放最前), 既不抢人设的位置, 也不会被当成用户提问
            val insertAt =
                if (messages.isNotEmpty() && messages.first().role == ChatMessage.ROLE_SYSTEM) 1 else 0
            messages.add(insertAt, ChatMessage.system(text))
        }
    }

    private fun addSystemPromptIfNeeded() {
        val prompt = config.systemPrompt?.takeIf { it.isNotEmpty() } ?: return
        synchronized(messages) {
            if (messages.none { it.role == ChatMessage.ROLE_SYSTEM }) {
                messages.add(0, ChatMessage.system(prompt))
            }
        }
    }

    private fun snapshotMessages(): List<ChatMessage> = synchronized(messages) { messages.toList() }

    /**
     * 从缓冲中抽取完整句子 (以标点结尾), 未完结的部分保留在缓冲中
     */
    private fun extractCompleteSentences(buffer: StringBuilder): List<String> {
        val sentences = mutableListOf<String>()
        var start = 0
        var i = 0
        while (i < buffer.length) {
            val c = buffer[i]
            val isPeriodEnd = c == '.' && (i + 1 >= buffer.length || buffer[i + 1].isWhitespace())
            if (c in SENTENCE_END || isPeriodEnd) {
                val sentence = buffer.substring(start, i + 1).trim()
                if (sentence.isNotEmpty()) sentences.add(sentence)
                start = i + 1
            }
            i++
        }
        if (start > 0) buffer.delete(0, start)
        return sentences
    }

    /**
     * 切换工作阶段并打印耗时
     *
     * @param newPhase 目标阶段
     * @param name 阶段名称 (日志用)
     */
    private fun enterPhase(newPhase: Int, name: String) {
        val now = System.currentTimeMillis()
        val phaseCost = now - phaseStartTime
        val totalCost = now - turnStartTime
        JL_Log.i(TAG, "phase", "$name, 阶段耗时=${phaseCost}ms, 累计耗时=${totalCost}ms")
        phase = newPhase
        phaseStartTime = now
    }

    private fun finishTurn(code: Int, message: String?, keepConversation: Boolean = false) {
        if (workState.state == StateResult.STATE_STOP) return
        val totalCost = System.currentTimeMillis() - turnStartTime
        JL_Log.i(
            TAG,
            "finishTurn",
            "code: ${CommonUtil.formatInt(code)}, $message, keepConversation=$keepConversation, 本轮总耗时=${totalCost}ms"
        )
        workState.state = StateResult.STATE_STOP
        phase = PHASE_IDLE
        pendingStopCode = code
        pendingStopMessage = message
        pendingKeepConversation = keepConversation
        // 记下本轮结论: 下一轮若空识别, 据此判断「是不是在回答本轮的提问」(见 lastTurnKeepConversation)
        lastTurnKeepConversation = keepConversation
        maybeEmitRoundStop()
    }

    /**
     * 是否还欠着上一轮的 onStop (本轮已进入 STOP, 但 onStop 尚未发出)
     *
     * 只在这一个窗口里为 true: [finishTurn] 把状态置为 STOP 之后、[emitRoundStop] 发出 onStop 之前。
     * 新一轮的 [start] 据此判重入 —— 不复位状态就不会把欠着的 onStop 吞掉。空闲(从未开始/已收尾且
     * 已发出)时状态不是 STOP, 不会误挡第一轮。
     */
    private fun hasPendingRoundStop(): Boolean = synchronized(ttsCounterLock) {
        workState.state == StateResult.STATE_STOP && !stopEmitted
    }

    /**
     * 本轮结束、TTS 全部合成完成且(本机外放时)播完后, 才回调 onStop。
     *
     * 保证「本轮所有 onTtsAudio 先于 onStop」; 本机外放([ChatClientConfig.playTts])还要等播完 ——
     * 因为上层收到 onFinish 后可能立刻让设备重开麦克风或退出AI模式, 若此时还在外放, 应答会被
     * 设备麦克风拾到(自激/误识别), 或在会话收尾时被 release 直接掐断(用户听不到应答)。
     *
     * 设备播放路径([ChatClientConfig.playTts]=false, TTS 走大数据下发给设备)不经 streamPlayer,
     * `isPlaying` 恒为 false → 直接宣告本轮结束; SDK 驱动在下发队列清空(最后一包 TTS 已送出)后
     * 即退出 AI 对话模式, 不等设备播完。
     */
    private fun maybeEmitRoundStop() {
        if (workState.state != StateResult.STATE_STOP) return
        synchronized(ttsCounterLock) {
            if (stopEmitted || pendingTtsCount > 0) return
            // 本机仍在外放: 推迟到播完(或超时)再宣告本轮结束
            if (streamPlayer.isPlaying) {
                if (!waitingPlaybackDrain) {
                    waitingPlaybackDrain = true
                    mainHandler.removeCallbacks(playbackDrainTimeoutTask)
                    mainHandler.postDelayed(playbackDrainTimeoutTask, TTS_DRAIN_WAIT_TIMEOUT_MS)
                    JL_Log.i(
                        TAG, "maybeEmitRoundStop",
                        "local TTS still playing, defer round stop until play completed."
                    )
                }
                return
            }
        }
        emitRoundStop("playbackDrained")
    }

    /**
     * 宣告本轮结束 (幂等, 只负责发出 onStop)。
     *
     * 抽出来给两条路径共用, 避免兜底路径被「等待条件」再次挡回去:
     * - 正常路径: [maybeEmitRoundStop] 判定已播完 → `playbackDrained`
     * - 超时兜底: [playbackDrainTimeoutTask] 播完判定迟迟不成立 → `playbackDrainTimeout` (强制发射)
     *
     * 兜底路径不检查 [pendingTtsCount]: 兜底的意义就是不被任何等待条件卡住, 且定时器只在
     * 计数归零后才会上弦, [finishTurn] 之后不会再追加 TTS 任务。
     *
     * @param reason 触发原因 (日志用)
     */
    private fun emitRoundStop(reason: String) {
        val code: Int
        val msg: String?
        val keep: Boolean
        synchronized(ttsCounterLock) {
            if (stopEmitted || workState.state != StateResult.STATE_STOP) return
            waitingPlaybackDrain = false
            mainHandler.removeCallbacks(playbackDrainTimeoutTask)
            stopEmitted = true
            code = pendingStopCode
            msg = pendingStopMessage
            keep = pendingKeepConversation
        }
        JL_Log.i(
            TAG, "emitRoundStop",
            "reason=$reason, playing=${streamPlayer.isPlaying}, keepConversation=$keep"
        )
        postToMain { it.onStop(code, msg, keep) }
    }

    /**
     * 判断本轮结束后是否应保持会话 (等待用户继续追问)。
     *
     * 优先读模型在末尾输出的控制标签 (方案三, 最准); 标签缺失时退回关键词/规则 (方案二, 兜底):
     * - [TURN_TOKEN_KEEP] → true; [TURN_TOKEN_END] → false
     * - 以问号/吗/呢结尾, 或命中句首追问词/句内追问短语 → true
     *
     * @param tokenOnly true = 只认控制标签, 不做关键词兜底
     *
     * 图片理解轮用 [tokenOnly]=true: 识图回答天然爱带反问 ("需要我帮你找找吗?"), 关键词兜底会把
     * 「看图描述」误判成「要追问」→ 设备就干等用户开口 (等到设备端 timeout 才收场)。
     * 代价是模型漏输出标签时退回单轮, 与改造前行为一致, 是安全的降级方向。
     */
    private fun shouldKeepConversation(content: String, tokenOnly: Boolean = false): Boolean {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.endsWith(TURN_TOKEN_KEEP)) return true
        if (trimmed.endsWith(TURN_TOKEN_END)) return false
        if (tokenOnly) return false
        // 方案二兜底: 问号/语气词结尾
        if (trimmed.endsWith("?") || trimmed.endsWith("？")
            || trimmed.endsWith("吗") || trimmed.endsWith("呢")
        ) return true
        for (prefix in ASK_PREFIXES) {
            if (trimmed.startsWith(prefix)) return true
        }
        for (phrase in ASK_PHRASES) {
            if (trimmed.contains(phrase)) return true
        }
        return false
    }

    /**
     * 本轮应答对应的落库标签
     *
     * 只记模型给的控制标签本身（保持会话 = `<KEEP>`，否则 `<END>`）。跨会话回灌历史时靠它找"上一个
     * 自然收尾点"：标签是 `<END>` 说明模型认为那段聊完了，再往前翻就是上一段话题了。
     */
    private fun replyTagOf(keepConversation: Boolean): String =
        if (keepConversation) ChatRecord.REPLY_TAG_KEEP else ChatRecord.REPLY_TAG_END

    /**
     * 剥掉回答中的控制标签 (标签为内部信号, 不播报/不落库/不下发)。
     *
     * 防御性移除所有出现位置: 正常约定标签在末尾, 但模型偶尔会把标签夹进正文或跟了标点,
     * 全局替换可避免标签被 TTS 念出来或写进记录。
     */
    private fun stripTurnToken(text: String): String {
        return text
            .replace(TURN_TOKEN_KEEP, "")
            .replace(TURN_TOKEN_END, "")
            .trim()
    }

    private fun getCallback(): OnChatClientCallback? = workState.data?.callback

    private val llmCallback = object : OnChatLlmCallback {
        override fun onStart() {
            // LLM 段边界: 上层据此与设备同步「云端开始处理」。每次请求都会走到这里 ——
            // 首轮与 Function Calling 的追问轮各算一段, 各自 START/END 配对
            postToMain { it.onLlmStageStart() }
        }

        override fun onDelta(text: String) {
            answerBuffer.append(text)
            if (workState.state == StateResult.STATE_WORKING) {
                postToMain { it.onAnswerDelta(text) }
            }
            extractCompleteSentences(answerBuffer).forEach { enqueueTts(it) }
        }

        override fun onFinish(result: ChatLlmResult) {
            // 模型返回即 LLM 段结束: 出 tool_calls 还是出最终答案都算, 先收口再决定下一步
            postToMain { it.onLlmStageEnd() }
            val toolCalls = result.toolCalls
            if (toolCalls.isNullOrEmpty()) {
                handleFinalAnswer(result)
            } else {
                // Function Calling: 记录待执行工具, 丢弃残留缓冲 (安抚语按句已在上方合成)
                enterPhase(PHASE_FC, "FC")
                pendingToolCalls = toolCalls
                pendingAssistantMessage = ChatMessage.assistant(result.content, toolCalls)
            }
        }

        override fun onStop(code: Int, message: String?) {
            if (code != ErrorCode.ERR_NONE) {
                // 请求失败时 onFinish 不会回调, LLM 段在这里补收口 (上层按幂等处理, 重复无害)
                postToMain { it.onLlmStageEnd() }
                // 应答失败 → 兜底回答 (打断导致的 stop 已把 state 置为 STOP, 此处不会触发)
                if (workState.state == StateResult.STATE_WORKING) {
                    if (isNetworkError(code)) {
                        // 网络类失败按网络处境分流: 弱网 → 设备播报 + 保持会话重试;
                        // 无可用网络(或重试耗尽) → 带错误码收尾, 由 AIChatManager 弹手机提示
                        if (!handleNetworkFailure(code, message)) finishTurn(code, message)
                    } else {
                        handleAnswerFailed(code, message)
                    }
                }
                return
            }
            val toolCalls = pendingToolCalls
            if (toolCalls != null) {
                pendingToolCalls = null
                executeToolsAndContinue(toolCalls)
            }
            // 无待执行工具: 最终回答已在 onFinish 中处理
        }
    }

    private val asrCallback = object : OnStreamRecognitionResultCallback {
        override fun onConnected() {}

        override fun onRecognitionResult(
            text: String,
            isFinal: Boolean,
            sequence: Int,
            rawJson: String
        ) {
            if (!isFinal) {
                // 服务端逐句时间轴只在双向流式端点上实时回来 (见 ChatClientConfig.asrServerEndpoint)
                if (config.asrServerEndpoint && rawJson.isNotEmpty()) {
                    updateServerProgress(rawJson)
                }
                if (workState.state == StateResult.STATE_WORKING) {
                    getCallback()?.onAsrText(text, false)
                }
                return
            }
            if (!listening) return
            listening = false
            if (workState.state == StateResult.STATE_WORKING) {
                getCallback()?.onAsrText(text, true)
            }
            // 与音频对齐的关键一条: 「这段录音被识别成了什么」是漏字/空文本结论的唯一依据
            asrDumper?.note(
                "asr.final",
                if (text.isBlank()) "text=\"\" (empty), listen=${listenedMillis}ms"
                else "text=\"$text\""
            )
            if (text.isBlank()) {
                // 追问轮里一个字都没识别到: 上一轮刚问过用户问题, 此时道歉+退出会话会让用户
                // 「无处回答」(实测: "你想设置几点的闹钟" → 用户答"明天早上八点"被服务端判空 →
                // 会话直接结束)。改为提示重说并保持会话, 由 SDK 重开麦克风。
                // 连续多轮仍没识别到就放弃重试, 退回原有收尾行为。
                val retry = lastTurnKeepConversation && blankRetryCount < MAX_BLANK_RETRY
                blankRetryCount++
                JL_Log.w(
                    TAG, "onRecognitionResult",
                    "empty text. lastTurnKeep=$lastTurnKeepConversation, " +
                            "retry=$retry($blankRetryCount/$MAX_BLANK_RETRY)"
                )
                handleAnswerFailed(
                    ErrorCode.SUB_ERR_RESPONSE_BAD_RESULT,
                    "No speech recognized.",
                    keepConversation = retry,
                    fallbackText = if (retry) RETRY_ANSWER else FALLBACK_ANSWER
                )
                return
            }
            blankRetryCount = 0
            synchronized(messages) { messages.add(ChatMessage.user(text)) }
            saveUserRecord(text)
            JL_Log.d(TAG, "onRecognitionResult", "final text: $text")
            enterPhase(PHASE_LLM, "LLM")
            runLlmTurn()
        }

        override fun onError(code: Int, message: String) {
            if (!listening) return
            listening = false
            asrDumper?.note("asr.error", "code=${CommonUtil.formatInt(code)}, $message, listen=${listenedMillis}ms")
            // ASR 失败(含网络类, 见 [isNetworkError])不走 [handleAnswerFailed] 的兜底话术: 此时连识别
            // 都没跑起来, 没有「本轮回答」可言, 会话该结束。用户侧由 AIChatManager 在会话结束时按
            // 错误码弹提示(网络/云服务两类文案), 不必占用设备去播一句网络提示。
            finishTurn(code, message)
        }

        override fun onStop(code: Int, message: String) {
            if (!listening) return
            listening = false
            asrDumper?.note("asr.stop", "code=${CommonUtil.formatInt(code)}, $message, listen=${listenedMillis}ms")
            // 同上: 收麦路径的错误一律结束会话, 由 UI 提示收口
            finishTurn(code, message)
        }
    }

    private class Wrapper(val callback: OnChatClientCallback)
}
