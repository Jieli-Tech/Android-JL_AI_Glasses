package com.jieli.ai.glasses.ui.ai.adapter

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.resource.bitmap.GranularRoundedCorners
import com.chad.library.adapter.base.BaseMultiItemAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.chat.AIChatRecordItem
import com.jieli.ai.glasses.data.model.chat.ChatRecord
import com.jieli.ai.glasses.util.ViewUtil
import java.io.File

/**
 * AIChatRecordAdapter
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc AI对话记录列表适配器
 * @since 2026/9/2
 */
class AIChatRecordAdapter(
    private val listener: OnStateListener? = null
) : BaseMultiItemAdapter<AIChatRecordItem>() {

    companion object {

        /**
         * 图片圆角半径 (dp)
         */
        private const val IMAGE_CORNER_RADIUS_DP = 8

        /**
         * 图片圆角变换器
         *
         * 变换器参与 Glide 缓存键的计算, 必须存储复用同一个实例, 每次绑定都新建实例(或使用会
         * 变化的尺寸)会让缓存键不稳定, 从而重复解码、列表反复刷新。
         */
        private val imageCorners: GranularRoundedCorners by lazy {
            val radius =
                ViewUtil.dp2px(GlassesApplication.application, IMAGE_CORNER_RADIUS_DP).toFloat()
            // 构造顺序: 左上, 右上, 右下, 左下 (右上角不做圆角, 与气泡形状一致)
            GranularRoundedCorners(radius, 0f, radius, radius)
        }
    }

    /**
     * 编辑模式
     *
     * 进入/退出时清空已勾选项, 并通过 [listener] 通知界面刷新编辑态 UI。
     */
    var isEditMode: Boolean = false
        set(value) {
            if (value == field) return
            field = value
            listener?.onEditMode(value)
            // 清空勾选项并刷新列表项的选择框显示
            clearSelectedItems()
        }

    /**
     * 已勾选的对话记录ID ([ChatRecord.id])
     *
     * 按记录去重: 图片项与应答文本项对应同一条记录, 勾选状态一致。
     */
    private val selectedRecordIds = mutableSetOf<Int>()

    /**
     * 可勾选的对话记录 (会话信息项不可勾选; 图片项与应答文本项去重)
     */
    val selectableRecords: List<ChatRecord>
        get() = items.mapNotNull { it.record }.distinctBy { it.id }

    /**
     * 已勾选的对话记录 (编辑模式下交给存储器删除)
     */
    val selectedRecords: List<ChatRecord>
        get() = selectableRecords.filter { selectedRecordIds.contains(it.id) }

    /**
     * 是否已全选 (无可勾选项时为false)
     */
    val isAllSelected: Boolean
        get() = selectableRecords.isNotEmpty() && selectedRecords.size == selectableRecords.size

    init {
        addItemType(AIChatRecordItem.TYPE_SESSION, SessionInfoViewHolder())
        addItemType(AIChatRecordItem.TYPE_USER, UserTextViewHolder())
        addItemType(AIChatRecordItem.TYPE_IMAGE, UserImageViewHolder())
        addItemType(AIChatRecordItem.TYPE_ASSISTANT, AssistantTextViewHolder())

        onItemViewType { position, list -> list[position].itemType }
    }

    /**
     * 更新列表数据
     *
     * @param items 列表项 (由 [AIChatRecordItem.build] 构建)
     */
    fun submitItems(items: List<AIChatRecordItem>) {
        submitList(ArrayList(items))
    }

    /**
     * 勾选/取消勾选对话记录 (仅编辑模式有效)
     *
     * 供条目点击(见 [bindEditState])与子控件点击(如图片, 子控件会截走点击)共用。
     *
     * @param record 列表项对应的对话记录
     */
    @SuppressLint("NotifyDataSetChanged")
    fun updateSelectedRecord(record: ChatRecord?) {
        if (!isEditMode || record == null || record.id <= 0) return
        if (!selectedRecordIds.remove(record.id)) {
            selectedRecordIds.add(record.id)
        }
        notifyDataSetChanged()
        listener?.onSelectedItem(selectedRecords)
    }

    /**
     * 全选可勾选的对话记录
     */
    @SuppressLint("NotifyDataSetChanged")
    fun selectAllRecords() {
        if (!isEditMode) return
        selectedRecordIds.clear()
        selectableRecords.forEach { selectedRecordIds.add(it.id) }
        notifyDataSetChanged()
        listener?.onSelectedItem(selectedRecords)
    }

    /**
     * 清空已勾选项
     */
    @SuppressLint("NotifyDataSetChanged")
    fun clearSelectedItems() {
        selectedRecordIds.clear()
        notifyDataSetChanged()
        if (isEditMode) {
            listener?.onSelectedItem(selectedRecords)
        }
    }

    /**
     * 绑定编辑模式的列表项交互: 选择框显示/勾选状态 + 点击切换勾选
     *
     * 会话信息项(布局1)没有选择框, 不调用该方法。
     *
     * 列表项点击不用 [setOnItemClickListener]: 这里要**按编辑模式改绑**成不同行为(编辑模式勾选、
     * 否则进详情), 而在 onBind 里绑 `itemView` 会覆盖掉 BRVAH 在 `onCreateViewHolder` 里注册好的
     * 那个监听 —— 不是 BRVAH 不注册, 是被这里覆盖了。
     *
     * 注意: itemView 上的点击会被**子控件**截走 —— 图片项的子控件(图片)由界面注册
     * `addOnItemChildClickListener` 处理, 编辑模式下自行调用 [updateSelectedRecord] 勾选。
     */
    private fun bindEditState(holder: QuickViewHolder, record: ChatRecord?) {
        holder.setGone(R.id.ivChooseState, !isEditMode)
        holder.itemView.setOnClickListener(
            if (isEditMode) View.OnClickListener { updateSelectedRecord(record) } else null
        )
        if (!isEditMode) return
        val selected = record != null && selectedRecordIds.contains(record.id)
        holder.setImageResource(
            R.id.ivChooseState,
            if (selected) R.drawable.ic_choose_sel else R.drawable.ic_choose_nor
        )
    }

    /**
     * 解析图片的展示尺寸: 宽度最大为一个气泡的可用宽度, 高度按原始宽高比自适应
     *
     * 图片布局为 wrap_content, 若不指定尺寸, Glide 会取 ImageView 当前(可能是复用条目留下的)
     * 尺寸作为加载目标大小, 尺寸随绑定变化会让请求键变化, 造成重复解码、列表反复刷新, 因此这里
     * 先解析出固定尺寸再交给 Glide [com.bumptech.glide.RequestBuilder.override]。
     *
     * 只解析图片头(不加载像素数据), 图片不可读或布局未完成时返回null(保持占位背景)。
     */
    private fun resolveImageSize(imageView: ImageView, imagePath: String): Pair<Int, Int>? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(imagePath, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        val maxWidth = resolveAvailableWidth(imageView)
        if (maxWidth <= 0) return null
        val width = options.outWidth.coerceAtMost(maxWidth)
        val height = (options.outHeight.toLong() * width / options.outWidth).toInt()
        return width to height.coerceAtLeast(1)
    }

    /**
     * 计算图片的可用宽度: 列表宽度 - 图片左右外边距
     *
     * 布局中图片宽度为 wrap_content, 由左右约束限制在可用宽度内, 这里按同样口径换算。
     * 绑定发生在列表布局过程中, item 可能还未测量, 因此向上取第一个已测量的祖先(如 RecyclerView)。
     */
    private fun resolveAvailableWidth(imageView: ImageView): Int {
        val margin = (imageView.layoutParams as? ViewGroup.MarginLayoutParams)
            ?.let { it.marginStart + it.marginEnd } ?: 0
        var ancestor: View? = imageView.parent as? View
        while (ancestor != null && ancestor.width <= 0) {
            ancestor = ancestor.parent as? View
        }
        return (ancestor?.width ?: 0) - margin
    }

    /**
     * 布局1: 会话信息 (时间戳)
     */
    private inner class SessionInfoViewHolder :
        OnMultiItem<AIChatRecordItem, QuickViewHolder>() {

        override fun onCreate(context: Context, parent: ViewGroup, viewType: Int): QuickViewHolder {
            return QuickViewHolder(R.layout.item_chat_session_info, parent)
        }

        override fun onBind(holder: QuickViewHolder, position: Int, item: AIChatRecordItem?) {
            val data = item as? AIChatRecordItem.SessionInfo ?: return
            holder.setText(R.id.tvSessionTime, data.timeText)
        }
    }

    /**
     * 布局2: 用户记录 (提问)
     */
    private inner class UserTextViewHolder :
        OnMultiItem<AIChatRecordItem, QuickViewHolder>() {

        override fun onCreate(context: Context, parent: ViewGroup, viewType: Int): QuickViewHolder {
            return QuickViewHolder(R.layout.item_chat_record_user, parent)
        }

        override fun onBind(holder: QuickViewHolder, position: Int, item: AIChatRecordItem?) {
            val data = item as? AIChatRecordItem.UserText ?: return
            holder.setText(R.id.tvText, data.record.chatContent)
            bindEditState(holder, data.record)
        }
    }

    /**
     * 布局3: 用户图片 (拍照识图的图片)
     */
    private inner class UserImageViewHolder :
        OnMultiItem<AIChatRecordItem, QuickViewHolder>() {

        override fun onCreate(context: Context, parent: ViewGroup, viewType: Int): QuickViewHolder {
            return QuickViewHolder(R.layout.item_chat_record_image, parent)
        }

        override fun onBind(holder: QuickViewHolder, position: Int, item: AIChatRecordItem?) {
            val data = item as? AIChatRecordItem.UserImage ?: return
            bindEditState(holder, data.record)
            val imageView = holder.getView<ImageView>(R.id.ivRecordImage)
            val size = resolveImageSize(imageView, data.imagePath) ?: return
            Glide.with(imageView)
                .load(File(data.imagePath))
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .skipMemoryCache(false)
                .override(size.first, size.second)
                .transform(imageCorners)
                .into(imageView)
        }
    }

    /**
     * 布局4: 助手应答文本
     */
    private inner class AssistantTextViewHolder :
        OnMultiItem<AIChatRecordItem, QuickViewHolder>() {

        override fun onCreate(context: Context, parent: ViewGroup, viewType: Int): QuickViewHolder {
            return QuickViewHolder(R.layout.item_chat_record_assistant, parent)
        }

        override fun onBind(holder: QuickViewHolder, position: Int, item: AIChatRecordItem?) {
            val data = item as? AIChatRecordItem.AssistantText ?: return
            val record = data.record
            holder.setText(R.id.tvContent, record.chatContent)
            bindEditState(holder, record)
            holder.setImageResource(
                R.id.btnLike,
                if (record.feedback == ChatRecord.FEEDBACK_LIKE) R.drawable.ic_like_sel
                else R.drawable.ic_like_nor
            )
            holder.setImageResource(
                R.id.btnUnLike,
                if (record.feedback == ChatRecord.FEEDBACK_DISLIKE) R.drawable.ic_unlike_sel
                else R.drawable.ic_unlike_nor
            )
        }
    }

    interface OnStateListener {

        /**
         * 回调编辑模式改变
         *
         * @param isEditMode 是否编辑模式
         */
        fun onEditMode(isEditMode: Boolean)

        /**
         * 回调勾选项的变化
         *
         * @param selectedRecords 已勾选的对话记录
         */
        fun onSelectedItem(selectedRecords: List<ChatRecord>)
    }
}
