package com.jieli.ai.glasses.tool.usb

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
 * GalleryStorage 的单元测试
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/28
 * note: 守的是**相册目录布局这条契约**——写入方（UsbManager）与读取方（相册分页/预览）各算一次
 *       日期目录，算得不一样就会出现「明明同步过却判为未同步、每次插 OTG 都重拷」的静默错乱。
 *
 * 时间戳一律用 [GalleryStorage.dateFolder] 反推期望值，**不要硬编码目录名**：`dateFolder(0)` 在
 * UTC 以东是 19700101、以西是 19691231，硬编码会让用例依赖跑测机器的时区。
 */
class GalleryStorageTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var localDir: File

    @Before
    fun setUp() {
        localDir = tempFolder.newFolder("gallery")
    }

    @Test
    fun dateFolder_isEightAsciiDigitsAndStable() {
        val samples = listOf(0L, 1_700_000_000_000L, 1_787_000_000_000L)
        for (time in samples) {
            val folder = GalleryStorage.dateFolder(time)
            assertEquals("应为 8 位", 8, folder.length)
            assertTrue("应全为 ASCII 数字: $folder", folder.all { it in '0'..'9' })
            assertTrue("自己产出的目录名必须能通过校验: $folder", GalleryStorage.isDateFolderName(folder))
            assertEquals("同一时间戳应得到同一目录名", folder, GalleryStorage.dateFolder(time))
        }
    }

    @Test
    fun dateFolder_differsAcrossDays() {
        val day = TimeUnit.DAYS.toMillis(1)
        val base = 1_787_000_000_000L
        assertFalse(
            "相隔两天的文件不应落进同一目录",
            GalleryStorage.dateFolder(base) == GalleryStorage.dateFolder(base + 2 * day)
        )
    }

    @Test
    fun relPath_and_resolve_pointToSameFile() {
        val time = 1_787_000_000_000L
        val rel = GalleryStorage.relPath("IMG_001.jpg", time)

        assertEquals(
            "相对路径应由日期目录与文件名拼成",
            "${GalleryStorage.dateFolder(time)}/IMG_001.jpg",
            rel
        )
        assertEquals(
            "resolve 与 relPath 必须指向同一个位置",
            File(localDir, rel).absolutePath,
            GalleryStorage.resolve(localDir, "IMG_001.jpg", time).absolutePath
        )
    }

    @Test
    fun isDateFolderName_acceptsRealDates() {
        assertTrue(GalleryStorage.isDateFolderName("20260928"))
        assertTrue(GalleryStorage.isDateFolderName("19700101"))
        assertTrue(GalleryStorage.isDateFolderName("20260228"))
    }

    @Test
    fun isDateFolderName_rejectsMalformed() {
        //长度不对
        assertFalse(GalleryStorage.isDateFolderName("2026010"))
        assertFalse(GalleryStorage.isDateFolderName("202601001"))
        assertFalse(GalleryStorage.isDateFolderName(""))
        //非数字
        assertFalse(GalleryStorage.isDateFolderName("abcdefgh"))
        assertFalse(GalleryStorage.isDateFolderName("2026-09-2"))
        assertFalse(GalleryStorage.isDateFolderName("2026 928"))
        //8 位数字但日期不存在
        assertFalse("13 月不是合法日期", GalleryStorage.isDateFolderName("20261301"))
        assertFalse("2 月 30 日不是合法日期", GalleryStorage.isDateFolderName("20260230"))
        assertFalse("0 月不是合法日期", GalleryStorage.isDateFolderName("20260001"))
    }

    @Test
    fun isDateFolderName_rejectsNonAsciiDigits() {
        // 阿拉伯-印度数字：Char.isDigit() 会返回 true，必须靠 ASCII 区间挡掉——
        // 否则 locale 相关的格式化会把它们写进目录名，字典序随之失效
        val arabicIndic = "٢٠٢٦٠٩٢٨"
        assertEquals("前提：确实是 8 个字符", 8, arabicIndic.length)
        assertFalse(GalleryStorage.isDateFolderName(arabicIndic))
    }

    @Test
    fun enumerateDateFolders_keepsOnlyDateDirsSortedDesc() {
        listOf("20250101", "20260101", "20260928").forEach { localDir.resolve(it).mkdirs() }
        localDir.resolve("notadate").mkdirs()
        localDir.resolve("IMG_0001.jpg").writeBytes(ByteArray(1))
        localDir.resolve(".sync_manifest.json").writeText("{}")

        val names = GalleryStorage.enumerateDateFolders(localDir).map { it.name }

        assertEquals(
            "只保留日期目录，且新的在前",
            listOf("20260928", "20260101", "20250101"),
            names
        )
    }

    @Test
    fun enumerateDateFolders_missingDirReturnsEmpty() {
        assertTrue(GalleryStorage.enumerateDateFolders(File(localDir, "nope")).isEmpty())
    }

    @Test
    fun cleanLegacyFlatFiles_deletesMediaAndKeepsManifestAndDateDirs() {
        val legacyImage = localDir.resolve("IMG_0001.jpg").apply { writeBytes(ByteArray(4)) }
        val legacyVideo = localDir.resolve("VID_0001.mp4").apply { writeBytes(ByteArray(4)) }
        val manifest = localDir.resolve(".sync_manifest.json").apply { writeText("{}") }
        val dateDir = localDir.resolve("20260928").apply { mkdirs() }
        val keptInDateDir = dateDir.resolve("IMG_0002.jpg").apply { writeBytes(ByteArray(4)) }

        val deleted = GalleryStorage.cleanLegacyFlatFiles(localDir) { ext ->
            ext.lowercase() in setOf("jpg", "mp4")
        }

        assertEquals("应删掉两个根目录媒体文件", 2, deleted)
        assertFalse(legacyImage.exists())
        assertFalse(legacyVideo.exists())
        assertTrue("清单要保留", manifest.exists())
        assertTrue("日期目录要保留", dateDir.exists())
        assertTrue("日期目录里的文件不能被误删", keptInDateDir.exists())
    }

    @Test
    fun cleanLegacyFlatFiles_nothingToDelete() {
        localDir.resolve("20260928").mkdirs()
        localDir.resolve(".sync_manifest.json").writeText("{}")

        //谓词要真实：只有媒体扩展名才算媒体，否则清单也会被当成待删文件
        assertEquals(0, GalleryStorage.cleanLegacyFlatFiles(localDir) { ext ->
            ext.lowercase() in setOf("jpg", "mp4")
        })
        assertTrue("清单不能被删", localDir.resolve(".sync_manifest.json").exists())
    }

    @Test
    fun pruneEmptyDateFolders_deletesOnlyEmptyOnes() {
        val empty = localDir.resolve("20260928").apply { mkdirs() }
        val kept = localDir.resolve("20260927").apply { mkdirs() }
        val keptFile = kept.resolve("IMG_0001.jpg").apply { writeBytes(ByteArray(4)) }
        val notADateDir = localDir.resolve("notadate").apply { mkdirs() }
        val manifest = localDir.resolve(".sync_manifest.json").apply { writeText("{}") }

        val deleted = GalleryStorage.pruneEmptyDateFolders(localDir)

        assertEquals("只该收掉那个空日期目录", 1, deleted)
        assertFalse(empty.exists())
        assertTrue("有文件的目录不能动", kept.exists())
        assertTrue("目录里的文件不能动", keptFile.exists())
        assertTrue("非日期目录不能动", notADateDir.exists())
        assertTrue("清单不能动", manifest.exists())
    }

    @Test
    fun pruneEmptyDateFolders_deletesAllEmptyOnes() {
        val folders = listOf("20250101", "20260101", "20260928").map {
            localDir.resolve(it).apply { mkdirs() }
        }

        assertEquals(3, GalleryStorage.pruneEmptyDateFolders(localDir))
        assertTrue("空目录应被收干净", folders.none { it.exists() })
    }

    @Test
    fun pruneEmptyDateFolders_nothingToDo() {
        localDir.resolve("20260928").resolve("IMG_0001.jpg").apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(4))
        }
        localDir.resolve(".sync_manifest.json").writeText("{}")

        assertEquals(0, GalleryStorage.pruneEmptyDateFolders(localDir))
        assertTrue(localDir.resolve("20260928").exists())
    }

    @Test
    fun pruneEmptyDateFolders_missingDirReturnsZero() {
        assertEquals(0, GalleryStorage.pruneEmptyDateFolders(File(localDir, "nope")))
    }
}
