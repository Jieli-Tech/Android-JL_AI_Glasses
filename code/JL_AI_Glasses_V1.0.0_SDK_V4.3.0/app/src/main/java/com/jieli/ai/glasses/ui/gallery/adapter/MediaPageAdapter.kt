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
import android.util.SparseArray
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.viewpager.widget.PagerAdapter
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.signature.ObjectKey
import com.github.chrisbanes.photoview.PhotoView
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.ViewVideoBinding
import com.jieli.ai.glasses.ui.gallery.bean.JlFileInfo
import com.jieli.ai.glasses.ui.widget.VideoViewHolder

class MediaPageAdapter(val context: Context, val list: MutableList<JlFileInfo>) : PagerAdapter() {

    private var editVersion = 0L
    private var clickListener: View.OnClickListener? = null
    private var onFullscreenClick: (() -> Unit)? = null

    /**
     * 本次 [notifyDataSetChanged] 是否要求重建所有页面
     *
     * 编辑后刷新必须重建（图片内容变了）；而「滑到末尾追加下一页」只是尾部多了条目，已有页面
     * 必须原样保留——否则正在播放的视频会被销毁重建、播放中断。
     *
     * ViewPager 的 `dataSetChanged` 是同步调用 [getItemPosition] 的，所以置位窗口就是这一次通知。
     */
    private var forceRebind = false

    private val videoHolderMap = SparseArray<VideoViewHolder>()
    fun notifyEdited() {
        editVersion = System.currentTimeMillis()
        forceRebind = true
        notifyDataSetChanged()
        forceRebind = false
    }

    /**
     * 追加下一页（惰性分页的续读）
     */
    fun appendItems(items: List<JlFileInfo>) {
        if (items.isEmpty()) return
        list.addAll(items)
        notifyDataSetChanged()
    }

    override fun getItemPosition(`object`: Any): Int {
        return if (forceRebind) POSITION_NONE else POSITION_UNCHANGED
    }

    override fun getCount(): Int {
        return if (list.isEmpty()) 0 else list.size
    }

    override fun isViewFromObject(view: View, `object`: Any): Boolean {
        return view === `object`
    }

    override fun instantiateItem(container: ViewGroup, position: Int): Any {
        val item = list[position]
        val photoView: View = if (item.isVideo) {
            val binding = ViewVideoBinding.inflate(LayoutInflater.from(context), container, false)
            val videoViewHolder = VideoViewHolder(context, binding) {
                onFullscreenClick?.invoke()
            }
            videoViewHolder.initPlay(item.path ?: "")
            videoViewHolder.resume()
            videoHolderMap.put(position, videoViewHolder)
            binding.root.tag = videoViewHolder
            binding.root.setOnClickListener {
                clickListener?.onClick(binding.root)
            }
            binding.root
        } else {
            LayoutInflater.from(context).inflate(R.layout.view_photo, container, false)
                .also { view ->
                    val ivPhoto = view.findViewById<PhotoView>(R.id.ivPhoto)
                    ivPhoto.setOnClickListener {
                        clickListener?.onClick(view)
                    }
                    //签名进缓存键，编辑后 editVersion 自增即可让内存缓存失效，不必再关内存缓存：
                    //页翻走会被 destroyItem 销毁，回来时命中内存缓存才能立刻出图，关掉就得重解一遍。
                    //磁盘缓存则保持关闭——本地文件解码本来就快，写一份解码后的位图到磁盘不划算
                    Glide.with(context)
                        .load(item.path)
                        .signature(ObjectKey(editVersion))
                        .diskCacheStrategy(DiskCacheStrategy.NONE)
                        .into(ivPhoto)
                }
        }
        container.addView(photoView)
        return photoView
    }

    override fun destroyItem(container: ViewGroup, position: Int, `object`: Any) {
        val view = `object` as View
        (view.tag as? VideoViewHolder)?.release()
        videoHolderMap.remove(position)
        container.removeView(view)
    }

    fun destroy() {
        for (i in 0 until videoHolderMap.size()) {
            videoHolderMap.valueAt(i)?.release()
        }
    }

    fun getItem(position: Int): JlFileInfo {
        return list[position]
    }

    fun setOnClickListener(listener: View.OnClickListener?) {
        clickListener = listener
    }

    fun setFullscreenClick(listener: () -> Unit) {
        onFullscreenClick = listener
    }

    /**
     * 暂停该页视频
     *
     * @return 本次是否真的暂停了；该页不是视频、或用户本来就按着暂停时为 false
     */
    fun pauseVideo(position: Int): Boolean = videoHolderMap.get(position)?.pause() ?: false

    fun resumeVideo(position: Int) {
        videoHolderMap.get(position)?.resume()
    }

    fun showPlayBar(position: Int) {
        videoHolderMap.get(position)?.showPlayBar(3600000)
    }

    fun hidePlayBar(position: Int) {
        videoHolderMap.get(position)?.hidePlayBar()
    }

    fun changeOrientation(position: Int, orientation: Int) {
        videoHolderMap.get(position)?.changeOrientation(orientation)
    }
}