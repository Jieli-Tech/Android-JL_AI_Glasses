package com.jieli.ai.glasses.data.model.ota

/**
 * OtaServiceMessage
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/20 9:58
 * note: OTA服务器信息
 */
class OtaServiceMessage(
    val uid: String,
    val name: String,
    val version: String,
    val size: Long,
    val url: String,
    val hash: String,
    val content: String) {
}