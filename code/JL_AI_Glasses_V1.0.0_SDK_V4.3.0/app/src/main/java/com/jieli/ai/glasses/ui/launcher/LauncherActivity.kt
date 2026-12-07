package com.jieli.ai.glasses.ui.launcher

import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Config
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.databinding.ActivityLauncherBinding
import com.jieli.ai.glasses.ui.MainActivity
import com.jieli.ai.glasses.ui.base.BaseActivity
import com.jieli.ai.glasses.ui.base.CommonActivity
import com.jieli.ai.glasses.ui.base.WebFragment
import com.jieli.ai.glasses.ui.login.LoginFragment
import com.jieli.ai.glasses.ui.widget.dialog.UserExperienceDialog
import com.jieli.ai.glasses.util.enableEdgeToEdgeLight

/**
 * LauncherActivity
 *
 * @author zqjasonZhong
 * @since 2026/5/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 启动页面
 */
class LauncherActivity : BaseActivity() {

    private lateinit var binding: ActivityLauncherBinding
    private lateinit var viewModel: LauncherViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdgeLight()
        binding = ActivityLauncherBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setWindowStatus(true)
        viewModel = ViewModelProvider(this)[LauncherViewModel::class]

        addObserver()
        if (Config.SHOW_AI_PLAN && (!viewModel.isAgreeUserExperience() || !viewModel.isAgreeAIPlan())) {
            UserExperienceDialog.Builder(userExperienceHandler = {
                WebFragment.start(
                    this, getString(R.string.user_experience_plan),
                    "https://cam.jieliapp.com/app/app.user.service.protocol.html" //FIXME: 测试UI使用的假链接，后续修正
                )
            }, aiPlanHandler = {
                WebFragment.start(
                    this, getString(R.string.ai_plan),
                    "https://cam.jieliapp.com/app/healthaide_app_privacy_policy.html" //FIXME: 测试UI使用的假链接，后续修正
                )
            }) { _, isAgreeUserExperience, isAgreeAIPlan ->
                viewModel.setAgreeUserExperience(isAgreeUserExperience)
                viewModel.setAgreeAIPlan(isAgreeAIPlan)
                viewModel.tryToLogin()

            }.build().show(supportFragmentManager, "UserExperienceDialog")
            return
        }
        viewModel.tryToLogin()
    }


    private fun addObserver() {
        viewModel.loginStateMLD.observe(this) {
            if (null == it) return@observe
            when (it.state) {
                StateResult.STATE_WORKING -> {

                }

                StateResult.STATE_STOP -> {
                    if (it.isSuccess()) {
                        goToHome()
                    } else {
                        goToLogin()
                    }
                }
            }
        }
    }


    private fun goToLogin() {
        CommonActivity.startActivity(this, LoginFragment::class.java.canonicalName)
        finish()
    }

    private fun goToHome() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}