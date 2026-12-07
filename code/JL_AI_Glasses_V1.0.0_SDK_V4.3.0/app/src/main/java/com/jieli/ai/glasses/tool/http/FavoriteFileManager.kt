package com.jieli.ai.glasses.tool.http

import android.content.Context
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.util.DeviceUtil

/**
 * 收藏文件管理器
 * 基于 SharedPreferences 持久化存储，按 **用户 UUID + 设备 MAC** 隔离收藏数据
 *
 * 一台设备的相册只属于它自己：换设备后旧设备的收藏不该跟着显示，解除配对后那些路径也再点不开，
 * 所以键里必须带 mac。mac 用 [DeviceUtil.formatDeviceAddress] 归一化（去冒号），与设备数据目录
 * `<userUUID>/<mac>/` 的口径一致。
 *
 * @ClassName:      FavoriteFileManager
 * @Description:     管理图片/视频文件的收藏状态，支持添加、移除、切换及批量操作
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/17 11:40
 */
class FavoriteFileManager private constructor() {

    companion object {
        private const val PREFS_NAME = "favorite_files"
        private const val KEY_FAVORITE_PREFIX = "fav_"

        @Volatile
        private var instance: FavoriteFileManager? = null

        fun getInstance(): FavoriteFileManager {
            return instance ?: synchronized(this) {
                instance ?: FavoriteFileManager().also { instance = it }
            }
        }
    }

    private val prefs by lazy {
        GlassesApplication.application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /** 内存缓存，避免频繁读写 SharedPreferences */
    private var cachedKey: String? = null
    private var cachedFavorites: MutableSet<String>? = null

    private fun getFavoritesKey(): String = buildFavoritesKey(DeviceUtil.getDeviceMac().orEmpty())

    private fun buildFavoritesKey(mac: String): String {
        val userId = getUserId()
        if (userId.isEmpty()) {
            //没登录时不能退化成 `fav__<mac>`——那会和历史遗留的空 uid 数据撞键，把别人的收藏读出来。
            //返回一个永不命中的键，等价于「没有收藏」。
            return ""
        }
        return "${KEY_FAVORITE_PREFIX}${userId}_${DeviceUtil.formatDeviceAddress(mac)}"
    }

    private fun loadFavorites(): MutableSet<String> {
        val key = getFavoritesKey()
        // 用户或设备一变，键就变了，重新加载
        if (key != cachedKey) {
            cachedKey = key
            cachedFavorites = prefs.getStringSet(key, emptySet())?.toMutableSet()
                ?: mutableSetOf()
        }
        return cachedFavorites!!
    }

    /**
     * 查询文件是否已收藏
     */
    fun isFavorite(filePath: String): Boolean {
        return loadFavorites().contains(filePath)
    }

    /**
     * 添加收藏
     * @return true 添加成功，false 已存在
     */
    fun addFavorite(filePath: String): Boolean {
        val set = loadFavorites()
        return if (set.add(filePath)) {
            persist(set)
            true
        } else {
            false
        }
    }

    /**
     * 移除收藏
     * @return true 移除成功，false 原本就不存在
     */
    fun removeFavorite(filePath: String): Boolean {
        val set = loadFavorites()
        return if (set.remove(filePath)) {
            persist(set)
            true
        } else {
            false
        }
    }

    /**
     * 切换收藏状态（有则删，无则加）
     * @return 切换后的新状态：true=已收藏, false=未收藏
     */
    fun toggleFavorite(filePath: String): Boolean {
        val set = loadFavorites()
        return if (set.contains(filePath)) {
            set.remove(filePath)
            persist(set)
            false
        } else {
            set.add(filePath)
            persist(set)
            true
        }
    }

    /**
     * 批量添加收藏
     * @param filePaths 文件路径集合
     * @return 实际新增的数量
     */
    fun addFavorites(filePaths: Collection<String>): Int {
        val set = loadFavorites()
        var count = 0
        filePaths.forEach { if (set.add(it)) count++ }
        if (count > 0) persist(set)
        return count
    }

    /**
     * 批量移除收藏
     * @param filePaths 文件路径集合
     * @return 实际移除的数量
     */
    fun removeFavorites(filePaths: Collection<String>): Int {
        val set = loadFavorites()
        var count = 0
        filePaths.forEach { if (set.remove(it)) count++ }
        if (count > 0) persist(set)
        return count
    }

    /**
     * 移除若干地址所标识设备的全部收藏
     *
     * 解除配对 / 恢复出厂时用：设备数据目录被整棵删掉，它的收藏键也一并清掉，否则重新配对同一台设备
     * 会把一堆点不开的死路径捡回来（「收藏」Tab 会空着还一直显示）。
     *
     * 传**同一台设备的各个地址别名**（`DeviceUtil.getHistoryDeviceAddresses`）：落键时用的是当时
     * `getDeviceMac()` 给的那一个形态，别名逐个试一遍才不会漏。
     *
     * @param macs 设备地址集合（带不带冒号都行，内部会归一化）
     * @return 实际移除的收藏键数量
     */
    fun removeFavoritesOfDevices(macs: Collection<String>): Int {
        val keys = macs.filter { it.isNotEmpty() }.map { buildFavoritesKey(it) }.toSet()
        val editor = prefs.edit()
        var removed = 0
        for (key in prefs.all.keys) {
            if (keys.contains(key)) {
                editor.remove(key)
                removed++
            }
        }
        if (removed > 0) {
            editor.apply()
            //缓存里可能正留着被删掉的这一份，置空强制下次重新加载
            cachedKey = null
        }
        return removed
    }

    /**
     * 获取所有收藏的文件路径
     */
    fun getFavorites(): Set<String> = loadFavorites().toSet()

    /**
     * 获取收藏数量
     */
    fun getFavoriteCount(): Int = loadFavorites().size

    /**
     * 清空当前用户的所有收藏
     */
    fun clearAll() {
        val set = loadFavorites()
        if (set.isNotEmpty()) {
            set.clear()
            persist(set)
        }
    }

    fun getUserId(): String {
        return ConfigKit.getInstance().getUserUUID()
    }

    private fun persist(set: MutableSet<String>) {
        prefs.edit().putStringSet(getFavoritesKey(), set.toHashSet()).apply()
    }
}