package com.jieli.ai.glasses.util

import com.jieli.ai.glasses.util.FileUtil
import com.jieli.bluetooth.utils.JL_Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * WavUtil
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: WAV文件工具类 - PCM/WAV互转, 合并, 获取时长
 */
object WavUtil {

    private const val TAG = "WavUtil"
    private const val RIFF_SIZE_OFFSET = 4
    private const val DATA_SIZE_OFFSET = 40
    private const val WAV_HEADER_SIZE = 44

    /**
     * WAV 的 data 块长度字段是 32 位，再扣掉 RIFF 头本身能表达的余量
     */
    private const val MAX_WAV_DATA_SIZE = 0xFFFFFFFFL - 36

    /**
     * 流式转换的读写缓冲
     */
    private const val COPY_BUFFER_SIZE = 64 * 1024

    fun isWavFile(path: String?): Boolean {
        if (path.isNullOrEmpty()) return false
        return path.endsWith(".wav", ignoreCase = true)
    }

    fun pcmToWav(pcmData: ByteArray?, wavFilePath: String?,
                 sampleRate: Int = 16000, channels: Int = 1, bitDepth: Int = 16): Boolean {
        if (pcmData == null || pcmData.isEmpty() || wavFilePath == null) return false
        var fos: FileOutputStream? = null
        var ret = false
        try {
            fos = FileOutputStream(wavFilePath)
            writeWavHeader(fos, pcmData.size, sampleRate, channels, bitDepth)
            fos.write(pcmData)
            ret = true
        } catch (e: Exception) {
            JL_Log.w(TAG, "pcmToWav", "Exception : ${e.message}")
        } finally {
            fos?.close()
        }
        return ret
    }

    /**
     * PCM 文件转 WAV 文件（边读边写，内存占用与文件大小无关）
     *
     * 与 [pcmToWav] 的区别：那个要求调用方先把整段 PCM 读成 ByteArray。设备录音动辄几百 MB，
     * 一次分配就会 OOM —— 实测 1.46GB 的 PCM 直接把进程打死（见 [FileUtil.readDataByFilePath]）。
     * WAV 相对 PCM 只多 44 字节头，所以这里可以先按文件长度写头、再把 PCM 原样搬过去。
     *
     * @param pcmFilePath PCM 文件路径
     * @param wavFilePath 输出 WAV 文件路径
     * @return 是否转换成功
     */
    fun pcmFileToWav(pcmFilePath: String?, wavFilePath: String?,
                     sampleRate: Int = 16000, channels: Int = 1, bitDepth: Int = 16): Boolean {
        if (pcmFilePath.isNullOrEmpty() || wavFilePath.isNullOrEmpty()) return false
        val pcmFile = File(pcmFilePath)
        val dataSize = if (pcmFile.isFile) pcmFile.length() else 0L
        if (dataSize <= 0L || dataSize > MAX_WAV_DATA_SIZE) {
            JL_Log.w(TAG, "pcmFileToWav", "invalid pcm size: $dataSize, path: $pcmFilePath")
            return false
        }
        var ret = false
        try {
            FileInputStream(pcmFile).use { fis ->
                FileOutputStream(wavFilePath).use { fos ->
                    writeWavHeader(fos, dataSize.toInt(), sampleRate, channels, bitDepth)
                    val buffer = ByteArray(COPY_BUFFER_SIZE)
                    while (true) {
                        val read = fis.read(buffer)
                        if (read <= 0) break
                        fos.write(buffer, 0, read)
                    }
                }
            }
            ret = true
        } catch (e: Exception) {
            JL_Log.w(TAG, "pcmFileToWav", "Exception : ${e.message}")
        }
        return ret
    }

    fun getWavDuration(filePath: String?): Int {
        if (filePath == null) return 0
        try {
            RandomAccessFile(filePath, "r").use { file ->
                val riff = ByteArray(4)
                file.read(riff)
                if (String(riff, 0, 4) != "RIFF") return 0
                file.seek(8)
                val wave = ByteArray(4)
                file.read(wave)
                if (String(wave, 0, 4) != "WAVE") return 0

                while (file.filePointer < file.length()) {
                    val chunkId = ByteArray(4)
                    if (file.read(chunkId) != chunkId.size) break
                    val chunkName = String(chunkId, 0, 4)
                    val chunkSize = Integer.reverseBytes(file.readInt())

                    if (chunkName == "fmt ") {
                        val audioFormat = java.lang.Short.reverseBytes(file.readShort()).toInt()
                        val numChannels = java.lang.Short.reverseBytes(file.readShort()).toInt()
                        val sampleRate = Integer.reverseBytes(file.readInt())
                        val byteRate = Integer.reverseBytes(file.readInt())
                        val blockAlign = java.lang.Short.reverseBytes(file.readShort()).toInt()
                        val bitsPerSample = java.lang.Short.reverseBytes(file.readShort()).toInt()
                        file.seek(file.filePointer + chunkSize - 16)

                        while (file.filePointer < file.length()) {
                            val dataChunkId = ByteArray(4)
                            file.read(dataChunkId)
                            val dataChunkName = String(dataChunkId, 0, 4)
                            val dataSize = Integer.reverseBytes(file.readInt())
                            if (dataChunkName == "data") {
                                return Math.round(dataSize.toFloat() / byteRate)
                            } else {
                                file.seek(file.filePointer + dataSize)
                            }
                        }
                    } else {
                        file.seek(file.filePointer + chunkSize)
                    }
                }
            }
        } catch (_: Exception) {}
        return 0
    }

    fun mergeWavFiles(wavFile1: String, wavFile2: String): Boolean {
        var targetRAF: RandomAccessFile? = null
        var sourceFIS: FileInputStream? = null
        try {
            targetRAF = RandomAccessFile(wavFile1, "rw")
            sourceFIS = FileInputStream(wavFile2)
            if (targetRAF.length() < 44 || sourceFIS.available() < 44) return false

            val headData = ByteArray(44)
            targetRAF.read(headData)
            val targetHeader = readWavHeader(headData)
            sourceFIS.read(headData)
            val sourceHeader = readWavHeader(headData)

            if (!targetHeader.isCompatibleWith(sourceHeader)) return false

            val newDataSize = targetHeader.dataSize + sourceHeader.dataSize
            val newRiffSize = 36 + newDataSize

            targetRAF.seek(targetRAF.length())
            sourceFIS.skip(WAV_HEADER_SIZE.toLong())
            val buffer = ByteArray(8192)
            var bytesRead: Int
            while ((sourceFIS.read(buffer).also { bytesRead = it }) != -1) {
                targetRAF.write(buffer, 0, bytesRead)
            }

            targetRAF.seek(RIFF_SIZE_OFFSET.toLong())
            targetRAF.writeInt(Integer.reverseBytes(newRiffSize))
            targetRAF.seek(DATA_SIZE_OFFSET.toLong())
            targetRAF.writeInt(Integer.reverseBytes(newDataSize))
            return true
        } catch (e: Exception) {
            return false
        } finally {
            targetRAF?.close()
            sourceFIS?.close()
        }
    }

    /**
     * 写 44 字节标准 WAV 头（PCM 格式，fmt 块长 16）
     */
    private fun writeWavHeader(output: OutputStream, dataSize: Int,
                               sampleRate: Int, channels: Int, bitDepth: Int) {
        val byteRate = sampleRate * channels * bitDepth / 8
        val blockAlign = channels * bitDepth / 8
        writeString(output, "RIFF")
        writeInt(output, 36 + dataSize)
        writeString(output, "WAVE")
        writeString(output, "fmt ")
        writeInt(output, 16)
        writeShort(output, 1)
        writeShort(output, channels.toShort())
        writeInt(output, sampleRate)
        writeInt(output, byteRate)
        writeShort(output, blockAlign.toShort())
        writeShort(output, bitDepth.toShort())
        writeString(output, "data")
        writeInt(output, dataSize)
    }

    private fun writeInt(output: OutputStream, value: Int) {
        output.write(value and 0xFF)
        output.write((value shr 8) and 0xFF)
        output.write((value shr 16) and 0xFF)
        output.write((value shr 24) and 0xFF)
    }

    private fun writeShort(output: OutputStream, value: Short) {
        output.write(value.toInt() and 0xFF)
        output.write((value.toInt() shr 8) and 0xFF)
    }

    private fun writeString(output: OutputStream, value: String) {
        output.write(value.toByteArray(StandardCharsets.UTF_8))
    }

    private fun readWavHeader(headData: ByteArray): WavHeader {
        val buffer = ByteBuffer.wrap(headData)
        buffer.order(ByteOrder.LITTLE_ENDIAN)
        val header = WavHeader()
        val buf = ByteArray(4)
        buffer.get(buf); header.riffTag = String(buf)
        header.riffSize = buffer.int
        buffer.get(buf); header.waveTag = String(buf)
        buffer.get(buf); header.fmtTag = String(buf)
        header.fmtSize = buffer.int
        header.audioFormat = buffer.short
        header.numChannels = buffer.short
        header.sampleRate = buffer.int
        header.byteRate = buffer.int
        header.blockAlign = buffer.short
        header.bitsPerSample = buffer.short
        buffer.get(buf); header.dataTag = String(buf)
        header.dataSize = buffer.int
        return header
    }

    private class WavHeader {
        var riffTag: String = ""
        var riffSize: Int = 0
        var waveTag: String = ""
        var fmtTag: String = ""
        var dataTag: String = ""
        var fmtSize: Int = 0
        var audioFormat: Short = 0
        var numChannels: Short = 0
        var sampleRate: Int = 0
        var byteRate: Int = 0
        var blockAlign: Short = 0
        var bitsPerSample: Short = 0
        var dataSize: Int = 0

        fun isCompatibleWith(other: WavHeader): Boolean {
            return audioFormat == other.audioFormat &&
                    numChannels == other.numChannels &&
                    sampleRate == other.sampleRate &&
                    bitsPerSample == other.bitsPerSample
        }
    }
}
