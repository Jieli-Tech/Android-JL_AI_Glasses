package com.jieli.ai.glasses.ui

import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.TextView
import com.jieli.ai.glasses.R
import com.yalantis.ucrop.UCropActivity

/**
 * @ClassName: CustomUCropActivity
 * @Description: 自定义裁剪Activity，适配底部导航栏
 * @Author: ZhangHuanMing
 * @CreateDate: 2026/7/23 10:00
 */
class CustomUCropActivity : UCropActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 适配系统底部导航栏
        fitSystemBars()

        // 在父类加载完布局后，替换底部控件
        replaceBottomControls()
    }

    /**
     * 适配系统底部导航栏
     */
    private fun fitSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11+ 使用 WindowInsetsController
            window.insetsController?.let { controller ->
                // 显示状态栏和导航栏，但让内容延伸到它们下方
                controller.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                // 设置系统栏外观为浅色（深色图标）
//                controller.systemBarsAppearance = 0
            }
            // 让内容延伸到系统栏下方
            window.setDecorFitsSystemWindows(false)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            // Android 6-10
            window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                            View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                    )
        }
    }

    private fun replaceBottomControls() {
        try {
            // 1. 找到 controls_wrapper
            val controlsWrapper = findViewById<ViewGroup?>(com.yalantis.ucrop.R.id.controls_wrapper)
            if (controlsWrapper == null) return

            // 2. 清空原有内容
            controlsWrapper.removeAllViews()

            // 3. 添加自定义布局
            val customBottom: View = getLayoutInflater().inflate(
                R.layout.custom_ucrop_bottom,
                controlsWrapper,
                false
            )
            controlsWrapper.addView(customBottom)

            // 4. 设置可见
            controlsWrapper.setVisibility(View.VISIBLE)

            // 5. 为自定义布局添加底部内边距（适配导航栏）
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // 使用 WindowInsets 动态获取导航栏高度
                window.decorView.setOnApplyWindowInsetsListener { _, insets ->
                    val navBarHeight = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                    customBottom.setPadding(
                        customBottom.paddingLeft,
                        customBottom.paddingTop,
                        customBottom.paddingRight,
                        navBarHeight
                    )
                    insets
                }
            } else {
                // 降级方案：使用资源ID获取导航栏高度
                val navBarHeight = getNavigationBarHeight()
                if (navBarHeight > 0) {
                    customBottom.setPadding(
                        customBottom.paddingLeft,
                        customBottom.paddingTop,
                        customBottom.paddingRight,
                        navBarHeight
                    )
                }
            }

            // 6. 绑定点击事件
            val btnCancel = customBottom.findViewById<TextView?>(R.id.btn_cancel)
            val btnConfirm = customBottom.findViewById<TextView?>(R.id.btn_confirm)

            btnCancel?.setOnClickListener {
                onBackPressed()
            }

            btnConfirm?.setOnClickListener {
                performCropAndSave()
            }

        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * 获取导航栏高度（降级方案）
     */
    private fun getNavigationBarHeight(): Int {
        val resources = resources
        val resourceId = resources.getIdentifier(
            "navigation_bar_height",
            "dimen",
            "android"
        )
        return if (resourceId > 0) {
            resources.getDimensionPixelSize(resourceId)
        } else 0
    }

    /**
     * 通过反射调用父类的 cropAndSaveImage() 方法
     */
    private fun performCropAndSave() {
        try {
            val method = UCropActivity::class.java.getDeclaredMethod("cropAndSaveImage")
            method.setAccessible(true)
            method.invoke(this)
        } catch (e: Exception) {
            e.printStackTrace()
            finish()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // 清除监听器避免内存泄漏
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.decorView.setOnApplyWindowInsetsListener(null)
        }
    }
}