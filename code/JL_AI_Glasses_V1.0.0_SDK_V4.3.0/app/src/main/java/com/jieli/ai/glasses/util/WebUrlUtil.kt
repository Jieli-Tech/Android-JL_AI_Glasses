package com.jieli.ai.glasses.util

import android.net.Uri

/**
 * WebUrlUtil
 *
 * @author zqjasonZhong
 * @since 2026/10/16
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 网页地址工具
 */
object WebUrlUtil {

    /**
     * 把服务端下发的下载地址规整成能交给浏览器的链接，取不出可用地址时返回 null
     *
     * 补 scheme 只是兜底。真正踩过的坑在解析侧：UpdateChecker 以前不做 JSON 反转义，下载地址里混进
     * `https:\/\/www.pgyer.com\/xxxx` 这种带反斜杠的形态，浏览器不认它是网址、当搜索词处理（详见
     * UpdateChecker.unescapeJson）。那处已修，这里再挡一道，免得将来服务端换个下发口径又漏过去。
     *
     * 补 scheme 的判据是"**解析不出 scheme**"，不是"不以 http 开头"：后者会把 `market://`、`pgyer://`
     * 这类非网页链接也改写成 https，反而更错。
     */
    fun toWebUri(url: String): Uri? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        val uri = Uri.parse(trimmed)
        return if (uri.scheme.isNullOrEmpty()) Uri.parse("https://$trimmed") else uri
    }
}
