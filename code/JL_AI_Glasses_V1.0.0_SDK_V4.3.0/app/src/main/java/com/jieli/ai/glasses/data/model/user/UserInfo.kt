package com.jieli.ai.glasses.data.model.user

import android.os.Parcelable
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig
import kotlinx.parcelize.Parcelize

/**
 * UserInfo
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/10/9 18:46
 * note: 登录用户信息
 *
 * **UID 是「已登录」的唯一凭据**：相册、录音、收藏这些用户态目录都按 UID 分段，没有 UID 就没有
 * 用户目录。所以各处判断「能不能用用户态功能」统一看 [isValid]，不要再去问 HTTP 层那个
 * 「本地有没有 token」的标记。
 *
 * token 刻意不放在这里：它由 `HttpClient` / `TokenInterceptor` 独占管理，放进来就成了第二个
 * 事实来源，两边不同步必然是 bug。
 */
@Parcelize
data class UserInfo(
    /**
     * 用户ID；空串表示未登录
     */
    val uid: String = "",
    /**
     * 用户名
     */
    val userName: String = "",
    /**
     * 头像 URL
     */
    val avatar: String = "",
    /**
     * 手机号
     */
    val mobile: String = "",
    /**
     * 性别
     */
    val gender: String = "",
    /**
     * 生日
     */
    val birthday: String = "",
) : Parcelable {

    /**
     * UID 非空才算有效的登录用户
     */
    val isValid: Boolean get() = uid.isNotEmpty()

    override fun toString(): String {
        return AIConfig.gson.toJson(this)
    }

}
