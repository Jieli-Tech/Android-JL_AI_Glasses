package com.jieli.ai.glasses.data.constant

/**
 * Config
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/25
 * note: 配置宏定义
 */
object Config {


    /// UI配置

    /**
     * 是否复用短信验证码
     */
    const val REUSE_SMS_CODE = false

    /**
     * 是否使能APP更新功能
     */
    const val ENABLE_APP_UPDATE = true

    /**
     * 是否显示AI改进计划
     */
    const val SHOW_AI_PLAN = false

    /**
     * 是否不过滤设备
     */
    const val UNFILTERED_DEVICE = false


    /**
     * 流式翻译录音,true:AI录音-流式语音识别,false:AI录音-录音文件识别
     */
    const val AI_RECORD_STREAM = true

}