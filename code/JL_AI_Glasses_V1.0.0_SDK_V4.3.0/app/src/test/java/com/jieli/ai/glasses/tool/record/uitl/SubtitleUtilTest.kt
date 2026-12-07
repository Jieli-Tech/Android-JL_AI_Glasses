package com.jieli.ai.glasses.tool.record.uitl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SubtitleUtil 解析的单元测试
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/10/16
 * note: 守的是「一条有效字幕都没解析出来」这条分界线 —— 上层拿它判「转写成功」还是「未识别到说话人」
 *       （见 TranscribeAudioTask.onAsrCompleted / AIRecordManager.executeJob）。判成「有字幕」但内容
 *       是空串，界面就是「转写成功」+ 一片空白，而这条记录会被标成已转写、再点也进不了转写弹窗。
 */
class SubtitleUtilTest {

    @Test
    fun parseDouBaoStreamRawJson_silentAudio_returnsEmpty() {
        //现场 2026-10-16 静音录音的原样响应：既没有 utterances，text 也是空串
        val json = """{"audio_info":{"duration":10398},"result":""" +
                """{"additions":{"log_id":"20261016160546D9CAF0AF1076645216A6"},"text":""}}"""
        val list = SubtitleUtil.parseDouBaoStreamRawJsonToSubtitleList(json)
        assertEquals(0, list.subtitleList.size)
    }

    @Test
    fun parseDouBaoStreamRawJson_blankTextFallback_returnsEmpty() {
        //只有空白的「全文回退」同样不算有效字幕，别落成一条看不见的条目
        val json = """{"result":{"text":"   "}}"""
        assertEquals(0, SubtitleUtil.parseDouBaoStreamRawJsonToSubtitleList(json).subtitleList.size)
    }

    @Test
    fun parseDouBaoStreamRawJson_textFallback_returnsOne() {
        //没有分句信息但有全文：回退成一条，说话人固定 1
        val json = """{"result":{"text":"您好，我是您的 AI 助手。"}}"""
        val list = SubtitleUtil.parseDouBaoStreamRawJsonToSubtitleList(json)
        assertEquals(1, list.subtitleList.size)
        assertEquals("您好，我是您的 AI 助手。", list.subtitleList[0].content)
        assertEquals("1", list.subtitleList[0].personNum)
    }

    @Test
    fun parseDouBaoStreamRawJson_utterances_parsesSpeakerAndTime() {
        val json = """{"result":{"utterances":[""" +
                """{"additions":{"speaker_id":"0"},"text":"今天天气。","start_time":3060,"end_time":5868},""" +
                """{"additions":{"speaker_id":"1"},"text":"适合出门。","start_time":6000,"end_time":9000}]}}"""
        val list = SubtitleUtil.parseDouBaoStreamRawJsonToSubtitleList(json)
        assertEquals(2, list.subtitleList.size)
        //speaker_id 0/1 → 展示用 1/2
        assertEquals("1", list.subtitleList[0].personNum)
        assertEquals("2", list.subtitleList[1].personNum)
        assertEquals(3060L, list.subtitleList[0].startTime)
        assertEquals(5868L, list.subtitleList[0].endTime)
        assertEquals(0, list.subtitleList[0].sentenceId)
        assertEquals(1, list.subtitleList[1].sentenceId)
    }

    @Test
    fun parseDouBaoStreamRawJson_skipsBlankUtterancesAndKeepsSentenceIdContinuous() {
        //中间夹一条空文本(服务端偶发): 跳过它，但后面那条的 sentenceId 要接着排，不能留空洞
        val json = """{"result":{"utterances":[""" +
                """{"text":"第一句","start_time":0,"end_time":100},""" +
                """{"text":"","start_time":100,"end_time":200},""" +
                """{"text":"第三句","start_time":200,"end_time":300}]}}"""
        val list = SubtitleUtil.parseDouBaoStreamRawJsonToSubtitleList(json)
        assertEquals(2, list.subtitleList.size)
        assertEquals("第一句", list.subtitleList[0].content)
        assertEquals("第三句", list.subtitleList[1].content)
        assertEquals(0, list.subtitleList[0].sentenceId)
        assertEquals(1, list.subtitleList[1].sentenceId)
    }

    @Test
    fun parseDouBaoStreamRawJson_wrappedPayloadMsg() {
        //外层包裹 payload_msg 的老格式要照样能解
        val json = """{"payload_msg":{"result":{"text":"包裹在里层的文本"}}}"""
        val list = SubtitleUtil.parseDouBaoStreamRawJsonToSubtitleList(json)
        assertEquals(1, list.subtitleList.size)
        assertEquals("包裹在里层的文本", list.subtitleList[0].content)
    }

    @Test
    fun parseDouBaoStreamRawJson_nullText_doesNotThrow() {
        //JSON null 走 asString 会抛 UnsupportedOperationException，被外层 catch 成「0 条」——
        //结果虽同，但会掩盖真正的解析错误，所以这里按空串收口
        val json = """{"result":{"text":null}}"""
        assertTrue(SubtitleUtil.parseDouBaoStreamRawJsonToSubtitleList(json).subtitleList.isEmpty())
    }

    @Test
    fun parseDouBaoStreamRawJson_emptyOrGarbage_returnsEmpty() {
        assertTrue(SubtitleUtil.parseDouBaoStreamRawJsonToSubtitleList("").subtitleList.isEmpty())
        assertTrue(SubtitleUtil.parseDouBaoStreamRawJsonToSubtitleList("{}").subtitleList.isEmpty())
        assertTrue(
            SubtitleUtil.parseDouBaoStreamRawJsonToSubtitleList("not a json")
                .subtitleList.isEmpty()
        )
    }
}
