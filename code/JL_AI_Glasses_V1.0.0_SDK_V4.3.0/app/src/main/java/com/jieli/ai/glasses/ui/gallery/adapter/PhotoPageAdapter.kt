/**
 * Des:
 * author: Bob
 * date: 2026/05/20
 * Copyright: Jieli Technology
 * Modify date:
 * Modified by:
 */

package com.jieli.ai.glasses.ui.gallery.adapter

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.viewpager.widget.PagerAdapter
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.signature.ObjectKey
import com.jieli.ai.glasses.ui.gallery.bean.JlFileInfo

class PhotoPageAdapter(val context: Context, val list: List<JlFileInfo>): PagerAdapter() {

    private var editVersion = 0L

    fun notifyEdited() {
        editVersion = System.currentTimeMillis()
        notifyDataSetChanged()
    }

    override fun getItemPosition(`object`: Any): Int {
        return POSITION_NONE
    }

    override fun getCount(): Int {
        return if (list.isEmpty()) 0 else list.size
    }

    override fun isViewFromObject(view: View, `object`: Any): Boolean {
        return view === `object`
    }

    override fun instantiateItem(container: ViewGroup, position: Int): Any {
        val photoView = ImageView(context)
        photoView.setScaleType(ImageView.ScaleType.FIT_CENTER)
        container.addView(photoView)
        //理由同 MediaPageAdapter：签名已能让缓存失效，内存缓存要留着（翻页回来不必重解），
        //磁盘缓存对本地文件不划算
        Glide.with(context)
            .load(list[position].path)
            .signature(ObjectKey(editVersion))
            .diskCacheStrategy(DiskCacheStrategy.NONE)
            .into(photoView)
        return photoView
    }

    override fun destroyItem(container: ViewGroup, position: Int, `object`: Any) {
        container.removeView(`object` as View)
    }

    fun getItem(position: Int) : JlFileInfo {
        return list[position]
    }
}