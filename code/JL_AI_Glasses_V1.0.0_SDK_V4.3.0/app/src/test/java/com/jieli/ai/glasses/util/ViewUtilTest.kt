package com.jieli.ai.glasses.util

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * ViewUtil 的单元测试
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/10/13
 * note: 守的是录音时长的显示格式 —— 它是每秒跳动的秒表，`%2d` 这种空格补位会渲染出 " 0: 0"，
 *       看着不像时间；位数还会随秒数变，文字宽度每秒抖一下。这类问题只有在真机盯着看才看得见。
 */
class ViewUtilTest {

    @Test
    fun formatSecond_padsToMmSs() {
        assertEquals("00:00", ViewUtil.formatSecond(0))
        assertEquals("00:05", ViewUtil.formatSecond(5))
        assertEquals("01:05", ViewUtil.formatSecond(65))
        assertEquals("59:59", ViewUtil.formatSecond(3599))
    }

    @Test
    fun formatSecond_switchesToHhMmSsPastOneHour() {
        assertEquals("01:00:00", ViewUtil.formatSecond(3600))
        assertEquals("01:01:01", ViewUtil.formatSecond(3661))
    }
}
