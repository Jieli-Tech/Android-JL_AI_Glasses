package com.jieli.ai.glasses.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * VersionUtil 的单元测试
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/10/12
 * note: 守的是更新提示的判据 —— 本仓库的版本名长期停在 1.0.0、每出一个包只提 versionCode，只看版本名
 *       会漏掉所有测试包；只改版本名的热修包也不能漏。这两种漏判在真机上都要等下一个包才看得出来，
 *       而"该提示时不提示"和"已是最新却提示"都会被当成 App 更新的功能问题报上来。
 */
class VersionUtilTest {

    @Test
    fun isLowerVersion_onlyVersionCodeBumped() {
        //版本名不动、只提版本号: 本仓库的测试包就是这样，必须提示
        assertTrue(VersionUtil.isLowerVersion(40, "1.0.0", 41, "1.0.0"))
        //同一个包: 不能提示
        assertFalse(VersionUtil.isLowerVersion(41, "1.0.0", 41, "1.0.0"))
    }

    @Test
    fun isLowerVersion_onlyVersionNameBumped() {
        //版本号没动、只改了版本名(热修包): 也要提示
        assertTrue(VersionUtil.isLowerVersion(40, "1.0.0", 40, "1.0.1"))
        assertFalse(VersionUtil.isLowerVersion(40, "1.0.1", 40, "1.0.1"))
    }

    @Test
    fun isLowerVersion_localAheadOfServer() {
        //开发机上的包比服务端新: 不能反过来提示"有更新"
        assertFalse(VersionUtil.isLowerVersion(50, "1.0.0", 41, "1.0.0"))
        assertFalse(VersionUtil.isLowerVersion(41, "1.1.0", 41, "1.0.0"))
    }

    @Test
    fun isLowerVersion_remoteVersionCodeMissing() {
        //服务端没给版本号(字段缺失或不是数字)时退回版本名判断
        assertTrue(VersionUtil.isLowerVersion(40, "1.0.0", null, "1.0.1"))
        assertFalse(VersionUtil.isLowerVersion(40, "1.0.0", null, "1.0.0"))
    }

    @Test
    fun isLowerVersion_remoteVersionEmpty() {
        //服务端版本信息整个缺失: 不能凭空提示更新
        assertFalse(VersionUtil.isLowerVersion(40, "1.0.0", null, ""))
    }

    @Test
    fun compareVersionName_numericSegmentIsNotLexicographic() {
        //字符串比较会把 "1.0.10" 判成比 "1.0.9" 小
        assertTrue(VersionUtil.compareVersionName("1.0.9", "1.0.10") < 0)
        assertTrue(VersionUtil.compareVersionName("1.0.10", "1.0.9") > 0)
    }

    @Test
    fun compareVersionName_missingSegmentTreatedAsZero() {
        assertEquals(0, VersionUtil.compareVersionName("1.0", "1.0.0"))
        assertTrue(VersionUtil.compareVersionName("1.0", "1.0.1") < 0)
        assertEquals(0, VersionUtil.compareVersionName("1.0.0", "1.0.0"))
    }

    @Test
    fun compareVersionName_nonNumericSegment() {
        //带后缀的段退化成字符串比较(不追求 semver 预发布语义), 关键是别把整段判废:
        //"1.0.0" 与 "1.0.0-beta" 要能比出先后, 而不是一律算相等
        assertTrue(VersionUtil.compareVersionName("1.0.0", "1.0.0-beta") < 0)
        assertEquals(0, VersionUtil.compareVersionName("1.0.0-beta", "1.0.0-beta"))
    }
}
