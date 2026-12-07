package com.jieli.ai.glasses.ui.base

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIAuthGate
import com.jieli.ai.glasses.ui.widget.dialog.LoadingDialog
import com.jieli.ai.glasses.ui.widget.dialog.PermissionTipsDialog
import com.jieli.ai.glasses.util.ToastUtil
import com.jieli.bluetooth.utils.JL_Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * @author zqjasonZhong
 * @since 2023/3/9
 * @email zhongzhuocheng@zh-jieli.com
 * @desc Fragment基类
 */
abstract class BaseFragment : Fragment() {
    protected val TAG = javaClass.simpleName
    private var backJob: Job? = null
    private var loadingDialog: LoadingDialog? = null
    private var permissionTipsDialog: PermissionTipsDialog? = null

    var permissionHandler: ((result: ActivityResult) -> Unit)? = null

    private val grantPermissionsLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            permissionHandler?.let { handler -> handler(it) }
        }


    override fun onDestroyView() {
        super.onDestroyView()
        dismissPermissionTipsDialog()
    }

    /**
     * 替换Fragment
     *
     * @param containerId 控件ID
     * @param fragmentName Fragment路径
     * @param bundle 参数
     * @param isReplace 是否替换
     */
    @Suppress("DEPRECATION")
    fun replaceFragment(
        containerId: Int,
        fragmentName: String?,
        bundle: Bundle? = null,
        isReplace: Boolean = false
    ) {
        if (fragmentName.isNullOrEmpty()) return
        val fragment = childFragmentManager.findFragmentByTag(fragmentName) ?: try {
            Class.forName(fragmentName).newInstance() as Fragment
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
        fragment?.let {
            val fragmentTransaction = childFragmentManager.beginTransaction()
            if (null != bundle) {
                it.arguments = bundle
            }
            if (isReplace) {
                //兼容Android 7.0以下，清除Fragment不完全的问题
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
                    for (f in childFragmentManager.fragments) {
                        fragmentTransaction.remove(f)
                    }
                }
                fragmentTransaction.replace(containerId, it)
            } else {
                for (f in childFragmentManager.fragments) {
                    if (f == null) continue
                    fragmentTransaction.hide(f)
                }
                if (!it.isAdded) {
                    fragmentTransaction.add(containerId, it, fragmentName)
                    fragmentTransaction.addToBackStack(fragmentName)
                }
                fragmentTransaction.show(it)
            }
            fragmentTransaction.commitAllowingStateLoss()
        }
    }

    protected val isFragmentValid: Boolean
        get() = !isDetached && isAdded

    protected fun showLoading(content: String? = null, isCancelable: Boolean = true) {
        dismissLoading()
        LoadingDialog.Builder().text(content).apply {
            cancelable = isCancelable
        }.build().also {
            loadingDialog = it
            it.show(childFragmentManager, LoadingDialog::class.java.simpleName)
        }
    }

    protected fun dismissLoading() {
        loadingDialog?.let {
            if(it.isShow){
                it.dismiss()
            }
        }
        loadingDialog = null
    }

    protected fun showPermissionTipsDialog(content: String) {
        dismissPermissionTipsDialog()
        PermissionTipsDialog.Builder().tips(content)
            .build().also {
                permissionTipsDialog = it
                it.show(childFragmentManager, PermissionTipsDialog::class.java.simpleName)
            }
    }

    protected fun dismissPermissionTipsDialog() {
        permissionTipsDialog?.let {
            if (it.isShow) {
                it.dismiss()
            }
        }
        permissionTipsDialog = null
    }

    protected fun goToAppDetailsSettings() {
        grantPermissionsLauncher.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            val uri = Uri.fromParts("package", requireContext().packageName, null)
            setData(uri)
        })
    }

    /**
     * AI 服务鉴权拦截
     *
     * 鉴权缺失或过期时弹出扫码认证引导(由宿主 [BaseActivity] 统一实现)，扫码通过后再执行 [onGranted]。
     *
     * @param purpose 当前用途，决定需要哪些认证分片
     * @param onGranted 鉴权通过后要继续执行的动作
     */
    protected fun ensureAIAuth(purpose: AIAuthGate.Purpose, onGranted: () -> Unit) {
        val host = activity as? BaseActivity
        if (null == host) {
            JL_Log.w(TAG, "ensureAIAuth", "host activity is not BaseActivity, skip AI auth check.")
            return
        }
        host.ensureAIAuth(purpose, onGranted)
    }

    protected fun showTips(tips: String) {
        if (tips.isEmpty()) return
        ToastUtil.showTips(requireContext(), tips)
        JL_Log.d(TAG, tips)
    }

    protected fun showSuccess(tips: String) {
        if (tips.isEmpty()) return
        ToastUtil.success(requireContext(), tips)
        JL_Log.i(TAG, tips)
    }

    protected fun showError(tips: String) {
        if (tips.isEmpty()) return
        ToastUtil.error(requireContext(), tips)
        JL_Log.e(TAG, tips)
    }

    protected fun back(delay: Long = 0L, handler: (() -> Unit)? = null) {
        exit(1, delay, handler)
    }

    protected fun finish(delay: Long = 0L, handler: (() -> Unit)? = null) {
        exit(0, delay, handler)
    }

    private fun exit(op: Int, delay: Long = 0L, handler: (() -> Unit)? = null) {
        if (!isFragmentValid) return
        backJob?.cancel()
        if (delay <= 0) {
            if (op == 1) {
                requireActivity().onBackPressedDispatcher.onBackPressed()
            } else {
                requireActivity().finish()
            }
        } else {
            backJob = lifecycleScope.launch(Dispatchers.IO) {
                handler?.let { it() }
                delay(delay)
                withContext(Dispatchers.Main) {
                    // 延时期间页面可能已经销毁：这里必须重新校验，否则 requireActivity() 会抛
                    // IllegalStateException 把整个进程带走(闪退且看不到业务栈)
                    if (!isFragmentValid) return@withContext
                    if (op == 1) {
                        requireActivity().onBackPressedDispatcher.onBackPressed()
                    } else {
                        requireActivity().finish()
                    }
                }
                backJob = null
            }
        }
    }
}