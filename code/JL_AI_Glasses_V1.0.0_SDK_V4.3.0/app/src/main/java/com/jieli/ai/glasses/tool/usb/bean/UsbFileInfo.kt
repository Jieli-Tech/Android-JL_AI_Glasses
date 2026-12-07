package com.jieli.ai.glasses.tool.usb.bean

/**
 * UsbFileInfo
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/9/28
 * note: 设备 U 盘上的媒体文件（查询结果的快照）
 *
 * 刻意不持有 libaums 的 `UsbFile` 句柄：一是查询结果要交给 UI 展示与单元测试，混入
 * 设备句柄会让纯 JVM 测试没法构造；二是设备关闭后句柄即失效，快照与句柄分开管理更安全。
 * 拷贝用的句柄由 [com.jieli.ai.glasses.tool.usb.UsbManager] 单独按文件名持有。
 *
 * @param name         文件名
 * @param size         字节数（未同步判定的依据）
 * @param lastModified 设备端修改时间，仅用于展示与排序，**不参与未同步判定**（FAT 时间戳精度只有 2 秒）
 */
data class UsbFileInfo(
    val name: String,
    val size: Long,
    val lastModified: Long,
)
