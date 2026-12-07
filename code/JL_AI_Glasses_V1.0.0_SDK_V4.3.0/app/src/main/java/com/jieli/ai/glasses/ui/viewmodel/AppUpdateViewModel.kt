package com.jieli.ai.glasses.ui.viewmodel

import android.annotation.SuppressLint
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.jieli.ai.glasses.data.constant.Config
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.tool.http.UpdateChecker
import com.jieli.ai.glasses.ui.base.BaseViewModel
import com.jieli.ai.glasses.util.NetworkUtil
import com.jieli.ai.glasses.util.VersionUtil
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.bluetooth.utils.JL_Log

/**
 * App更新检测 ViewModel
 * 封装蒲公英版本检测逻辑，通过 LiveData 通知 UI 层
 *
 * @ClassName:      AppUpdateViewModel
 * @Description:    App更新检测业务逻辑
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/7/27 15:30
 */
class AppUpdateViewModel : BaseViewModel() {

    companion object {
        /** 检测更新 */
        const val OP_CHECK_UPDATE = 1

        /**
         * 检测失败：没有可用网络（没连网，或连着 WiFi 但出不去）
         *
         * 与 [StateResult] 默认的失败码 -1 分开，是为了让 UI 给出不同提示 —— 网络问题要用户去查网络，
         * 重试一次多半就好；服务端/数据问题重试没用。
         */
        const val CODE_NO_NETWORK = -2

        /**
         * 检测失败：网络通路正常，但请求没走通（弱网 / 服务端不可达）
         */
        const val CODE_NETWORK_ERROR = -3

        /**
         * 检测失败：蒲公英凭据未配置
         *
         * 外发工程默认不带 local.properties，构建注入的 PGYER_API_KEY / PGYER_APP_KEY 为空。
         * 不做短路的话会拿空 appKey 去请求三个备用域名，最终报成「网络错误」，误导排查方向。
         */
        const val CODE_NOT_CONFIGURED = -4
    }

    /**
     * 更新检测状态
     */
    private val _updateStateMLD = MutableLiveData<StateResult<UpdateChecker.UpdateInfo>>()
    val updateStateMLD: LiveData<StateResult<UpdateChecker.UpdateInfo>> = _updateStateMLD

    /**
     * 检测 App 更新
     *
     * 「有没有新版本」由本机自己比出来（见 [VersionUtil.isLowerVersion]），不直接采信服务端的
     * `buildHaveNewVersion`：那个值是蒲公英按**我们上报的版本**算的，上报口径一有偏差就会误判。
     *
     * @param manual true = 用户在「关于」页主动点「检查更新」。
     *               主动检查**必须出结果**，所以跳过「同版本同一天只弹一次」的去重 —— 否则用户刚关掉
     *               自动弹出的更新框、再主动点一次，今天就会被去重掉，什么都看不到（表现为「点了没反应」）。
     */
    fun checkAppUpdate(manual: Boolean = false) {
        if (!Config.ENABLE_APP_UPDATE) return
        // 凭据来自 local.properties 注入，外发工程默认没有：直接报「未配置」，
        // 不要用空 appKey 去跑 3 个备用域名（会被误报成网络错误）。
        val pgyerApiKey = ConfigKit.getInstance().getPgyerApiKey()
        val pgyerAppKey = ConfigKit.getInstance().getPgyerAppKey()
        if (pgyerApiKey.isEmpty() || pgyerAppKey.isEmpty()) {
            JL_Log.w(tag, "checkAppUpdate", "pgyer key not configured, skip. manual=$manual")
            _updateStateMLD.value = StateResult(
                OP_CHECK_UPDATE,
                StateResult.STATE_STOP,
                CODE_NOT_CONFIGURED,
                "pgyer key not configured"
            )
            return
        }
        // 上一次检测还没回来（弱网下最长要跑完 3 个备用域名，实测能到 20s+），这次点击直接丢弃。
        // 必须留痕：用户把 loading 点掉后再点一次，界面上什么都不会发生，只有这条日志能解释
        if (_updateStateMLD.value?.state == StateResult.STATE_WORKING) {
            JL_Log.w(tag, "checkAppUpdate", "already checking, ignore. manual=$manual")
            return
        }
        _updateStateMLD.value = StateResult(OP_CHECK_UPDATE, StateResult.STATE_WORKING)

        val context = getContext()
        val localVersionName = ViewUtil.getAppVersionName(context)
        val localVersionCode = ViewUtil.getAppVersion(context)
        val appUpdate = UpdateChecker(pgyerApiKey)

        // 检测是异步的，且失败可能落在页面退出之后（用户等不及返回了）。留一条起始痕迹，
        // 事后才能把「点了没反应」的时间点和后台那次检测对上
        JL_Log.i(tag, "checkAppUpdate", "start. manual=$manual, local=$localVersionName($localVersionCode)")

        appUpdate.check(
            pgyerAppKey,
            localVersionName,
            localVersionCode,
            "",
            object : UpdateChecker.Callback {

                override fun result(updateInfo: UpdateChecker.UpdateInfo?) {
                    if (updateInfo == null) {
                        _updateStateMLD.postValue(
                            StateResult(
                                OP_CHECK_UPDATE,
                                StateResult.STATE_STOP,
                                -1,
                                "update info is null"
                            )
                        )
                        return
                    }
                    val serverHaveNewVersion = updateInfo.buildHaveNewVersion
                    val needUpdate = VersionUtil.isLowerVersion(
                        localVersionCode,
                        localVersionName,
                        updateInfo.buildVersionNo.trim().toIntOrNull(),
                        updateInfo.buildVersion
                    )
                    //把本地比对结论写回，UI 层据此弹窗；强更也要求先有新版本，否则服务端一个错的
                    //强更标记会把「已是最新」的用户拦在更新页
                    updateInfo.buildHaveNewVersion = needUpdate
                    updateInfo.needForceUpdate = needUpdate && updateInfo.needForceUpdate
                    JL_Log.i(
                        tag, "checkAppUpdate",
                        "local=${localVersionName}($localVersionCode), " +
                                "server=${updateInfo.buildVersion}(${updateInfo.buildVersionNo}), " +
                                "serverHaveNewVersion=$serverHaveNewVersion, needUpdate=$needUpdate, " +
                                "needForceUpdate=${updateInfo.needForceUpdate}"
                    )

                    // 非强制更新时，同一版本同一天只弹窗一次（主动检查不受此限，见 [manual]）
                    if (!manual
                        && !updateInfo.needForceUpdate
                        && needUpdate
                        && !ConfigKit.getInstance().shouldShowAppUpdateDialog(updateKey(updateInfo))
                    ) {
                        _updateStateMLD.postValue(
                            StateResult(
                                OP_CHECK_UPDATE,
                                StateResult.STATE_STOP,
                                -1,
                                "same version already shown today"
                            )
                        )
                        return
                    }

                    _updateStateMLD.postValue(
                        StateResult(
                            OP_CHECK_UPDATE,
                            StateResult.STATE_STOP,
                            0,
                            data = updateInfo
                        )
                    )
                }

                override fun error(message: String?, networkError: Boolean) {
                    // 网络类再分一层：「没有可用通路」和「有通路但请求失败(弱网)」对用户是两件事 ——
                    // 前者要去开网，后者稍后重试即可。判据与 AIChatManager.notifySessionErrorTips 一致：
                    // 连着 WiFi 但出不去（拔了路由器上行网线、连上假热点）对用户就是「没网」，所以这里
                    // 带上 VALIDATED。VALIDATED 有「刚连上还没探测完」的窄窗口，但它只影响措辞，不影响
                    // 「这是不是网络问题」——那个由 networkError 说了算。
                    //
                    // 现场踩过：这里原先把所有失败都当「操作失败」抛给 UI，2026-10-15 的日志里 4 次失败
                    // 全是 DNS 解析不了 / TCP 连不出去，测试同学却以为更新功能坏了。
                    val hasNetwork = networkError && NetworkUtil.hasAvailableNetwork(getContext())
                    val validated = hasNetwork && NetworkUtil.isNetworkValidated(getContext())
                    val code = when {
                        !networkError -> -1
                        !hasNetwork || !validated -> CODE_NO_NETWORK
                        else -> CODE_NETWORK_ERROR
                    }
                    JL_Log.w(
                        tag, "checkAppUpdate",
                        "check failed. code=$code, networkError=$networkError, " +
                                "hasNetwork=$hasNetwork, validated=$validated, message=$message"
                    )
                    _updateStateMLD.postValue(
                        StateResult(
                            OP_CHECK_UPDATE,
                            StateResult.STATE_STOP,
                            code,
                            message
                        )
                    )
                }
            })
    }

    /**
     * 记录已弹窗的版本（用于"同版本同一天不重复弹窗"）
     *
     * @param updateInfo 当前弹窗的新版本信息
     */
    fun recordDismiss(updateInfo: UpdateChecker.UpdateInfo) {
        ConfigKit.getInstance().recordAppUpdateDismiss(updateKey(updateInfo))
    }

    /**
     * 弹窗去重用的版本标识
     *
     * 必须带上版本号：版本名长期不变，只用版本名做 key 的话，同一天再出一个新包也不会提示
     */
    private fun updateKey(updateInfo: UpdateChecker.UpdateInfo): String {
        return "${updateInfo.buildVersion}(${updateInfo.buildVersionNo})"
    }
}
