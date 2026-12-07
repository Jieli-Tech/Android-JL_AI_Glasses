/**
 * Des:
 * author: Bob
 * date: 2026/05/20
 * Copyright: Jieli Technology
 * Modify date:
 * Modified by:
 */

package com.jieli.ai.glasses.ui.gallery

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.ActivityMediaPreviewBinding
import com.jieli.ai.glasses.util.IntentConst
import com.jieli.ai.glasses.util.enableEdgeToEdgeDark

class MediaPreviewActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMediaPreviewBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdgeDark()
        binding = ActivityMediaPreviewBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.galleryContainer)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }
        intent?.let {
            val isVideoType = it.getBooleanExtra(IntentConst.MEDIA_TYPE, false)
            val bundle = it.getBundleExtra(IntentConst.BUNDLE_DATA)
            navigateToDetail(bundle, isVideoType)
        }
    }

    fun navigateToDetail(bundle: Bundle?, isVideo: Boolean) {
        val targetFragment = MediaPreviewFragment()
        bundle?.let { targetFragment.arguments = it }
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(
                android.R.anim.fade_in, android.R.anim.fade_out,
                android.R.anim.fade_in, android.R.anim.fade_out
            )
            .replace(R.id.galleryContainer, targetFragment)
            .addToBackStack(null)
            .commit()
    }

}