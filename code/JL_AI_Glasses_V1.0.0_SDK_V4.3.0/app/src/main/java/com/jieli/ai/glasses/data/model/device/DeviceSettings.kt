package com.jieli.ai.glasses.data.model.device

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/**
 * DeviceSettings
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/28 17:17
 * note: 设备配置
 */
@Parcelize
class DeviceSettings(
    /**
     * 设备mac
     */
    val mac: String,
    /**
     * 是否同步消息
     */
    var isSyncMessage: Boolean = false,
    /**
     * 同步应用包名列表
     */
    val appPacketList: MutableList<String> = mutableListOf()
) : Parcelable {


    fun isValidApp(packetName: String): Boolean = appPacketList.contains(packetName)

    fun addApp(packetName: String) {
        if (!appPacketList.contains(packetName)) {
            appPacketList.add(packetName)
        }
    }

    fun removeApp(packetName: String) {
        appPacketList.remove(packetName)
    }

    fun cloneObject(): DeviceSettings {
        return DeviceSettings(mac, isSyncMessage, appPacketList.toMutableList())
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as DeviceSettings

        return mac == other.mac
    }

    override fun hashCode(): Int {
        return mac.hashCode()
    }


}