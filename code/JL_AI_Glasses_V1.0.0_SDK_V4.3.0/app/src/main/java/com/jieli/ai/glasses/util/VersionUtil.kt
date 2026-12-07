package com.jieli.ai.glasses.util

/**
 * VersionUtil
 *
 * @author zqjasonZhong
 * @since 2026/10/12
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 版本比较工具
 */
object VersionUtil {

    /**
     * 本机版本是否低于服务端版本
     *
     * 判据是「版本号或版本名任一更低」：本仓库的版本名长期停在 1.0.0、每出一个包只提 versionCode
     * （见 build.gradle.kts），只看版本名会漏掉所有测试包；反过来只改版本名的热修包也不能漏。
     *
     * @param localVersionCode 本机版本号
     * @param localVersionName 本机版本名
     * @param remoteVersionCode 服务端版本号，取不到传 null
     * @param remoteVersionName 服务端版本名
     */
    fun isLowerVersion(
        localVersionCode: Int,
        localVersionName: String,
        remoteVersionCode: Int?,
        remoteVersionName: String
    ): Boolean {
        if (remoteVersionCode != null && remoteVersionCode > localVersionCode) return true
        return compareVersionName(localVersionName, remoteVersionName) < 0
    }

    /**
     * 版本名逐段比较，返回 <0 表示 [local] 更旧
     *
     * 逐段按数字比（1.0.10 比 1.0.9 新，直接比字符串会反过来）；缺段按 0 补（1.0 == 1.0.0）；
     * 段里带非数字（beta 之类）就退化成字符串比较，避免整段判废 —— 不追求 semver 的预发布语义，
     * 那种包版本号也在涨，由 [isLowerVersion] 的版本号分支兜住。
     */
    fun compareVersionName(local: String, remote: String): Int {
        val localParts = local.trim().split('.', '-', '_')
        val remoteParts = remote.trim().split('.', '-', '_')
        for (index in 0 until maxOf(localParts.size, remoteParts.size)) {
            val localPart = localParts.getOrNull(index) ?: "0"
            val remotePart = remoteParts.getOrNull(index) ?: "0"
            val localNumber = localPart.toIntOrNull()
            val remoteNumber = remotePart.toIntOrNull()
            val result = if (localNumber != null && remoteNumber != null) {
                localNumber.compareTo(remoteNumber)
            } else {
                localPart.compareTo(remotePart)
            }
            if (result != 0) return result
        }
        return 0
    }
}
