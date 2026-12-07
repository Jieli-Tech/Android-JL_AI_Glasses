package com.jieli.ai.glasses.tool.usb

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.jieli.bluetooth.utils.JL_Log
import java.io.File

/**
 * SyncManifest
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/9/28
 * note: 已同步文件清单（相对路径 -> 设备端字节数）
 *
 * 清单是「要不要重新下载」的唯一依据。没有它就只能靠「本地是否存在同名文件」判断，
 * 而用户一旦在 App 内编辑过照片（MediaPreviewActivity 会原地覆写、字节数随之变化），
 * 下次插入 OTG 时设备端的原图就会被当成「本地没有的新文件」拷回来，把编辑结果盖掉。
 *
 * 键是 [GalleryStorage.relPath] 生成的**相对路径** `<yyyyMMdd>/<name>`，不是裸文件名：
 * 文件按日期分目录存放，键里必须带上目录才能 O(1) 定位到本地文件；顺带也消解了「设备端
 * 隔天复用了同名文件」的歧义。
 *
 * 判定规则（[isSynced]）刻意偏向「宁可漏同步，不可覆盖用户文件」：
 *
 * | 本地存在 | 清单记录 | 结果 |
 * |---|---|---|
 * | 否 | — | 未同步（下载） |
 * | 是 | 无 | **已同步**（保守跳过，不覆盖本地） |
 * | 是 | 大小一致 | 已同步 |
 * | 是 | 大小不一致 | 未同步（设备端重录过，重新下载覆盖） |
 *
 * 第二行是安全兜底：清单丢失/损坏/首次升级时，本地已有文件一律不碰——最坏情况是漏掉
 * 一次「设备端重录了同名文件」，而不是丢掉用户的编辑。清单文件损坏按「空清单」处理。
 *
 * 清单文件落在相册根目录（`.sync_manifest.json`，不属于任何日期目录），因此解除配对时随设备
 * 目录一起被 `DeviceDataCleaner` 清掉，不需要额外的清理链路。
 */
class SyncManifest(private val manifestFile: File) {

    companion object {
        private const val TAG = "SyncManifest"
    }

    /**
     * 文件名 -> 设备端字节数
     */
    private val entries = mutableMapOf<String, Long>()

    /**
     * 从磁盘载入清单
     *
     * 文件不存在、读失败或 JSON 损坏都按空清单处理（见类注释的兜底口径）。
     */
    fun load() {
        entries.clear()
        if (!manifestFile.exists() || !manifestFile.isFile) return
        try {
            val json = manifestFile.readText()
            if (json.isBlank()) return
            val type = object : TypeToken<MutableMap<String, Long>>() {}.type
            val data: MutableMap<String, Long>? = Gson().fromJson(json, type)
            if (data != null) entries.putAll(data)
        } catch (e: Exception) {
            JL_Log.e(TAG, "load", "fail to read manifest: $e, reset to empty")
            entries.clear()
        }
    }

    /**
     * 把清单写回磁盘
     *
     * 先写临时文件再改名：清单被写坏会退化成「空清单」，而空清单意味着所有本地已存在的文件
     * 都按「保守跳过」处理——虽然不会覆盖用户文件，但会永久漏掉后续的设备端变化。改名是原子的，
     * 中途断电/被杀进程只会留下一个可丢弃的临时文件。
     */
    fun save() {
        try {
            manifestFile.parentFile?.mkdirs()
            val tmpFile = File(manifestFile.parentFile, "${manifestFile.name}.tmp")
            tmpFile.writeText(Gson().toJson(entries))
            if (!tmpFile.renameTo(manifestFile)) {
                //改名失败（部分文件系统不支持覆盖改名）时退回直接写，至少保证内容不丢
                manifestFile.writeText(Gson().toJson(entries))
                tmpFile.delete()
            }
        } catch (e: Exception) {
            JL_Log.e(TAG, "save", "fail to write manifest: $e")
        }
    }

    /**
     * 判断设备端文件是否已经同步过
     *
     * @param key         相对路径（[GalleryStorage.relPath]）
     * @param deviceSize  设备端字节数
     * @param localExists 本地是否已存在该文件
     * @return true 表示已同步，无需重新下载
     */
    fun isSynced(key: String, deviceSize: Long, localExists: Boolean): Boolean {
        if (!localExists) return false
        val recorded = entries[key] ?: return true
        return recorded == deviceSize
    }

    /**
     * 登记设备端字节数
     *
     * 必须在 [isSynced] **之后**调用：先判定再登记，否则本次查询会把「设备端已变化」
     * 误判成一致。登记后下次查询才能发现设备端重录了同名文件。
     */
    fun record(key: String, deviceSize: Long) {
        entries[key] = deviceSize
    }

    /**
     * 清单里是否已有该文件的记录
     */
    fun contains(key: String): Boolean = entries.containsKey(key)

    /**
     * 裁掉不在 [keepKeys] 里的记录
     *
     * 设备端已删除的文件，其记录再也不会被读到（判定还要配合本地存在性），留着只会让清单无限膨胀。
     * 只保留「设备端当前存在的文件」是安全的：万一某文件被裁掉后设备端又重新录了一个同名文件，
     * 由于清单无记录，会走 [isSynced] 的保守分支跳过——宁可漏同步，不覆盖本地。
     */
    fun prune(keepKeys: Set<String>) {
        entries.keys.retainAll(keepKeys)
    }

    /**
     * 清空内存中的清单（不写盘）
     */
    fun clear() {
        entries.clear()
    }

    /**
     * 清单条目数
     */
    fun size(): Int = entries.size
}
