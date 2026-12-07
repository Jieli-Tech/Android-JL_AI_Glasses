/**
 * Des:
 * author: Bob
 * date: 2026/05/16
 * Copyright: Jieli Technology
 * Modify date:
 * Modified by:
 */

package com.jieli.ai.glasses.ui.gallery.adapter

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import com.bumptech.glide.signature.ObjectKey
import com.chad.library.adapter.base.BaseMultiItemAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.ui.gallery.bean.GalleryItem
import com.jieli.ai.glasses.util.AviFrameExtractor
import java.io.File
import java.util.concurrent.Executors

/**
 * 相册网格适配器
 *
 * 只承载三种条目：**日期头 / 图片 / 视频**。「加载中」与「已到底」不是内容项，由
 * [com.jieli.ai.glasses.ui.widget.adapter.LoadMoreStateAdapter] 作为独立的尾适配器挂在 RecyclerView 上
 * （BRVAH 的 `QuickAdapterHelper` + `TrailingLoadStateAdapter`），滚动到可见时自动触发翻页。
 *
 * **条目点击由界面用 `setOnItemClickListener` 注册**（编辑模式下自行调 [updateSelectedItem] 勾选），
 * 本类**不再在 `onBind` 里绑 `itemView` 的点击** —— 那会把 BRVAH 在 `onCreateViewHolder` 里注册好的
 * 点击监听覆盖掉，表现成「`setOnItemClickListener` 失效」。
 *
 * 数据源 [rawMediaList] 是「纯媒体」（不含日期头），[dispatchDisplayList] 负责把它加上日期头拼成
 * 最终 UI 列表。列表整体重建，没有 DiffUtil 动画。
 */
class GalleryAdapter(
    private val listener: OnStateListener? = null,
) : BaseMultiItemAdapter<GalleryItem>() {

    companion object {
        const val TYPE_DATE = 0
        const val TYPE_IMAGE = 1
        const val TYPE_VIDEO = 2

        /**
         * 需要自己抠首帧的扩展名
         *
         * 只有 AVI 走这条路（原因见 [loadAviThumbnail]），其余格式仍交给 Glide。
         */
        private const val EXTENSION_AVI = ".avi"

        /**
         * AVI 首帧的内存缓存上限（KB）
         *
         * 按位图字节数计量。AVI 是特例、量很小，给 8MB 足够装下几十帧。
         */
        private const val AVI_FRAME_CACHE_KB = 8 * 1024

        /**
         * 「Glide 打不开的文件」这张表的容量（条数）
         */
        private const val GLIDE_UNAVAILABLE_CACHE_SIZE = 64

        /**
         * AVI 首帧缓存
         *
         * 键见 [aviCacheKey]。
         */
        private val aviFrames = object : LruCache<String, Bitmap>(AVI_FRAME_CACHE_KB) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
        }

        /**
         * Glide 打不开的文件
         *
         * Glide **不缓存失败**，而失败的 AVI 每次滚回来都要把那条注定失败的路重跑一遍——三个
         * fetcher 依次失败，还要各打一串错误日志（Glide 默认日志级别是 `INFO`，失败时会连异常链
         * 一起打）。记一笔，下一次直接走抠帧。
         *
         * 键见 [aviCacheKey]，带上 `version`，编辑后文件内容变了要重新给 Glide 一次机会。
         */
        private val glideUnavailable =
            object : LruCache<String, Boolean>(GLIDE_UNAVAILABLE_CACHE_SIZE) {
                override fun sizeOf(key: String, value: Boolean): Int = 1
            }

        /**
         * AVI 抠帧的单线程执行器
         *
         * 挂在 companion 而不是实例上：adapter 每次 `onViewCreated` 都会新建一个，放实例上会随着
         * 视图反复重建泄漏线程。
         */
        private val aviExecutor = Executors.newSingleThreadExecutor()

        private val aviHandler = Handler(Looper.getMainLooper())
    }

    // 纯媒体数据源（不含日期头）
    private val rawMediaList = mutableListOf<GalleryItem.Media>()

    /**
     * 已展示的最后一条媒体的日期头文案
     *
     * 追加时要靠它判断新来的条目要不要补日期头。整表重建时由 [dispatchDisplayList] 刷新。
     */
    private var lastDisplayedDate: String? = null

    /**
     * 编辑模式
     *
     * 进入/退出时清空已勾选项，并通过 [listener] 通知界面刷新编辑态 UI。
     */
    var isEditMode: Boolean = false
        set(value) {
            if (value == field) return
            field = value
            // 清空勾选项并刷新选择框显示
            checkedItems.clear()
            @SuppressLint("NotifyDataSetChanged")
            notifyDataSetChanged()
            listener?.onEditMode(value)
            notifySelectedChanged()
        }

    /**
     * 已勾选文件的 url 集合
     */
    private val checkedItems = mutableSetOf<String>()

    /**
     * 已勾选的媒体项
     */
    val selectedItems: List<GalleryItem.Media>
        get() = rawMediaList.filter { checkedItems.contains(it.url) }

    init {
        addItemType(TYPE_DATE, DateHeaderViewHolder())
        addItemType(TYPE_IMAGE, ImageViewHolder())
        addItemType(TYPE_VIDEO, VideoViewHolder())

        onItemViewType { position, list ->
            when (val item = list[position]) {
                is GalleryItem.DateHeader -> TYPE_DATE
                is GalleryItem.Media -> if (item.isVideo) TYPE_VIDEO else TYPE_IMAGE
            }
        }
    }

    /**
     * 第一页或者刷新数据
     */
    fun setInitialData(medias: List<GalleryItem.Media>) {
        rawMediaList.clear()
        rawMediaList.addAll(medias)
        rawMediaList.sortByDescending { it.time } // 按时间倒序

        dispatchDisplayList()
    }

    /**
     * 分页追加新照片
     *
     * 惰性分页是按「日期目录倒序 + 目录内时间倒序」吐数据的，新来的一页**必然比已加载的旧**，
     * 所以直接插到末尾即可——不用重排、也不用整表重建（`submitList` 会 `notifyDataSetChanged`
     * 把所有已展示条目重绑一遍，翻页时会白刷一屏缩略图）。
     */
    fun appendPageData(nextPageMedias: List<GalleryItem.Media>) {
        if (nextPageMedias.isEmpty()) return
        val delta = buildAppendDelta(nextPageMedias)
        rawMediaList.addAll(nextPageMedias)
        addAll(items.size, delta)
    }

    /**
     * 核心转换器：把纯媒体数据加上日期头，拼成最终的 UI 列表
     */
    fun dispatchDisplayList() {
        val finalUiList = mutableListOf<GalleryItem>()
        var lastDate: String? = null

        rawMediaList.forEach { media ->
            val currentDate = media.dateGroup
            if (currentDate != lastDate) {
                finalUiList.add(GalleryItem.DateHeader(currentDate))
                lastDate = currentDate
            }
            finalUiList.add(media)
        }

        // BaseQuickAdapter.submitList 是同步赋值 + notifyDataSetChanged，没有 DiffUtil 动画
        submitList(ArrayList(finalUiList))
        //记下已展示的最后一个日期，供追加时判断要不要补日期头
        lastDisplayedDate = rawMediaList.lastOrNull()?.dateGroup
    }

    /**
     * 清空列表
     *
     * 切分类/重载时用。必须连 [checkedItems] 一起清：否则列表已经空了、勾选集合里还留着旧 url，
     * 用户点「全选」后编辑操作会去数据源里找不到对应条目，报「未找到匹配文件」。
     */
    @SuppressLint("NotifyDataSetChanged")
    fun clear() {
        rawMediaList.clear()
        checkedItems.clear()
        lastDisplayedDate = null
        submitList(ArrayList())
        notifyDataSetChanged()
        //勾选被清空要通知界面，否则编辑态的全选/取消全选按钮会停在上一轮的状态
        notifySelectedChanged()
    }

    /**
     * 编辑后刷新单个 item：仅更新 version 使图片重新加载缩略图，不重新扫描全部文件
     */
    fun refreshSingleItem(filePath: String) {
        val index = rawMediaList.indexOfFirst { it.url == filePath }
        if (index != -1) {
            rawMediaList[index] = rawMediaList[index].copy(version = System.currentTimeMillis())
            dispatchDisplayList()
        }
    }

    /**
     * 批量更新文件的收藏状态，并刷新 UI
     */
    fun updateFavoriteState(urls: Collection<String>, isFavorite: Boolean) {
        for (i in rawMediaList.indices) {
            val media = rawMediaList[i]
            if (urls.contains(media.url) && media.isFavorite != isFavorite) {
                rawMediaList[i] = media.copy(isFavorite = isFavorite)
            }
        }
        dispatchDisplayList()
    }

    /**
     * 勾选/取消勾选一个媒体项（仅编辑模式有效）
     *
     * 供界面的条目点击回调调用。
     */
    fun updateSelectedItem(item: GalleryItem.Media?) {
        if (!isEditMode || item == null) return
        if (!checkedItems.remove(item.url)) {
            checkedItems.add(item.url)
        }
        // 只刷这一条：相册网格可能已经加载了很多条，没必要整表重绑
        val position = items.indexOfFirst { it is GalleryItem.Media && it.url == item.url }
        if (position != RecyclerView.NO_POSITION) {
            notifyItemChanged(position)
        }
        notifySelectedChanged()
    }

    /**
     * 全选
     *
     * 勾的是**当前已加载的全部条目**：分享/收藏这类操作只作用于列表里已有的这些，不为了「全选」去
     * 读更多本地文件。相册文件多到分页（> 阈值）时，勾选与相册总数不一致这件事由删除前的范围确认
     * 兜住（见 `GalleryFragment.onEditDeleteClick`）。
     */
    @SuppressLint("NotifyDataSetChanged")
    fun selectAll() {
        if (!isEditMode) return
        checkedItems.clear()
        rawMediaList.forEach { checkedItems.add(it.url) }
        notifyDataSetChanged()
        notifySelectedChanged()
    }

    /**
     * 取消全选
     */
    @SuppressLint("NotifyDataSetChanged")
    fun deselectAll() {
        checkedItems.clear()
        notifyDataSetChanged()
        notifySelectedChanged()
    }

    /**
     * 根据 url 集合批量移除媒体项，并从勾选集合中同步清除
     */
    fun removeItemsByUrls(urls: Set<String>) {
        rawMediaList.removeAll { it.url in urls }
        checkedItems.removeAll(urls)
        dispatchDisplayList()
        notifySelectedChanged()
    }

    /**
     * 获取当前已勾选的文件 url 列表
     */
    fun getCheckedItems(): Set<String> = checkedItems.toSet()

    /**
     * 获取已勾选数量
     */
    fun getCheckedCount(): Int = checkedItems.size

    /**
     * 获取媒体文件总数（不含日期头）
     */
    fun getMediaCount(): Int = rawMediaList.size

    /**
     * 算出追加时要插进去的条目（新日期头 + 新媒体）
     */
    private fun buildAppendDelta(medias: List<GalleryItem.Media>): List<GalleryItem> {
        val delta = mutableListOf<GalleryItem>()
        var lastDate = lastDisplayedDate
        medias.forEach { media ->
            if (media.dateGroup != lastDate) {
                delta.add(GalleryItem.DateHeader(media.dateGroup))
                lastDate = media.dateGroup
            }
            delta.add(media)
        }
        lastDisplayedDate = lastDate
        return delta
    }

    /**
     * 图片与视频共用的绑定：缩略图 + 收藏角标 + 勾选态
     *
     * 这里**刻意不绑 `itemView` 的点击**：BRVAH 在 `onCreateViewHolder` 里已经按
     * `setOnItemClickListener` 绑好了，在这里再绑一次会把它覆盖掉。
     */
    private fun bindMedia(holder: QuickViewHolder, item: GalleryItem.Media) {
        loadThumbnail(holder.getView<ImageView>(R.id.ivThumbnail), item)

        //收藏图标：已收藏才显示
        holder.setGone(R.id.ivFavorite, !item.isFavorite)
        //勾选图标：仅编辑模式显示
        holder.setGone(R.id.ivCheck, !isEditMode)
        if (isEditMode) {
            holder.setImageResource(
                R.id.ivCheck,
                if (checkedItems.contains(item.url)) R.drawable.ic_photo_icon_choose_sel
                else R.drawable.ic_photo_icon_choose_nor
            )
        }
    }

    /**
     * 缩略图
     *
     * 一律先交给 Glide（见 [loadWithGlide]）。**AVI 例外地挂一层兜底**：AVI 的容器与编码五花八门，
     * Android 只认其中一部分，认不出的（比如眼镜直出的 MJPEG）Glide 会失败，那时才退到
     * [loadAviThumbnail] 自己抠首帧。
     *
     * `imageView.tag` 在这里被征用为「这一格当前该显示谁」的凭据：兜底抠帧是异步的，回主线程贴图前
     * 要核对它，否则会把上一格的帧贴到已被复用的 holder 上。所以**每次绑定都要写**。
     */
    private fun loadThumbnail(imageView: ImageView, item: GalleryItem.Media) {
        imageView.tag = item.url
        //非 AVI 没什么可兜底的
        if (!item.url.endsWith(EXTENSION_AVI, ignoreCase = true)) {
            loadWithGlide(imageView, item, fallbackToAviFrame = false)
            return
        }
        //已经知道 Glide 打不开这个文件了，直接抠帧，别再让它把注定失败的路重跑一遍
        if (glideUnavailable.get(aviCacheKey(item)) == true) {
            loadAviThumbnail(imageView, item)
            return
        }
        loadWithGlide(imageView, item, fallbackToAviFrame = true)
    }

    /**
     * Glide 加载
     *
     * 模型用 `Uri.fromFile` 而**不是** `File`：Glide 的默认注册表里 `File → ByteBuffer` 排在
     * `File → InputStream` 前面，`ByteBufferFileLoader` 对任意文件都返回 true、`(ByteBuffer → Bitmap)`
     * 又有解码器，于是每个文件都要先被整个读进内存一遍才轮到下一条路。`Uri` 模型没有这条分支，
     * 直接走流式读取——视频尤其怕这个，那是把整个视频文件读进来。
     *
     * 图片与视频共用一次 `load`，不按类型分支：解不出图时 Glide 会自动换下一个 fetcher，所以
     * jpg/png 走位图解码、mp4/mov 落到 `VideoDecoder`（底层 `MediaMetadataRetriever`）取帧。
     *
     * `.signature(version)` 是缓存失效点：编辑后 `version` 自增，内存与磁盘缓存的键跟着变，缩略图
     * 才会重解而不是命中旧图——键里不带它就会一直显示旧图。
     *
     * `Glide.with(imageView)` 而非 `with(context)`：绑到 View 上，条目滚出屏幕被复用/回收时请求会
     * 自动取消，慢请求也不会再往已复用的 holder 里塞旧图。
     *
     * 占位底交给 `.placeholder`：命中缓存时 Glide 同步出图、不铺占位，所以滚动回已加载过的条目
     * 不会闪一下灰。`.error` 用同一张灰底——取不到图时留块灰，而不是一片空白。
     *
     * @param fallbackToAviFrame 取不到帧时是否改用 [loadAviThumbnail] 兜底
     */
    private fun loadWithGlide(
        imageView: ImageView,
        item: GalleryItem.Media,
        fallbackToAviFrame: Boolean,
    ) {
        val request = Glide.with(imageView)
            .load(Uri.fromFile(File(item.url)))
            .placeholder(R.drawable.bg_gallery_thumb_placeholder)
            .error(R.drawable.bg_gallery_thumb_placeholder)
            .signature(ObjectKey(item.version))
        if (fallbackToAviFrame) {
            request.listener(aviFrameFallbackListener(imageView, item))
        }
        request.into(imageView)
    }

    /**
     * AVI 的兜底监听：Glide 取不到帧时改用自己抠首帧
     *
     * `onLoadFailed` 返回 **true** 表示「这个失败我接下了」——不让 Glide 再去铺 `.error` 那张灰底，
     * 否则会盖掉 [loadAviThumbnail] 贴上去的帧（回调发生在 target 铺 error drawable 之前）。
     * 灰底由 [loadAviThumbnail] 自己负责，抠不到也还是灰的，与 Glide 分支表现一致。
     */
    private fun aviFrameFallbackListener(imageView: ImageView, item: GalleryItem.Media) =
        object : RequestListener<Drawable> {

            override fun onLoadFailed(
                e: GlideException?,
                model: Any?,
                target: Target<Drawable>,
                isFirstResource: Boolean,
            ): Boolean {
                //记一笔：这个文件 Glide 打不开，之后直接走抠帧
                glideUnavailable.put(aviCacheKey(item), true)
                loadAviThumbnail(imageView, item)
                return true
            }

            override fun onResourceReady(
                resource: Drawable,
                model: Any,
                target: Target<Drawable>,
                dataSource: DataSource,
                isFirstResource: Boolean,
            ): Boolean = false
        }

    /**
     * AVI 缩略图：自己抠首帧
     *
     * 眼镜录出来的 AVI 是 MJPEG（每一帧本身就是一张 JPEG），`MediaMetadataRetriever` 打不开这种容器，
     * 抠出来直接解比引 ffmpeg 划算得多，见 [AviFrameExtractor]。
     *
     * 抠帧要读盘 + 解码，放后台线程；回主线程贴图前核对 `tag`——这一格可能已经被复用给别的条目了。
     * 抠不到就留着灰底，与 Glide 分支的 `.error` 表现一致。
     */
    private fun loadAviThumbnail(imageView: ImageView, item: GalleryItem.Media) {
        //holder 已经被复用：这次兜底是上一次绑定的尾巴，整件事作废
        if (imageView.tag != item.url) return
        imageView.setImageResource(R.drawable.bg_gallery_thumb_placeholder)
        val key = aviCacheKey(item)
        aviFrames.get(key)?.let { cached ->
            imageView.setImageBitmap(cached)
            return
        }
        aviExecutor.execute {
            val bytes = AviFrameExtractor.firstFrameJpeg(File(item.url))
            val bitmap = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            if (bitmap != null) aviFrames.put(key, bitmap)
            aviHandler.post {
                if (bitmap == null || imageView.tag != item.url) return@post
                imageView.setImageBitmap(bitmap)
            }
        }
    }

    /**
     * AVI 两张缓存表共用的键
     *
     * 带上 [GalleryItem.Media.version]：编辑后刷新单个条目靠的就是它自增，键里不带就会一直用旧帧、
     * 也不会重新给 Glide 机会。
     */
    private fun aviCacheKey(item: GalleryItem.Media): String = "${item.url}_${item.version}"

    private fun notifySelectedChanged() {
        listener?.onSelectedItem(selectedItems)
    }

    /**
     * 列表状态回调
     *
     * 与 [com.jieli.ai.glasses.ui.ai.adapter.AIChatRecordAdapter.OnStateListener] 同形。
     */
    interface OnStateListener {

        /**
         * 回调编辑模式改变
         */
        fun onEditMode(isEditMode: Boolean)

        /**
         * 回调勾选项的变化
         */
        fun onSelectedItem(selectedItems: List<GalleryItem.Media>)
    }

    /**
     * 日期头
     */
    private inner class DateHeaderViewHolder : OnMultiItem<GalleryItem, QuickViewHolder>() {

        override fun onCreate(context: Context, parent: ViewGroup, viewType: Int): QuickViewHolder =
            QuickViewHolder(R.layout.item_gallery_date, parent)

        override fun onBind(holder: QuickViewHolder, position: Int, item: GalleryItem?) {
            val data = item as? GalleryItem.DateHeader ?: return
            holder.setText(R.id.tvDate, data.date)
        }
    }

    /**
     * 图片条目
     */
    private inner class ImageViewHolder : OnMultiItem<GalleryItem, QuickViewHolder>() {

        override fun onCreate(context: Context, parent: ViewGroup, viewType: Int): QuickViewHolder =
            QuickViewHolder(R.layout.item_gallery_image, parent)

        override fun onBind(holder: QuickViewHolder, position: Int, item: GalleryItem?) {
            val data = item as? GalleryItem.Media ?: return
            bindMedia(holder, data)
        }
    }

    /**
     * 视频条目（比图片多一层播放角标与时长）
     */
    private inner class VideoViewHolder : OnMultiItem<GalleryItem, QuickViewHolder>() {

        override fun onCreate(context: Context, parent: ViewGroup, viewType: Int): QuickViewHolder =
            QuickViewHolder(R.layout.item_gallery_video, parent)

        override fun onBind(holder: QuickViewHolder, position: Int, item: GalleryItem?) {
            val data = item as? GalleryItem.Media ?: return
            bindMedia(holder, data)
            holder.setText(R.id.tvDuration, data.duration)
        }
    }
}
