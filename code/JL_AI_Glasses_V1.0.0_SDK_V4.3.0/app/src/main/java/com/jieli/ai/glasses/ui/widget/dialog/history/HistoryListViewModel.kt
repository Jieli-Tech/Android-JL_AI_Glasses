package com.jieli.ai.glasses.ui.widget.dialog.history

import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.ui.base.BaseViewModel

/**
 * HistoryListViewModel
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/6/25 14:33
 * note: 历史记录列表逻辑实现
 */
class HistoryListViewModel : BaseViewModel() {

    private val configKit = ConfigKit.getInstance()


    fun isNeedHistoryListGuide(): Boolean {
        return configKit.isNeedFunctionGuide(ConfigKit.FUNC_HISTORY_LIST)
    }

    fun setNeedHistoryListGuide(need: Boolean) {
        configKit.setNeedFunctionGuide(ConfigKit.FUNC_HISTORY_LIST, need)
    }

}