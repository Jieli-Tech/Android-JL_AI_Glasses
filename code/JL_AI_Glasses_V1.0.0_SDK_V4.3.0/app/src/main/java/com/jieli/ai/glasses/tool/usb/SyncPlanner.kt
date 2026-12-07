package com.jieli.ai.glasses.tool.usb

import com.jieli.ai.glasses.tool.usb.bean.UsbFileInfo
import java.io.File

/**
 * SyncPlanner
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/9/28
 * note: 未同步文件的计算
 *
 * 整个同步流程里最容易出错、后果最严重（覆盖用户文件）的一段，单独抽成不依赖 Android 的纯逻辑，
 * 以便用纯 JVM 单测把口径钉死。判定规则见 [SyncManifest.isSynced]。
 */
object SyncPlanner {

    /**
     * 挑出未同步的文件，**并把本次查询到的设备端大小登记进清单**
     *
     * 判定与登记必须合并在一次遍历里：先判定再登记，顺序反了会把「设备端已变化」误判成一致
     * （[SyncManifest.record] 的注释里有同样的提醒）；合并同时省掉第二遍存在性探测。
     *
     * 清单键是 [GalleryStorage.relPath] 生成的相对路径 `<yyyyMMdd>/<name>`，存在性探测走
     * [GalleryStorage.resolve]，两者必须同源——文件按日期分目录存放，若这里还按平铺的
     * `localDir/<name>` 去探，每个已同步文件都会被判成「本地不存在」，于是每次插 OTG 都会把
     * 设备端全部文件重拷一遍。
     *
     * 调用方负责在返回后 `manifest.save()`——纯逻辑层不做磁盘写，否则单测就得处理真实文件。
     *
     * @param deviceFiles 设备端媒体文件（已过滤目录、隐藏文件与非媒体类型）
     * @param localDir    本地相册根目录（`gallery/`，不是日期目录）
     * @param manifest    已同步清单
     * @return 未同步的文件（顺序与 [deviceFiles] 一致）
     */
    fun pickUnsyncedAndRecord(
        deviceFiles: List<UsbFileInfo>,
        localDir: File,
        manifest: SyncManifest,
    ): List<UsbFileInfo> {
        val unsynced = mutableListOf<UsbFileInfo>()
        val deviceKeys = mutableSetOf<String>()
        for (file in deviceFiles) {
            val key = GalleryStorage.relPath(file.name, file.lastModified)
            val localExists = GalleryStorage.resolve(localDir, file.name, file.lastModified).exists()
            if (!manifest.isSynced(key, file.size, localExists)) {
                unsynced.add(file)
            }
            if (localExists) manifest.record(key, file.size)
            deviceKeys.add(key)
        }
        // 清单里已经不存在的设备文件，其记录不会再被用到，顺手裁掉避免清单无限膨胀
        manifest.prune(deviceKeys)
        return unsynced
    }
}
