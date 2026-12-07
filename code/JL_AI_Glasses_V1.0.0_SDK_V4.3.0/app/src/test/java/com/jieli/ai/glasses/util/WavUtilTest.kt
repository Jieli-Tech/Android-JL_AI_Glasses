package com.jieli.ai.glasses.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * WavUtil 的单元测试
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/10/14
 * note: 守的是**录音文件转 WAV 不能整段读进内存**这条：设备端 maxDuration 为 0 表示不限时长，
 *       实测出过 12.7 小时的录音，解成 PCM 是 1.46GB —— 旧的「readDataByFilePath + pcmToWav」
 *       会在 `ByteArray(input.available())` 上直接 OOM 把进程打死。
 *
 *       所以这里同时钉住两件事：流式转换的结果与一次性读写的**逐字节一致**（格式没被改写），
 *       以及超过 [FileUtil.readDataByFilePath] 上限的文件只能走流式那条路。
 */
class WavUtilTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    /** [FileUtil.readDataByFilePath] 的整段读入上限，见其 MAX_READ_IN_MEMORY_SIZE */
    private val readInMemoryLimit = 32 * 1024 * 1024

    /**
     * 流式转出来的 WAV 必须与一次性读写的**逐字节一致**
     *
     * 长度刻意取非缓冲整数倍，顺带覆盖最后一个不满缓冲的残块。
     */
    @Test
    fun pcmFileToWav_outputIsByteIdenticalToInMemoryWay() {
        val pcm = buildPcm(64 * 1024 + 7)
        val pcmFile = tempFolder.newFile("a.pcm").apply { writeBytes(pcm) }
        val streamingWav = File(tempFolder.root, "streaming.wav")
        val memoryWav = File(tempFolder.root, "memory.wav")

        assertTrue(WavUtil.pcmFileToWav(pcmFile.absolutePath, streamingWav.absolutePath))
        assertTrue(WavUtil.pcmToWav(pcm, memoryWav.absolutePath))

        assertArrayEquals(memoryWav.readBytes(), streamingWav.readBytes())
    }

    /**
     * 超过整段读入上限的文件：流式能转，一次性读会拒绝
     *
     * 真机上那条录音是 1.46GB，单测里没必要真写那么大 —— 稀疏文件只占位不落盘，越界一个字节即可。
     */
    @Test
    fun pcmFileToWav_overReadInMemoryLimit() {
        val pcmFile = tempFolder.newFile("big.pcm")
        RandomAccessFile(pcmFile, "rw").use { it.setLength(readInMemoryLimit + 1L) }

        assertEquals(0, FileUtil.readDataByFilePath(pcmFile.absolutePath).size)

        val wavFile = File(tempFolder.root, "big.wav")
        assertTrue(WavUtil.pcmFileToWav(pcmFile.absolutePath, wavFile.absolutePath))
        // WAV 相对 PCM 只多一个 44 字节头
        assertEquals(pcmFile.length() + 44L, wavFile.length())
    }

    @Test
    fun pcmFileToWav_invalidInput_returnsFalse() {
        val output = File(tempFolder.root, "out.wav").absolutePath
        assertFalse(WavUtil.pcmFileToWav(null, output))
        assertFalse(WavUtil.pcmFileToWav("", output))
        assertFalse(WavUtil.pcmFileToWav(File(tempFolder.root, "not-exist.pcm").absolutePath, output))
        assertFalse(WavUtil.pcmFileToWav(tempFolder.newFile("empty.pcm").absolutePath, output))
    }

    /**
     * 写出来的必须是标准 16 位单声道 PCM 头，且能被 [WavUtil.getWavDuration] 读回时长
     */
    @Test
    fun pcmFileToWav_writesStandardPcmHeader() {
        val pcm = buildPcm(32000) // 1 秒 @ 16kHz / 16bit / 单声道
        val pcmFile = tempFolder.newFile("h.pcm").apply { writeBytes(pcm) }
        val wavFile = File(tempFolder.root, "h.wav")

        assertTrue(WavUtil.pcmFileToWav(pcmFile.absolutePath, wavFile.absolutePath))

        val header = ByteBuffer.wrap(wavFile.readBytes(), 0, 44).order(ByteOrder.LITTLE_ENDIAN)
        val tag = ByteArray(4)
        header.get(tag)
        assertEquals("RIFF", String(tag))
        assertEquals(36 + pcm.size, header.int)
        header.get(tag)
        assertEquals("WAVE", String(tag))
        header.get(tag)
        assertEquals("fmt ", String(tag))
        assertEquals(16, header.int)
        assertEquals(1, header.short.toInt())        // PCM
        assertEquals(1, header.short.toInt())        // 单声道
        assertEquals(16000, header.int)
        assertEquals(32000, header.int)              // byteRate
        assertEquals(2, header.short.toInt())        // blockAlign
        assertEquals(16, header.short.toInt())       // 位深
        header.get(tag)
        assertEquals("data", String(tag))
        assertEquals(pcm.size, header.int)
        assertEquals(44 + pcm.size, wavFile.length().toInt())
        assertEquals(1, WavUtil.getWavDuration(wavFile.absolutePath))
    }

    /** 交错的正负样本，搬移错位时比全 0 更容易暴露 */
    private fun buildPcm(size: Int): ByteArray =
        ByteArray(size) { index -> ((index * 7) % 251 - 125).toByte() }
}
