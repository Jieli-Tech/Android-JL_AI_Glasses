package com.jieli.ai.glasses.util

import android.media.AudioFormat
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * PcmKit - PCM工具类
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 立体声PCM分离等工具方法
 */
object PcmKit {

    /**
     * 分离立体声PCM数据(默认PCM_16Bit)
     *
     * @return byte[2][] — [0]=左声道, [1]=右声道
     */
    fun splitStereoPcmData(pcmData: ByteArray): Array<ByteArray> {
        return splitStereoPcmData(pcmData, AudioFormat.ENCODING_PCM_16BIT)
    }

    /**
     * 分离立体声PCM数据
     *
     * @param pcmData 立体声PCM数据
     * @param bitRate 编码深度(字节数), e.g. PCM_16BIT=2
     * @return byte[2][] — [0]=左声道, [1]=右声道
     */
    fun splitStereoPcmData(pcmData: ByteArray, bitRate: Int): Array<ByteArray> {
        if (pcmData.size < bitRate * 2) return arrayOf(ByteArray(0), ByteArray(0))
        val leftData = ByteArrayOutputStream()
        val rightData = ByteArrayOutputStream()
        val dataBuf = ByteBuffer.wrap(pcmData)
        val buf = ByteArray(bitRate * 2)
        try {
            while (dataBuf.remaining() >= buf.size) {
                dataBuf.get(buf)
                leftData.write(buf.copyOfRange(0, bitRate))
                rightData.write(buf.copyOfRange(bitRate, bitRate * 2))
            }
        } catch (_: Exception) {}
        return arrayOf(leftData.toByteArray(), rightData.toByteArray())
    }
}
