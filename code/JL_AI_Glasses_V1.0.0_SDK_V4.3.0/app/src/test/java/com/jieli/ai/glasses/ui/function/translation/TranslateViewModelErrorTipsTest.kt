package com.jieli.ai.glasses.ui.function.translation

import com.jieli.ai.glasses.data.model.ai.AIError
import com.jieli.bluetooth.constant.ErrorCode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TranslateViewModel 网络类错误判定的单元测试
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/10/16
 * note: 守的是「弹哪句提示」的分水岭 —— 判成网络类就说「请检查网络」，判成非网络类才回落到
 *       「[AI翻译] 操作失败 + 错误码」。判错的方向有两种，代价不对称：
 *       把网络失败判成操作失败 = 用户看到的正是 2026-10-16 现场那句「操作失败 + Unable to resolve host」，
 *       一头雾水；把鉴权/参数失败判成网络失败 = 用户被支去查网络，白折腾。
 */
class TranslateViewModelErrorTipsTest {

    @Test
    fun isNetworkError_aiErrorNetworkRange() {
        //现场那次就是 1101(AST WebSocket 连不上)，必须认
        assertTrue(TranslateViewModel.isNetworkError(AIError.NETWORK_CONNECT_FAILED))
        assertTrue(TranslateViewModel.isNetworkError(AIError.NETWORK_DISCONNECTED))
        assertTrue(TranslateViewModel.isNetworkError(AIError.NETWORK_TIMEOUT))
    }

    @Test
    fun isNetworkError_aiErrorNetworkRangeCoversFutureCodes() {
        //按区间判而不是逐个枚举: 以后新增的网络码(1104…)要自动落进来，别等现场才发现又漏了
        assertTrue(TranslateViewModel.isNetworkError(1100))
        assertTrue(TranslateViewModel.isNetworkError(1104))
        assertTrue(TranslateViewModel.isNetworkError(1199))
        //区间外一格都不认
        assertFalse(TranslateViewModel.isNetworkError(1099))
        assertFalse(TranslateViewModel.isNetworkError(1200))
    }

    @Test
    fun isNetworkError_sdkIoException() {
        //非 AST 的音频流(MachineTranslation.translateAudioStream.onFailure)报的是 SDK 侧的 0x5002
        assertTrue(TranslateViewModel.isNetworkError(ErrorCode.SUB_ERR_IO_EXCEPTION))
    }

    @Test
    fun isNetworkError_notNetwork() {
        //鉴权 / 参数 / 服务端错误都不能被说成「请检查网络」
        assertFalse(TranslateViewModel.isNetworkError(AIError.AUTH_MISSING))
        assertFalse(TranslateViewModel.isNetworkError(AIError.AUTH_INVALID))
        assertFalse(TranslateViewModel.isNetworkError(AIError.PARAM_INVALID))
        assertFalse(TranslateViewModel.isNetworkError(AIError.SERVER_ERROR))
        assertFalse(TranslateViewModel.isNetworkError(AIError.SERVER_BUSY))
        //SDK 的通用操作失败(0x1011) —— 设备端拒绝、服务端提前关会话都走它
        assertFalse(TranslateViewModel.isNetworkError(ErrorCode.SUB_ERR_OP_FAILED))
        assertFalse(TranslateViewModel.isNetworkError(ErrorCode.ERR_NONE))
    }
}
