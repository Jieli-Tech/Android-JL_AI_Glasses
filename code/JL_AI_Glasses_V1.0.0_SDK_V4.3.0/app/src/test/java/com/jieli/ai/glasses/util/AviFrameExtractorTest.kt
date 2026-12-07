package com.jieli.ai.glasses.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * AviFrameExtractor 的单元测试
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/30
 * note: 守的是「从 MJPEG AVI 里抠出第一帧」这条逻辑。用例都用合成 AVI 构造，不依赖设备上的真实文件。
 *
 * 合成 AVI 的结构照真实文件来：`RIFF/AVI ` → `LIST hdrl`（里面塞个 JUNK 模拟要跳过的块）→
 * `LIST movi` → 若干 `00dc` 帧块。
 */
class AviFrameExtractorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun firstFrameJpeg_returnsFirstVideoFrame() {
        val first = jpeg(0x11, 0x22, 0x33)
        val second = jpeg(0x44, 0x55, 0x66)
        val file = avi(
            hdrlChunk(),
            moviChunk(chunk("00dc", first), chunk("00dc", second)),
        )

        assertArrayEquals("应取第一帧，而不是后面的", first, AviFrameExtractor.firstFrameJpeg(file))
    }

    @Test
    fun firstFrameJpeg_skipsNonJpegVideoChunk() {
        //00db 是未压缩帧（DIB），载荷不是 JPEG，必须跳过继续往后找
        val raw = byteArrayOf(0x00, 0x01, 0x02, 0x03)
        val jpeg = jpeg(0x77)
        val file = avi(moviChunk(chunk("00db", raw), chunk("00dc", jpeg)))

        assertArrayEquals(jpeg, AviFrameExtractor.firstFrameJpeg(file))
    }

    @Test
    fun firstFrameJpeg_skipsAudioChunks() {
        val jpeg = jpeg(0x77)
        val file = avi(moviChunk(chunk("01wb", byteArrayOf(0x00, 0x00)), chunk("00dc", jpeg)))

        assertArrayEquals("音频块（wb）不该被当成帧", jpeg, AviFrameExtractor.firstFrameJpeg(file))
    }

    @Test
    fun firstFrameJpeg_handlesOddSizedChunkPadding() {
        //奇数长度的块后面会补一个填充字节，不按对齐走就会读错下一个块头
        val filler = byteArrayOf(0x01, 0x02, 0x03)
        val jpeg = jpeg(0x77)
        val file = avi(moviChunk(chunk("00dc", filler), chunk("00dc", jpeg)))

        assertArrayEquals("奇数块之后仍要能对齐到下一块", jpeg, AviFrameExtractor.firstFrameJpeg(file))
    }

    @Test
    fun firstFrameJpeg_skipsChunksBeforeMovi() {
        //hdrl 里塞一个很大的 JUNK，验证游走是跳块而不是顺序扫
        val jpeg = jpeg(0x77)
        val file = avi(
            hdrlChunk(chunk("JUNK", ByteArray(4096))),
            chunk("INFO", ByteArray(64)),
            moviChunk(chunk("00dc", jpeg)),
        )

        assertArrayEquals(jpeg, AviFrameExtractor.firstFrameJpeg(file))
    }

    @Test
    fun firstFrameJpeg_rejectsNonAviFile() {
        val file = tempFolder.newFile("not_avi.bin").apply {
            writeBytes(ByteArray(4096) { 0x5A })
        }

        assertNull("不是 RIFF/AVI 就该直接放弃", AviFrameExtractor.firstFrameJpeg(file))
    }

    @Test
    fun firstFrameJpeg_rejectsRiffWithoutAviTag() {
        //RIFF 但类型不是 AVI（比如 WAV）
        val body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0).array()
        val file = tempFolder.newFile("not_avi2.bin").apply {
            writeBytes("RIFF".toByteArray(Charsets.US_ASCII) + body + "WAVE".toByteArray())
        }

        assertNull(AviFrameExtractor.firstFrameJpeg(file))
    }

    @Test
    fun firstFrameJpeg_withoutMoviReturnsNull() {
        val file = avi(hdrlChunk(chunk("JUNK", ByteArray(32))))

        assertNull("没有 movi 列表就没有视频帧", AviFrameExtractor.firstFrameJpeg(file))
    }

    @Test
    fun firstFrameJpeg_withoutJpegFrameReturnsNull() {
        val file = avi(moviChunk(chunk("00db", byteArrayOf(0x00, 0x01, 0x02, 0x03))))

        assertNull("帧块都不是 JPEG 时应返回 null", AviFrameExtractor.firstFrameJpeg(file))
    }

    @Test
    fun firstFrameJpeg_truncatedFileReturnsNull() {
        //块头声明 1MB，但文件里没那么多——不能去分配那么大的数组，更不能越界读
        val file = avi()
        file.appendBytes("00dc".toByteArray(Charsets.US_ASCII))
        file.appendBytes(leInt(1024 * 1024))

        assertNull(AviFrameExtractor.firstFrameJpeg(file))
    }

    @Test
    fun firstFrameJpeg_tinyFileReturnsNull() {
        val file = tempFolder.newFile("tiny.bin").apply { writeBytes(byteArrayOf(0x52, 0x49)) }

        assertNull(AviFrameExtractor.firstFrameJpeg(file))
    }

    @Test
    fun firstFrameJpeg_missingFileReturnsNull() {
        assertNull(AviFrameExtractor.firstFrameJpeg(File(tempFolder.root, "nope.avi")))
    }

    /**
     * 合成一张最小的「JPEG」
     *
     * 解析器只认 `FFD8FF` 开头，不真的解码，所以塞几个特征字节就够。
     */
    private fun jpeg(vararg tail: Int): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()) + ByteArray(tail.size) { tail[it].toByte() }

    private fun chunk(id: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(id.toByteArray(Charsets.US_ASCII))
        out.write(leInt(payload.size))
        out.write(payload)
        //奇数长度补一个填充字节
        if (payload.size and 1 == 1) out.write(0)
        return out.toByteArray()
    }

    private fun list(type: String, vararg chunks: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        body.write(type.toByteArray(Charsets.US_ASCII))
        chunks.forEach { body.write(it) }
        return chunk("LIST", body.toByteArray())
    }

    private fun hdrlChunk(vararg chunks: ByteArray): ByteArray = list("hdrl", *chunks)

    private fun moviChunk(vararg chunks: ByteArray): ByteArray = list("movi", *chunks)

    private fun avi(vararg chunks: ByteArray): File {
        val body = ByteArrayOutputStream()
        body.write("AVI ".toByteArray(Charsets.US_ASCII))
        chunks.forEach { body.write(it) }
        val payload = body.toByteArray()

        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        out.write(leInt(payload.size))
        out.write(payload)

        return tempFolder.newFile("sample.avi").apply { writeBytes(out.toByteArray()) }
    }

    private fun leInt(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
}
