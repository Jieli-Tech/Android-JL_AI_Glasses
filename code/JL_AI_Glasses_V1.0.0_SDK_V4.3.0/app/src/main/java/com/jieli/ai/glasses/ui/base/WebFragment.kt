package com.jieli.ai.glasses.ui.base

import android.content.Context
import android.os.Bundle
import androidx.fragment.app.Fragment
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.os.bundleOf
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.databinding.FragmentWebBinding

/**
 * WebFragment
 * @author zqjasonZhong
 * @since 2026/7/6
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 系统网页界面
 */
class WebFragment : BaseFragment() {

    companion object {

        /**
         * 启动网页
         *
         * @param context 上下文
         * @param title 标题
         * @param url 网页地址
         */
        fun start(context: Context, title: String, url: String) {
            CommonActivity.startActivity(
                context, WebFragment::class.java.canonicalName, bundleOf(
                    Constants.KEY_TITLE to title, Constants.KEY_URL to url
                )
            )
        }
    }

    private lateinit var binding: FragmentWebBinding

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentWebBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initUI()
    }

    private fun initUI() {
        val url = arguments?.getString(Constants.KEY_URL)
        if (url.isNullOrEmpty()) {
            finish()
            return
        }
        val title = arguments?.getString(Constants.KEY_TITLE) ?: ""

        binding.viewTopBar.tvTitle.text = title
        binding.viewTopBar.btnLeft.setOnClickListener { finish() }
        authorization()
        binding.webView.loadUrl(url)
    }

    private fun authorization() {
        binding.webView.settings.apply {
            defaultTextEncodingName = "utf-8"
            userAgentString = "User-Agent:Android"
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = true
            setSupportZoom(true)
            useWideViewPort = true
        }

    }
}