package com.jieli.ai.glasses.ui.base

import android.content.Context
import androidx.lifecycle.ViewModel
import com.jieli.ai.glasses.GlassesApplication

/**
 * BaseViewModel
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/6/25 14:34
 * note: ViewModel基类
 */
open class BaseViewModel : ViewModel() {

    protected val tag = javaClass.simpleName


    override fun onCleared() {
        super.onCleared()
        destroy()
    }

    fun getContext(): Context = GlassesApplication.application

    protected open fun destroy() {

    }
}