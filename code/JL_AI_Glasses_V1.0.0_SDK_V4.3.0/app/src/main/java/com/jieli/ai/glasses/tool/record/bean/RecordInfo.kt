package com.jieli.ai.glasses.tool.record.bean

import android.os.Parcelable
import com.jieli.ai.glasses.data.model.record.RecordType
import com.jieli.ai.glasses.tool.record.constant.SubtitleTranslateLanguage
import com.jieli.bluetooth.constant.ErrorCode
import kotlinx.parcelize.Parcelize
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 录音记录信息
 *
 * @author zhanghuanming
 * @create 2026/8/7
 * @note 由 [com.jieli.ai.glasses.data.model.record.RecordInfoEntity] 组装而来（见 RecordFileManager）：
 *       元数据来自数据库，[folder] / [audioFile] / [subtitleFile] 按 [deviceFileName] 推导、不入库。
 *
 *       状态与语言这几个字段成对出现、容易记混，先看表：
 *
 *       | 字段 | 语义 | 谁写 | 谁读 |
 *       |---|---|---|---|
 *       | [transcribeResultCode] | 转写结果码 | 转写收尾：成功 [ErrorCode.ERR_NONE]，失败写实际错误码 | [hasTranscription] |
 *       | [translateResultCode] | 翻译结果码 | 转写收尾：成功 [ErrorCode.ERR_NONE]、失败写实际错误码、没开翻译写 [ErrorCode.ERR_UNKNOWN] | [translationFailed] |
 *       | [sourceLanguageCode] | 源语言 | 新建=自动；转写收尾=弹窗选的源语种 | [transcribeSourceLanguage] |
 *       | [translateEnable] | 是否翻译（0/1） | 新建=0；转写收尾=弹窗的翻译开关 | 无，判翻译读 [targetLanguageCode] |
 *       | [targetLanguageCode] | 翻译目标语种，`-1`=没翻译 | 新建=`-1`；转写收尾=开写语种码、关写 `-1` | [transcribeWithTranslation] / [transcribeTargetLanguage] |
 *
 *       **语言码一律是 Int**（`SubtitleTranslateLanguage.code`：0=自动、1=中文 … 8=俄语），
 *       带 `Language` 后缀的属性才是 String（如 `"zh-CN"`）—— 与 `SubtitleTranslateLanguage(language: String, code: Int)` 一致。
 *
 *       注意「转写成功」≠「有译文」：翻译失败时整条任务仍按成功收尾（TranscribeAudioTask.onTranslateError
 *       用原文保存），此时 [translationFailed] 为真，界面要说清是哪一步没成。
 */
@Parcelize
data class RecordInfo(
    /** 设备地址（MAC 去掉冒号，同时用作目录名）；与 [deviceFileName] 一起构成主键 */
    val deviceAddress: String,
    /**
     * 设备端文件名（8.3 短名，如 `L0IHBAA1.ops`），编码了类型 + 录音时刻
     *
     * **落库后不再变**（重命名改的是 [displayName]），设备端去重与二次下载都靠它。
     */
    val deviceFileName: String,
    /**
     * 录音时间戳（毫秒），由 [deviceFileName] 解析而来
     *
     * 解析失败为 `-1`（格式化出来是 1969 年，看着像 bug），但落库与读取按同一份值反推目录，不会错位。
     */
    val timestamp: Long,
    /**
     * 本地展示名（即昵称）：落库时是「现场录音-N / 通话录音-N」，用户重命名后覆盖它
     *
     * **同时就是本地文件名**，所以改名 = 改磁盘文件名 + 改库里的这个字段。
     */
    val displayName: String,
    /** 时长（毫秒），下载落库时读 WAV 头得到，不依赖设备端上报 */
    var duration: Long,
    /**
     * 类型：现场录音 / 通话录音（由 [deviceFileName] 首字母判定）
     */
    val type: RecordType,
    /**
     * 转写结果码，取值 [ErrorCode]；成功 [ErrorCode.ERR_NONE]（=0）
     *
     * 任务没跑起来（没 Key / 文件不在）与用户主动取消时**不写** —— 取消不是识别结果。
     */
    val transcribeResultCode: Int,
    /**
     * 翻译结果码（`0`=翻译成功，`-1`=没开翻译，其他=失败码），取值同 [transcribeResultCode]
     *
     * 判「有没有翻译过」看它是不是 [ErrorCode.ERR_UNKNOWN]，判「翻译成没成」看是不是 [ErrorCode.ERR_NONE]。
     */
    val translateResultCode: Int,
    /** 源语言码，见类注释的「语言码一律是 Int」 */
    var sourceLanguageCode: Int,
    /**
     * 是否翻译：0/1（存的是转写时弹窗的翻译开关，不是「有没有字幕」）
     *
     * 当前没有任何读侧在用；判翻译请读 [targetLanguageCode]。
     */
    var translateEnable: Int = 0,
    /**
     * 翻译的目标语言码，取值同 [sourceLanguageCode]；`-1` = 没开翻译
     *
     * 翻译关时**不会**把弹窗里那个没显示出来的目标语种写进来，否则「仅转写」与「转写+翻译」在库里就分不开了。
     */
    var targetLanguageCode: Int = -1,
    /** 识别任务唯一标识（UUID）；当前没有读取方（云端任务用的是运行时的 Int taskId） */
    val taskId: String,
    /** 录音目录 `{userUUID}/{deviceAddress}/ai_record/note_{live|call}_{yyyyMMdd-HHmmss}`，由本类字段推导 */
    val folder: File,
    /** 音频文件；**不存在时为 null** —— 记录有效性就看它（见 RecordFileManager.getAllRecords） */
    val audioFile: File?,
    /** 字幕文件；**不存在时为 null** —— [hasTranscription] 要连它一起判断 */
    val subtitleFile: File?,
    /** 设备端文件簇号；当前只写不读，为「音频丢了要二次下载」预留 */
    val cluster: Int,
) : Parcelable {

    /**
     * 是否已转写成功
     *
     * 判据 = `transcribeResultCode == ErrorCode.ERR_NONE` **且**字幕文件存在 —— 只看 code 不够，
     * 字幕文件可能被外部清掉（清缓存/手动删），那时该记录应当回到「未转写」可重试。
     */
    val hasTranscription: Boolean
        get() = transcribeResultCode == ErrorCode.ERR_NONE && subtitleFile != null

    /**
     * 转写成功、但翻译没成
     *
     * 翻译失败不影响转写落库（原文照样保存），但界面不能只说「转写成功」—— 用户看到的是
     * 「字幕里没有译文」，得如实告诉他哪一步没成。判据是 [translateResultCode]：
     * [ErrorCode.ERR_UNKNOWN] = 压根没开翻译（不算失败），其他非 [ErrorCode.ERR_NONE] = 失败。
     */
    val translationFailed: Boolean
        get() = transcribeResultCode == ErrorCode.ERR_NONE &&
                translateResultCode != ErrorCode.ERR_NONE &&
                translateResultCode != ErrorCode.ERR_UNKNOWN

    /** 格式化时长，如 "16:23" */
    val durationFormatted: String
        get() {
            val totalSec = duration / 1000
            val min = totalSec / 60
            val sec = totalSec % 60
            return String.format(Locale.ENGLISH, "%02d:%02d", min, sec)
        }

    /** 格式化日期，从时间戳转换 */
    val dateFormatted: String
        get() {
            val sdf = SimpleDateFormat("yyyy-MM-dd  HH:mm", Locale.getDefault())
            return sdf.format(Date(timestamp))
        }

    /**
     * 转写弹窗的默认源语种（String，如 `"zh-CN"`）：**没转写过的一律「自动」**
     *
     * 库里的 [sourceLanguageCode] 是「上一次转写用的语言」，转写失败也会写进去，拿它当默认值会出现
     * 「列表显示未转写、弹窗却预选中文且翻译开着」这种自相矛盾的画面。
     */
    val transcribeSourceLanguage: String
        get() = if (hasTranscription) {
            languageOrNull(sourceLanguageCode) ?: SubtitleTranslateLanguage.AUTO.language
        } else {
            SubtitleTranslateLanguage.AUTO.language
        }

    /**
     * 转写弹窗的默认目标语种（String）
     *
     * 没翻译过的一律给英语（「自动 → 英语 / 中文 → 英语」），库里没记时同样回落英语。
     */
    val transcribeTargetLanguage: String
        get() = if (transcribeWithTranslation) {
            languageOrNull(targetLanguageCode) ?: SubtitleTranslateLanguage.ENGLISH.language
        } else {
            SubtitleTranslateLanguage.ENGLISH.language
        }

    /**
     * 转写弹窗的默认翻译开关：只有「转写 + 翻译」过的记录才默认打开
     *
     * **已知不严谨**：翻译失败时 [targetLanguageCode] 照样有目标语种，这里会判成翻译开；
     * 根治要把 [translateResultCode] 接上，届时改成 `hasTranscription && translateResultCode == TRANSLATED`。
     */
    val transcribeWithTranslation: Boolean
        get() = hasTranscription && languageOrNull(targetLanguageCode) != null

    /**
     * 语言码 → 语种字符串（String）；库里没记或记了个表外的码时返回 null
     *
     * `fromCodeOrNull(-1)` 给的是 UNKNOWN 而不是 null，直接取它的 language 会得到 "unknown" ——
     * 这串码不在弹窗的语言表里，展示时会静默回落成「中文」，等于给用户看了一个假的语言。
     */
    private fun languageOrNull(code: Int): String? =
        SubtitleTranslateLanguage.fromCodeOrNull(code)
            ?.takeIf { it != SubtitleTranslateLanguage.UNKNOWN }
            ?.language
}
