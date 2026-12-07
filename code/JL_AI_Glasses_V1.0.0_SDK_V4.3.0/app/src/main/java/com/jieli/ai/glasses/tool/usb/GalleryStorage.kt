package com.jieli.ai.glasses.tool.usb

import com.jieli.bluetooth.utils.JL_Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * GalleryStorage
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/9/28
 * note: 相册目录布局规则（`<userUUID>/<mac>/gallery/<yyyyMMdd>/<file>`）
 *
 * 设备文件同步进来时按创建时间分日期目录存放。**这是写入方（[UsbManager]）与读取方
 * （相册分页、媒体预览）之间的契约**，两边必须走同一套规则，否则会出现「明明同步过却
 * 判为未同步、每次插 OTG 都重拷一遍」这类静默错乱。
 *
 * 刻意不放进 `util/FileUtil`：那个类引了 Android 类型，而这段规则要留在纯 JVM 层才测得动。
 *
 * 日期一律取**设备端 `lastModified()`**（同步时会 `setLastModified` 原样保留），因此目录名与
 * 界面上的 `dateFormated` 同源，天然一致。
 */
object GalleryStorage {

    private const val TAG = "GalleryStorage"

    /**
     * 日期目录名格式
     *
     * 定宽且零填充，所以字符串字典序即时间序，枚举目录时可以直接按名字排序。
     */
    const val PATTERN_DATE_FOLDER = "yyyyMMdd"

    private const val DATE_FOLDER_LENGTH = 8

    /**
     * 格式化器按线程隔离
     *
     * 同步协程（写）与分页协程（读）会并发用到这里；`SimpleDateFormat` 不是线程安全的。
     * 固定用 [Locale.US] 而不是默认 locale：阿拉伯语/天城文等 locale 会输出非 ASCII 数字，
     * 既过不了 [isDateFolderName] 的校验，也会毁掉字典序。
     */
    private val dateFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat(PATTERN_DATE_FOLDER, Locale.US).apply { isLenient = false }
    }

    /**
     * 由创建时间戳取日期目录名
     */
    fun dateFolder(timeMillis: Long): String = dateFormat.get()!!.format(Date(timeMillis))

    /**
     * 相对路径 `<yyyyMMdd>/<name>`
     *
     * 用作已同步清单的键：它同时表达「哪个文件」与「在哪个日期目录」，查找仍是 O(1)。
     */
    fun relPath(name: String, timeMillis: Long): String = "${dateFolder(timeMillis)}/$name"

    /**
     * 该文件在本地应处的位置
     */
    fun resolve(localDir: File, name: String, timeMillis: Long): File =
        File(File(localDir, dateFolder(timeMillis)), name)

    /**
     * 是否是一个合法的日期目录名
     *
     * 严格到「8 位 ASCII 数字」且能被解析成真实日期：不严格的话，任意 8 位数字目录都会被当成
     * 日期目录混进相册枚举结果里。ASCII 判断不用 `Char.isDigit()`——它对阿拉伯-印度数字等
     * 非 ASCII 数字也返回 true。
     */
    fun isDateFolderName(name: String): Boolean {
        if (name.length != DATE_FOLDER_LENGTH) return false
        if (!name.all { it in '0'..'9' }) return false
        return try {
            //回格式化比对，挡掉 "20261301" 这类格式对、日期不存在的名字
            val format = dateFormat.get()!!
            format.parse(name)?.let { format.format(it) == name } == true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * 枚举日期目录，新的在前
     *
     * 只认 [isDateFolderName] 通过的子目录，于是根目录下的平铺旧文件与 `.sync_manifest.json`
     * 被自然排除。
     */
    fun enumerateDateFolders(localDir: File): List<File> {
        val children = localDir.listFiles() ?: return emptyList()
        return children
            .filter { it.isDirectory && isDateFolderName(it.name) }
            .sortedByDescending { it.name }
    }

    /**
     * 清掉 `gallery/` 根目录下的历史平铺媒体文件
     *
     * 日期目录是后加的，改造前同步下来的文件直接堆在根目录里，既不在新的布局里也不再被相册
     * 枚举到。删掉它们，让设备端在下次插入 OTG 时按日期目录重新同步一遍。
     *
     * 只删**媒体文件**：`.sync_manifest.json` 与日期子目录都要留着。
     *
     * @param isMedia 按扩展名判断是否媒体文件（由调用方注入，避免本类依赖 Android）
     * @return 删除的文件数
     */
    fun cleanLegacyFlatFiles(localDir: File, isMedia: (String) -> Boolean): Int {
        val children = localDir.listFiles() ?: return 0
        var deleted = 0
        for (child in children) {
            if (!child.isFile) continue
            val extension = child.name.substringAfterLast(".", "")
            if (!isMedia(extension)) continue
            if (child.delete()) {
                deleted++
            } else {
                JL_Log.w(TAG, "cleanLegacyFlatFiles", "fail to delete legacy file: ${child.path}")
            }
        }
        return deleted
    }

    /**
     * 收掉空掉的日期目录
     *
     * 目录是同步时按日期建的，把里面的文件删光后目录本身会留着：相册枚举虽然会跳过空目录（读出来
     * 0 条），但 `gallery/` 下会越堆越多，用户从文件管理器看进去也是一片空文件夹。
     *
     * 只收 [isDateFolderName] 通过的日期目录——根目录与 `.sync_manifest.json` 一律不动。读不出内容的
     * 目录（`listFiles` 返回 null）也不动：分不清「真的是空」还是「读不了」，宁可留着。
     *
     * @return 删掉的目录数
     */
    fun pruneEmptyDateFolders(localDir: File): Int {
        var deleted = 0
        for (folder in enumerateDateFolders(localDir)) {
            val children = folder.listFiles() ?: continue
            if (children.isNotEmpty()) continue
            if (folder.delete()) {
                deleted++
            } else {
                JL_Log.w(TAG, "pruneEmptyDateFolders", "fail to delete empty folder: ${folder.path}")
            }
        }
        return deleted
    }
}
