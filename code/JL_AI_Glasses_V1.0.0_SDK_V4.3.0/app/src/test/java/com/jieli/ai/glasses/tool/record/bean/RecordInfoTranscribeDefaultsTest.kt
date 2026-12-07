package com.jieli.ai.glasses.tool.record.bean

import com.jieli.ai.glasses.data.model.record.RecordType
import com.jieli.ai.glasses.tool.record.constant.SubtitleTranslateLanguage
import com.jieli.bluetooth.constant.ErrorCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 转写弹窗默认值的单元测试
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/10/16
 * note: 守的是**弹窗按这条录音自身的状态显示**：未转写一律「自动 + 关翻译」，转写过的沿用库里的选择。
 *       判「有没有翻译」用 [RecordInfo.targetLanguageCode]，所以测试里刻意让 translateEnable 与真实
 *       情况相反，钉住「判据不看它」。
 */
class RecordInfoTranscribeDefaultsTest {

    /* ---------------------------------------- *
     * 未转写
     * ---------------------------------------- */

    /** 全新录音：库里是 createRecord 写的初始值（语言=自动、目标语种=-1） */
    @Test
    fun notTranscribed_defaultsToAutoWithTranslateOff() {
        val record = record(transcribeResultCode = ErrorCode.ERR_UNKNOWN)
        assertEquals("auto", record.transcribeSourceLanguage)
        assertFalse(record.transcribeWithTranslation)
        assertEquals("en-US", record.transcribeTargetLanguage)
    }

    /**
     * 转写失败过：库里留着上次试的中文 + 目标语种，但这条录音仍是「未转写」
     */
    @Test
    fun failedTranscription_ignoresStoredLanguage() {
        val record = record(
            transcribeResultCode = ErrorCode.ERR_UNKNOWN,
            sourceLanguageCode = SubtitleTranslateLanguage.CHINESE.code,
            translateEnable = 1,
            targetLanguageCode = SubtitleTranslateLanguage.ENGLISH.code,
        )
        assertEquals("auto", record.transcribeSourceLanguage)
        assertFalse(record.transcribeWithTranslation)
        assertEquals("en-US", record.transcribeTargetLanguage)
    }

    /**
     * 状态码是成功但字幕文件没了（被外部删掉/清缓存）→ 回到「未转写」可重试
     */
    @Test
    fun missingSubtitleFile_fallsBackToNotTranscribed() {
        val record = record(
            transcribeResultCode = ErrorCode.ERR_NONE,
            hasSubtitleFile = false,
            sourceLanguageCode = SubtitleTranslateLanguage.CHINESE.code,
            targetLanguageCode = SubtitleTranslateLanguage.ENGLISH.code,
        )
        assertFalse(record.hasTranscription)
        assertEquals("auto", record.transcribeSourceLanguage)
        assertFalse(record.transcribeWithTranslation)
    }

    /* ---------------------------------------- *
     * 已转写
     * ---------------------------------------- */

    /** 仅转写：源语言沿用库里记的，翻译关 */
    @Test
    fun transcribedOnly_usesStoredSourceWithTranslateOff() {
        val record = record(
            transcribeResultCode = ErrorCode.ERR_NONE,
            hasSubtitleFile = true,
            sourceLanguageCode = SubtitleTranslateLanguage.CHINESE.code,
            targetLanguageCode = SubtitleTranslateLanguage.UNKNOWN.code,
        )
        assertEquals("zh-CN", record.transcribeSourceLanguage)
        assertFalse(record.transcribeWithTranslation)
        assertEquals("en-US", record.transcribeTargetLanguage)
    }

    /**
     * 判据只看 targetLanguageCode：哪怕遗留的 [RecordInfo.translateEnable] 写着 1（= 翻译开），
     * 没有目标语种就还是「仅转写」
     */
    @Test
    fun translatedOnly_isJudgedByTargetLanguageNotTranslateEnable() {
        val record = record(
            transcribeResultCode = ErrorCode.ERR_NONE,
            hasSubtitleFile = true,
            sourceLanguageCode = SubtitleTranslateLanguage.CHINESE.code,
            translateEnable = 1,
            targetLanguageCode = SubtitleTranslateLanguage.UNKNOWN.code,
        )
        assertFalse(record.transcribeWithTranslation)
    }

    /** 转写 + 翻译：源与目标都沿用库里的选择，翻译开 */
    @Test
    fun transcribedAndTranslated_usesStoredSourceAndTarget() {
        val record = record(
            transcribeResultCode = ErrorCode.ERR_NONE,
            hasSubtitleFile = true,
            sourceLanguageCode = SubtitleTranslateLanguage.CHINESE.code,
            targetLanguageCode = SubtitleTranslateLanguage.ENGLISH.code,
        )
        assertEquals("zh-CN", record.transcribeSourceLanguage)
        assertTrue(record.transcribeWithTranslation)
        assertEquals("en-US", record.transcribeTargetLanguage)
    }

    /** 转写 + 翻译，源语言是「自动」：默认即「自动 → 英语」 */
    @Test
    fun transcribedAndTranslated_autoSourceDefaultsToEnglishTarget() {
        val record = record(
            transcribeResultCode = ErrorCode.ERR_NONE,
            hasSubtitleFile = true,
            sourceLanguageCode = SubtitleTranslateLanguage.AUTO.code,
            targetLanguageCode = SubtitleTranslateLanguage.ENGLISH.code,
        )
        assertEquals("auto", record.transcribeSourceLanguage)
        assertEquals("en-US", record.transcribeTargetLanguage)
    }

    /**
     * 表外语言码（不在枚举里）一律按「没记」处理，别当成某个具体语种
     *
     * 源语言 `-1`（UNKNOWN）→ 回落「自动」；目标语言 `99`（表外）→ 不算翻译过，回落英语。
     */
    @Test
    fun unknownLanguageCode_fallsBackToAutoAndEnglish() {
        val record = record(
            transcribeResultCode = ErrorCode.ERR_NONE,
            hasSubtitleFile = true,
            sourceLanguageCode = SubtitleTranslateLanguage.UNKNOWN.code,
            targetLanguageCode = 99,
        )
        assertEquals("auto", record.transcribeSourceLanguage)
        assertFalse(record.transcribeWithTranslation)
        assertEquals("en-US", record.transcribeTargetLanguage)
    }

    /* ---------------------------------------- *
     * 转写/翻译结果状态
     * ---------------------------------------- */

    /**
     * 转写成功、翻译失败 → [RecordInfo.translationFailed] 为真
     *
     * 界面靠它把「录音转写成功」换成「录音转写成功，翻译失败」—— 否则字幕里没有译文，
     * 用户看到的是「重转了却没变化」（实测就是这么报上来的）。
     */
    @Test
    fun translationFailed_whenTranslateResultIsError() {
        val record = record(
            transcribeResultCode = ErrorCode.ERR_NONE,
            hasSubtitleFile = true,
            targetLanguageCode = SubtitleTranslateLanguage.ENGLISH.code,
            translateResultCode = ErrorCode.SUB_ERR_OP_FAILED,
        )
        assertTrue(record.translationFailed)
    }

    /** 没开翻译（`ERR_UNKNOWN`）不是失败，翻译成功（`ERR_NONE`）也不是 */
    @Test
    fun translationFailed_falseWhenNotTranslatedOrSucceeded() {
        val notTranslated = record(
            transcribeResultCode = ErrorCode.ERR_NONE,
            hasSubtitleFile = true,
            translateResultCode = ErrorCode.ERR_UNKNOWN,
        )
        assertFalse(notTranslated.translationFailed)

        val translated = record(
            transcribeResultCode = ErrorCode.ERR_NONE,
            hasSubtitleFile = true,
            targetLanguageCode = SubtitleTranslateLanguage.ENGLISH.code,
            translateResultCode = ErrorCode.ERR_NONE,
        )
        assertFalse(translated.translationFailed)
    }

    /** 转写本身就没成时不算「翻译失败」—— 那是另一句提示 */
    @Test
    fun translationFailed_falseWhenTranscribeFailed() {
        val record = record(
            transcribeResultCode = ErrorCode.SUB_ERR_OP_FAILED,
            translateResultCode = ErrorCode.SUB_ERR_OP_FAILED,
        )
        assertFalse(record.translationFailed)
    }

    /* ---------------------------------------- *
     * 构造
     * ---------------------------------------- */

    private fun record(
        transcribeResultCode: Int = ErrorCode.ERR_UNKNOWN,
        translateResultCode: Int = ErrorCode.ERR_UNKNOWN,
        hasSubtitleFile: Boolean = false,
        sourceLanguageCode: Int = SubtitleTranslateLanguage.AUTO.code,
        translateEnable: Int = 0,
        targetLanguageCode: Int = SubtitleTranslateLanguage.UNKNOWN.code,
    ): RecordInfo = RecordInfo(
        deviceAddress = "AABBCCDDEEFF",
        deviceFileName = "L0IHBAA1.ops",
        timestamp = 0L,
        displayName = "现场录音-1",
        duration = 0L,
        type = RecordType.LIVE_RECORDING,
        transcribeResultCode = transcribeResultCode,
        translateResultCode = translateResultCode,
        sourceLanguageCode = sourceLanguageCode,
        translateEnable = translateEnable,
        targetLanguageCode = targetLanguageCode,
        taskId = "task",
        folder = File(""),
        audioFile = null,
        subtitleFile = if (hasSubtitleFile) File("现场录音-1.srt") else null,
        cluster = 0,
    )
}
