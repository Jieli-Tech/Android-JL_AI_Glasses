package com.jieli.ai.glasses.ui.base

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.result.ActivityResultLauncher
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.ActivityCommonBinding
import com.jieli.ai.glasses.ui.login.LoginFragment
import com.jieli.ai.glasses.util.enableEdgeToEdgeLight
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import kotlin.system.exitProcess

/**
 * CommonActivity
 * @author zqjasonZhong
 * @since 2026/5/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 通用页面
 */
class CommonActivity : BaseActivity() {

    companion object {

        const val EXTRA_FRAGMENT_NAME = "extra_fragment_name"
        const val EXTRA_FRAGMENT_BUNDLE = "extra_fragment_bundle"

        private const val MIN_START_SPACE_TIME = 1000L

        private val fastClickTimeMap = HashMap<String, Long>()

        @JvmOverloads
        fun startActivity(
            context: Context,
            fragmentName: String?,
            bundle: Bundle? = null,
            launcher: ActivityResultLauncher<Intent>? = null
        ): Boolean {
            if (null == fragmentName || isFastClick(fragmentName)) return false
            val intent = Intent(context.applicationContext, CommonActivity::class.java)
            intent.putExtra(EXTRA_FRAGMENT_NAME, fragmentName)
            bundle?.let {
                intent.putExtra(EXTRA_FRAGMENT_BUNDLE, bundle)
            }
            launcher?.launch(intent) ?: run {
                if (context !is Activity) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
            return true
        }

        private fun isFastClick(
            fragmentName: String?,
            timeout: Long = MIN_START_SPACE_TIME
        ): Boolean {
            if(null == fragmentName) return true
            val clickTime = fastClickTimeMap[fragmentName]
            val currentTime = CommonUtil.getCurrentTime()
            fastClickTimeMap[fragmentName] = currentTime
            return clickTime != null && currentTime - clickTime < timeout
        }
    }


    private lateinit var binding: ActivityCommonBinding

    private var currentFragmentName: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdgeLight()
        binding = ActivityCommonBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setWindowStatus(true)
        tryToSwitchFragment()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (currentFragmentName.isNotEmpty()) {
            fastClickTimeMap.remove(currentFragmentName)
        }
    }

    @SuppressLint("MissingSuperCall", "GestureBackNavigation")
    @Deprecated("Deprecated in Java")
    @Suppress("RECEIVER_NULLABILITY_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
    override fun onBackPressed() {
        if (onBackPressedIntercept?.invoke() == true) {
            return
        }
        finish()
        if (currentFragmentName == LoginFragment::class.java.canonicalName) {
            JL_Log.i(TAG, "onBackPressed", "login fragment, exit process")
            exitProcess(0)
        }
    }

    @Suppress("DEPRECATION")
    private fun tryToSwitchFragment() {
        val fragmentName = intent?.getStringExtra(EXTRA_FRAGMENT_NAME) ?: run {
            JL_Log.w(TAG, "tryToSwitchFragment", "no fragment name, finish")
            finish()
            return
        }
        val bundle = intent?.getParcelableExtra<Bundle>(EXTRA_FRAGMENT_BUNDLE)
        currentFragmentName = fragmentName
        val isSuccess = replaceFragment(R.id.main, fragmentName, bundle)
        //页面身份必须留痕: 日志里只有 Activity 名(CommonActivity)时, 出了事分不清是哪个页面
        JL_Log.i(
            TAG, "tryToSwitchFragment",
            "fragmentName : $fragmentName, extra keys : ${bundle?.keySet()}, result : $isSuccess"
        )
        if (!isSuccess) {
            finish()
        }
    }
}