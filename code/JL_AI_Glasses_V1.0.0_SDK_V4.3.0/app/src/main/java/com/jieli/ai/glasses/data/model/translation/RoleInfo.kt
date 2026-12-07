package com.jieli.ai.glasses.data.model.translation

import android.content.Context
import android.text.TextUtils
import com.jieli.ai.glasses.R
import com.jieli.bluetooth.bean.translation.TranslationMode

/**
 * RoleInfo
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 角色信息
 */
class RoleInfo(
    /**
     * 翻译模式
     */
    val translationMode: Int,
    /**
     * 角色
     */
    val role: Int
) {
    /**
     * 手机号码
     */
    var mobileNumber: String = ""

    companion object {
        /**
         * 手机端
         */
        const val ROLE_PHONE = 0

        /**
         * 设备端
         */
        const val ROLE_DEVICE = 1

        fun printRoleName(role: Int): String = when (role) {
            ROLE_PHONE -> "ROLE_PHONE(0)"
            ROLE_DEVICE -> "ROLE_DEVICE(1)"
            else -> "UNKNOWN_ROLE($role)"
        }
    }

    fun isUseSpeaker(): Boolean {
        return translationMode == TranslationMode.MODE_FACE_TO_FACE_TRANSLATION && role == ROLE_DEVICE
    }

    fun getRoleName(context: Context): String {
        return when (translationMode) {
            TranslationMode.MODE_CALL_TRANSLATION -> {
                val name = if (role == ROLE_DEVICE) "Other Side" else "Our Side"
                val flag = if (!TextUtils.isEmpty(mobileNumber)) "($mobileNumber)" else ""
                name + flag
            }

            TranslationMode.MODE_FACE_TO_FACE_TRANSLATION,
            TranslationMode.MODE_RECORDING_TRANSLATION,
            TranslationMode.MODE_AUDIO_TRANSLATION -> {
                if (role == ROLE_DEVICE) context.getString(R.string.glasses_side)
                else context.getString(R.string.mobile_side)
            }

            else -> ""
        }
    }

    override fun toString(): String {
        return "RoleInfo{" +
                "translationMode=$translationMode" +
                ", role=${printRoleName(role)}" +
                ", mobileNumber='$mobileNumber'" +
                '}'
    }
}
