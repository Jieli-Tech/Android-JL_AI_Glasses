package com.jieli.ai.glasses.util

import com.jieli.bluetooth.utils.JL_Log
import java.io.File
import java.io.RandomAccessFile

/**
 * AviFrameExtractor
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/9/30
 * note: 从 MJPEG 编码的 AVI 里抠出第一帧 JPEG
 *
 * **为什么需要它**：Android 的 `MediaMetadataRetriever` 没有 AVI 解复用器（AVI 不在官方支持的容器
 * 列表里），所以 Glide / ImageLoader 这些走 `MediaMetadataRetriever` 的加载器对 AVI 一律取不到帧。
 * 手机端能正常播放与这条路无关——播放走的是 ijkplayer/ffmpeg。
 *
 * 而眼镜录出来的 AVI 是 **MJPEG**：每个视频帧块（`00dc`）的载荷本身就是一张完整 JPEG（`FFD8`…
 * `FFD9`，尺寸与 `avih` 里的 dwWidth/dwHeight 一致），抠出来直接交给 `BitmapFactory` 就能解，不需要
 * 任何解码器。
 *
 * 纯字节处理、不依赖 Android 类型，可以直接单测。
 */
object AviFrameExtractor {

    private const val TAG = "AviFrameExtractor"

    /**
     * 单个帧块的读取上限
     *
     * MJPEG 一帧通常几十 KB。设上限是为了挡住「块头读错、size 变成天文数字」时的一次巨量分配。
     */
    private const val MAX_FRAME_BYTES = 4 * 1024 * 1024

    private const val TAG_RIFF = "RIFF"
    private const val TAG_AVI = "AVI "
    private const val TAG_LIST = "LIST"
    private const val TAG_MOVI = "movi"

    /**
     * 视频帧块的 FourCC 后缀
     *
     * 块 id 形如 `00dc` / `01dc`，前两位是流号，`dc` = compressed video data。
     */
    private const val FOURCC_VIDEO_SUFFIX = "dc"

    private const val HEADER_BYTES = 12
    private const val CHUNK_HEADER_BYTES = 8

    /**
     * 取第一帧 JPEG
     *
     * 从 `RIFF/AVI ` 头开始按块游走，跳过 `hdrl`/`INFO`/`JUNK` 找到 `movi` 列表，再在里面找第一个
     * 载荷是 JPEG 的视频帧块。全程只读块头与那一帧的数据，**不整读文件**——AVI 可能很大。
     *
     * @return JPEG 字节；不是 AVI、结构损坏、或没找到 JPEG 帧时返回 null
     */
    fun firstFrameJpeg(file: File): ByteArray? = try {
        RandomAccessFile(file, "r").use { firstFrameJpeg(it) }
    } catch (e: Exception) {
        JL_Log.w(TAG, "firstFrameJpeg", "failed for ${file.path}: $e")
        null
    }

    private fun firstFrameJpeg(raf: RandomAccessFile): ByteArray? {
        val length = raf.length()
        if (length < HEADER_BYTES) return null
        val header = ByteArray(HEADER_BYTES)
        raf.readFully(header)
        if (!header.hasTag(0, TAG_RIFF) || !header.hasTag(8, TAG_AVI)) return null

        var offset = HEADER_BYTES.toLong()
        while (offset + CHUNK_HEADER_BYTES <= length) {
            raf.seek(offset)
            val id = raf.readTag()
            val size = raf.readIntLe()
            val dataStart = offset + CHUNK_HEADER_BYTES
            //size 是 32 位有符号，损坏的文件可能读出负数；越界也一并挡掉
            if (size < 0 || dataStart + size > length) return null
            if (id == TAG_LIST && raf.readTag() == TAG_MOVI) {
                return firstJpegIn(raf, offset + HEADER_BYTES, dataStart + size)
            }
            //块按偶数字节对齐：奇数长度后面补一个填充字节
            offset = dataStart + size + (size and 1)
        }
        return null
    }

    /**
     * 在 `movi` 列表里找第一个 JPEG 帧
     *
     * 只认载荷确实是 JPEG 的块：`00db` 那种未压缩帧（DIB）也带 `dc/db` 后缀，靠 [isJpeg] 挡掉。
     */
    private fun firstJpegIn(raf: RandomAccessFile, start: Long, end: Long): ByteArray? {
        var offset = start
        while (offset + CHUNK_HEADER_BYTES <= end) {
            raf.seek(offset)
            val id = raf.readTag()
            val size = raf.readIntLe()
            val dataStart = offset + CHUNK_HEADER_BYTES
            if (size <= 0 || dataStart + size > end) return null
            if (id.endsWith(FOURCC_VIDEO_SUFFIX) && size <= MAX_FRAME_BYTES) {
                val payload = ByteArray(size)
                raf.readFully(payload)
                if (payload.isJpeg()) return payload
            }
            offset = dataStart + size + (size and 1)
        }
        return null
    }

    private fun RandomAccessFile.readTag(): String {
        val bytes = ByteArray(4)
        readFully(bytes)
        return String(bytes, Charsets.US_ASCII)
    }

    /**
     * 读 32 位小端整数
     *
     * RIFF 的块长度一律小端，且**不带对齐**（`readInt()` 是大端）。
     */
    private fun RandomAccessFile.readIntLe(): Int {
        val bytes = ByteArray(4)
        readFully(bytes)
        return (bytes[0].toInt() and 0xFF) or
                ((bytes[1].toInt() and 0xFF) shl 8) or
                ((bytes[2].toInt() and 0xFF) shl 16) or
                ((bytes[3].toInt() and 0xFF) shl 24)
    }

    private fun ByteArray.hasTag(offset: Int, tag: String): Boolean {
        if (offset + tag.length > size) return false
        for (i in tag.indices) {
            if (this[offset + i] != tag[i].code.toByte()) return false
        }
        return true
    }

    /**
     * 是否是 JPEG
     *
     * `FFD8` 是 SOI，紧跟着的 `FF` 是下一个标记的前缀——三个字节一起判，避免把恰好以 `FFD8` 开头的
     * 二进制数据误认成图片。
     */
    private fun ByteArray.isJpeg(): Boolean =
        size >= 3 &&
                this[0] == 0xFF.toByte() &&
                this[1] == 0xD8.toByte() &&
                this[2] == 0xFF.toByte()
}
