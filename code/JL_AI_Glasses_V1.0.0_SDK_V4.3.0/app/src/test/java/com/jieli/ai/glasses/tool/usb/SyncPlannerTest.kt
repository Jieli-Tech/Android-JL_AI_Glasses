package com.jieli.ai.glasses.tool.usb

import com.jieli.ai.glasses.tool.usb.bean.UsbFileInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * SyncPlanner / SyncManifest 的单元测试
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/28
 * note: 守的是**「哪些文件算未同步」这条口径**——判错的后果不对称：把已同步判成未同步只是白拷一次，
 *       把「用户编辑过的文件」判成未同步却会拿设备端原图把用户的编辑结果盖掉。所以下面的用例重点
 *       覆盖那几种「本地大小与设备端不一致」的情形。
 *
 * 文件按日期分目录存放，所以本地文件要建在 `gallery/<yyyyMMdd>/` 下。日期目录名一律用
 * [GalleryStorage.dateFolder] 推导，**不要硬编码**：同一时间戳在不同时区会落到不同日期，
 * 硬编码会让用例依赖跑测机器的时区。
 *
 * 全部跑在纯 JVM 上：只依赖 [File] 与临时目录，不碰 Android 框架，也不碰 libaums（[UsbFileInfo]
 * 刻意只持有文件名/大小/时间三个字段，不含设备句柄）。
 */
class SyncPlannerTest {

    companion object {

        private val DAY_MS = TimeUnit.DAYS.toMillis(1)

        /**
         * 一个固定的「某天某时」，避免用例随时间漂移
         */
        private const val BASE_TIME = 1_787_000_000_000L
    }

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var localDir: File

    private lateinit var manifestFile: File

    private lateinit var manifest: SyncManifest

    @Before
    fun setUp() {
        localDir = tempFolder.newFolder("gallery")
        manifestFile = File(localDir, ".sync_manifest.json")
        manifest = SyncManifest(manifestFile)
    }

    @Test
    fun emptyManifest_allDeviceFilesAreUnsynced() {
        val deviceFiles = listOf(
            usbFile("IMG_001.jpg", 100, BASE_TIME),
            usbFile("VID_001.mp4", 200, BASE_TIME)
        )

        val unsynced = SyncPlanner.pickUnsyncedAndRecord(deviceFiles, localDir, manifest)

        assertEquals(listOf("IMG_001.jpg", "VID_001.mp4"), unsynced.map { it.name })
    }

    @Test
    fun recordedAndLocalExists_isSynced() {
        writeLocalFile("IMG_001.jpg", 100, BASE_TIME)
        manifest.record(keyOf("IMG_001.jpg", BASE_TIME), 100)

        val unsynced = SyncPlanner.pickUnsyncedAndRecord(
            listOf(usbFile("IMG_001.jpg", 100, BASE_TIME)), localDir, manifest
        )

        assertTrue("已同步的文件不该再次出现在待同步列表里", unsynced.isEmpty())
    }

    @Test
    fun deviceSizeChanged_isUnsynced() {
        //设备端重录了同名文件：清单里记的还是旧大小，本地文件也在
        writeLocalFile("IMG_001.jpg", 100, BASE_TIME)
        manifest.record(keyOf("IMG_001.jpg", BASE_TIME), 100)

        val unsynced = SyncPlanner.pickUnsyncedAndRecord(
            listOf(usbFile("IMG_001.jpg", 150, BASE_TIME)), localDir, manifest
        )

        assertEquals(listOf("IMG_001.jpg"), unsynced.map { it.name })
    }

    @Test
    fun localFileEditedInApp_isStillSynced() {
        // 关键用例：用户在 App 内编辑过照片（MediaPreviewActivity 原地覆写，本地大小已变），
        // 但设备端文件没变。此时**不能**判成未同步，否则设备端原图会把编辑结果盖掉。
        writeLocalFile("IMG_001.jpg", 999, BASE_TIME)
        manifest.record(keyOf("IMG_001.jpg", BASE_TIME), 100)

        val unsynced = SyncPlanner.pickUnsyncedAndRecord(
            listOf(usbFile("IMG_001.jpg", 100, BASE_TIME)), localDir, manifest
        )

        assertTrue("本地被编辑过的文件不能被判成未同步", unsynced.isEmpty())
    }

    @Test
    fun localFileDeleted_isUnsynced() {
        //用户把本地文件删了：清单还记着，但本地没了，必须重新下载
        manifest.record(keyOf("IMG_001.jpg", BASE_TIME), 100)

        val unsynced = SyncPlanner.pickUnsyncedAndRecord(
            listOf(usbFile("IMG_001.jpg", 100, BASE_TIME)), localDir, manifest
        )

        assertEquals(listOf("IMG_001.jpg"), unsynced.map { it.name })
    }

    @Test
    fun localExistsButNoManifestEntry_isSynced() {
        // 清单丢失/首次升级：本地已有文件一律保守跳过，宁可漏同步也不覆盖用户文件
        writeLocalFile("IMG_001.jpg", 100, BASE_TIME)

        val unsynced = SyncPlanner.pickUnsyncedAndRecord(
            listOf(usbFile("IMG_001.jpg", 100, BASE_TIME)), localDir, manifest
        )

        assertTrue("清单无记录但本地存在时，应保守判为已同步", unsynced.isEmpty())
    }

    @Test
    fun pick_recordsDeviceSizeForNextRound() {
        //本次查询要把设备端大小登记下来，否则下一轮发现不了「设备端重录」
        writeLocalFile("IMG_001.jpg", 100, BASE_TIME)
        SyncPlanner.pickUnsyncedAndRecord(
            listOf(usbFile("IMG_001.jpg", 100, BASE_TIME)), localDir, manifest
        )

        assertTrue("本地存在的文件应被登记", manifest.contains(keyOf("IMG_001.jpg", BASE_TIME)))
        //登记后设备端变了就该被发现
        val next = SyncPlanner.pickUnsyncedAndRecord(
            listOf(usbFile("IMG_001.jpg", 120, BASE_TIME)), localDir, manifest
        )
        assertEquals(listOf("IMG_001.jpg"), next.map { it.name })
    }

    @Test
    fun pick_prunesEntriesForFilesGoneFromDevice() {
        manifest.record(keyOf("GONE.jpg", BASE_TIME), 100)
        writeLocalFile("IMG_001.jpg", 100, BASE_TIME)

        SyncPlanner.pickUnsyncedAndRecord(
            listOf(usbFile("IMG_001.jpg", 100, BASE_TIME)), localDir, manifest
        )

        assertFalse(
            "设备端已不存在的文件，其清单记录应被裁掉",
            manifest.contains(keyOf("GONE.jpg", BASE_TIME))
        )
        assertTrue(manifest.contains(keyOf("IMG_001.jpg", BASE_TIME)))
    }

    @Test
    fun sameNameDifferentDay_isUnsynced() {
        // 设备端隔天复用了同名文件：清单键与探测路径都带日期目录，所以旧记录不会把它当成
        // 「已同步」而漏掉——它会落到新的日期目录里，两份互不影响
        writeLocalFile("IMG_001.jpg", 100, BASE_TIME)
        manifest.record(keyOf("IMG_001.jpg", BASE_TIME), 100)

        val nextDay = BASE_TIME + DAY_MS
        val unsynced = SyncPlanner.pickUnsyncedAndRecord(
            listOf(usbFile("IMG_001.jpg", 100, nextDay)), localDir, manifest
        )

        assertEquals("隔天的同名文件应判为未同步", listOf("IMG_001.jpg"), unsynced.map { it.name })
        assertEquals(
            "应落在新的日期目录里，而不是覆盖旧的那份",
            GalleryStorage.dateFolder(nextDay),
            GalleryStorage.resolve(localDir, "IMG_001.jpg", nextDay).parentFile?.name
        )
    }

    @Test
    fun deviceMtimeChanged_rekeysAndRedownloads() {
        // 设备端改了 mtime（重格式化、批量拷贝）会让相对路径键整体失配。后果是重拷一遍，
        // 不会丢数据——这个用例把这个已知代价钉住，免得日后被当成 bug 排查
        writeLocalFile("IMG_001.jpg", 100, BASE_TIME)
        manifest.record(keyOf("IMG_001.jpg", BASE_TIME), 100)

        val shifted = BASE_TIME + DAY_MS
        val unsynced = SyncPlanner.pickUnsyncedAndRecord(
            listOf(usbFile("IMG_001.jpg", 100, shifted)), localDir, manifest
        )

        assertEquals(listOf("IMG_001.jpg"), unsynced.map { it.name })
    }

    @Test
    fun legacyFlatFile_isNotTreatedAsSynced() {
        // 改造前同步下来的文件平铺在 gallery/ 根下。相册会删掉它们，所以判定也不该认——
        // 认了就会永远不再同步，而那份文件又已经不可见
        File(localDir, "IMG_001.jpg").writeBytes(ByteArray(100))
        manifest.record("IMG_001.jpg", 100)

        val unsynced = SyncPlanner.pickUnsyncedAndRecord(
            listOf(usbFile("IMG_001.jpg", 100, BASE_TIME)), localDir, manifest
        )

        assertEquals("平铺旧文件不应算作已同步", listOf("IMG_001.jpg"), unsynced.map { it.name })
    }

    @Test
    fun manifest_saveAndLoadRoundTrip() {
        manifest.record(keyOf("IMG_001.jpg", BASE_TIME), 100)
        manifest.save()

        val reloaded = SyncManifest(manifestFile).also { it.load() }
        val key = keyOf("IMG_001.jpg", BASE_TIME)

        assertTrue(reloaded.contains(key))
        assertTrue(reloaded.isSynced(key, 100, localExists = true))
        assertFalse(reloaded.isSynced(key, 150, localExists = true))
    }

    @Test
    fun manifest_corruptedFile_fallsBackToEmptyAndKeepsLocalFiles() {
        //清单被写坏时按空清单处理：结果是「本地已有的都保守跳过」，不会误删也不会覆盖用户文件
        manifestFile.writeText("{ this is not json")
        val reloaded = SyncManifest(manifestFile).also { it.load() }

        assertEquals(0, reloaded.size())
        assertTrue(reloaded.isSynced(keyOf("IMG_001.jpg", BASE_TIME), 100, localExists = true))
        assertFalse(reloaded.isSynced(keyOf("IMG_001.jpg", BASE_TIME), 100, localExists = false))
    }

    @Test
    fun isSynced_missingLocalFileIsNeverSynced() {
        val key = keyOf("IMG_001.jpg", BASE_TIME)
        manifest.record(key, 100)

        assertFalse(manifest.isSynced(key, 100, localExists = false))
    }

    private fun keyOf(name: String, time: Long): String = GalleryStorage.relPath(name, time)

    private fun usbFile(name: String, size: Long, time: Long): UsbFileInfo =
        UsbFileInfo(name = name, size = size, lastModified = time)

    /**
     * 按新布局写本地文件：`gallery/<yyyyMMdd>/<name>`
     */
    private fun writeLocalFile(name: String, size: Int, time: Long) {
        val target = GalleryStorage.resolve(localDir, name, time)
        target.parentFile?.mkdirs()
        target.writeBytes(ByteArray(size))
    }
}
