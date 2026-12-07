package com.jieli.ai.glasses.data.model.device

/**
 * SoundEffectMode
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/20
 * note: 音效模式
 */
data class SoundEffectMode(val mode: Int, val name: String,
                           val norRes: Int, val selectRes:Int){

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as SoundEffectMode

        return mode == other.mode
    }

    override fun hashCode(): Int {
        return mode
    }

    override fun toString(): String {
        return "SoundEffectMode(mode=$mode, name='$name', norRes=$norRes, selectRes=$selectRes)"
    }


}
