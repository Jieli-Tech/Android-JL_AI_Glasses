package com.jieli.ai.glasses.data.constant

/**
 * Constants
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/25
 * note: 常量定义
 */
object Constants {

    /**
     * 手机号码
     */
    const val KEY_PHONE_NUMBER = "phone_number"

    /**
     * 短信验证码
     */
    const val KEY_SMS_CODE = "sms_code"

    /**
     * captcha key
     */
    const val KEY_CAPTCHA_KEY = "captcha_key"

    /**
     * captcha value
     */
    const val KEY_CAPTCHA_VALUE = "captcha_value"

    /**
     * 复用
     */
    const val KEY_REUSE = "reuse"

    /**
     * 网页链接
     */
    const val KEY_URL = "url"

    /**
     * 标题
     */
    const val KEY_TITLE = "title"

    /**
     * 蓝牙设备
     */
    const val KEY_BLUETOOTH_DEVICE = "bluetooth_device"

    /**
     * 翻译模式信息
     */
    const val KEY_TRANSLATION_MODE = "translation_mode"

    /**
     * 源语言种类
     */
    const val KEY_SRC_LANGUAGE_CODE = "src_language_code"

    /**
     * 源语言种类
     */
    const val KEY_DEST_LANGUAGE_CODE = "dest_language_code"

    /** 存储器信息 */
    const val KEY_STORAGE_INFO = "storage_info"

    /** 翻译会议ID */
    const val KEY_TRANSLATION_SESSION_ID = "translation_session_id"

    /** 图片路径 */
    const val KEY_IMAGE_PATH = "image_path"


    /* ==================================================== *
     * |||--------------------文件夹名称------------------|||
     * ==================================================== */

    /** 固件升级文件夹 */
    const val DIR_OTA = "ota"

    /** 翻译文件夹 */
    const val DIR_TRANSLATION: String = "translation"
    /** AI对话文件夹 */
    const val DIR_CHAT: String = "chat"
    /** 录音文件夹 */
    const val DIR_RECORD: String = "record"
    /** AI录音文件夹 */
    const val DIR_AI_RECORD: String = "ai_record"

}