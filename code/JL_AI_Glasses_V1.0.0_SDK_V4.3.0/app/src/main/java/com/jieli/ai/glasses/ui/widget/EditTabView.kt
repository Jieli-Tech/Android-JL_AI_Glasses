/**
 * Des: 编辑模式底部TabView，用于遮挡主BottomNavigationView
 * 上行：编辑模式切换 tab（裁剪/滤镜/调节）+ 蓝色下划线指示器
 * 下行：操作按钮（保存/分享/收藏/删除），收藏按钮区分取消收藏和收藏状态
 * author: zhm
 * date: 2026/07/16
 * Copyright: Jieli Technology
 * Modify date:
 * Modified by:
 */
package com.jieli.ai.glasses.ui.widget

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.jieli.ai.glasses.R

/**
 * 编辑模式底部工具栏
 *
 * 上行：裁剪 / 滤镜 / 调节 三个编辑模式 tab，选中态蓝色文字 + 底部指示条
 * 下行：保存 / 分享 / 收藏 / 删除 四个操作按钮
 */
class EditTabView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {


    interface OnActionClickListener {
        fun onSaveClick()
        fun onShareClick()
        fun onFavoriteClick(isFavorite: Boolean)
        fun onDeleteClick()
    }

    private var onActionClickListener: OnActionClickListener? = null
    private var selectedIndex = 0
    private var isFavorite = false

    private val tabViews = mutableListOf<View>()

    // 收藏按钮引用（用于状态切换）
    private var favoriteIconView: ImageView? = null
    private var favoriteTextView: TextView? = null

    companion object {
        private const val COLOR_SELECTED = "#FF3D9AFF"
        private const val COLOR_UNSELECTED = "#80000000"
        private const val COLOR_WHITE = "#FFFFFFFF"
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.parseColor(COLOR_WHITE))
        // ====== 下行：操作按钮行 ======
        val actionRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        }

        // 保存
        actionRow.addView(
            createActionView(
                R.string.edit_action_save,
                R.drawable.ic_photo_icon_download_black,
                null
            )
        )
        // 分享
        actionRow.addView(
            createActionView(R.string.edit_action_share, R.drawable.ic_photo_icon_share_black, null)
        )
        // 收藏（特殊处理：可切换图标）
        actionRow.addView(
            createActionView(
                R.string.edit_action_favorite, R.drawable.ic_photo_icon_like_black,
                ActionType.FAVORITE
            )
        )
        // 删除
        actionRow.addView(
            createActionView(
                R.string.edit_action_delete,
                R.drawable.ic_photo_icon_delete_black,
                null
            )
        )

        addView(actionRow)

        // 初始选中第一个 tab
        updateSelection(0)
    }


    fun setOnActionClickListener(listener: OnActionClickListener) {
        this.onActionClickListener = listener
    }

    fun selectTab(position: Int) {
        if (position in tabViews.indices) {
            updateSelection(position)
        }
    }

    fun setFavorite(favorite: Boolean) {
        isFavorite = favorite
        refreshFavoriteState()
    }

    fun isFavorite(): Boolean = isFavorite


    private fun createActionView(
        textResId: Int,
        iconRes: Int,
        actionType: ActionType?
    ): View {
        val isFavAction = actionType == ActionType.FAVORITE

        return LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)

            val iconView = ImageView(context).apply {
                val iconSize = (24 * context.resources.displayMetrics.density + 0.5f).toInt()
                layoutParams = LayoutParams(iconSize, iconSize).apply { bottomMargin = 1 }
                setImageResource(iconRes)
                if (!isFavAction) {
                    setColorFilter(Color.parseColor(COLOR_UNSELECTED))
                }
            }
            if (isFavAction) favoriteIconView = iconView

            val textView = TextView(context).apply {
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                text = context.getString(textResId)
                textSize = 10f
                setTextColor(Color.parseColor(COLOR_UNSELECTED))
            }
            if (isFavAction) favoriteTextView = textView

            addView(iconView)
            addView(textView)

            setOnClickListener {
                when (actionType) {
                    ActionType.FAVORITE -> {
                        isFavorite = !isFavorite
                        refreshFavoriteState()
                        onActionClickListener?.onFavoriteClick(isFavorite)
                    }

                    else -> {
                        when (textResId) {
                            R.string.edit_action_save -> onActionClickListener?.onSaveClick()
                            R.string.edit_action_share -> onActionClickListener?.onShareClick()
                            R.string.edit_action_delete -> onActionClickListener?.onDeleteClick()
                        }
                    }
                }
            }
        }
    }

    private fun updateSelection(index: Int) {
        selectedIndex = index
        for (i in tabViews.indices) {
            refreshTabState(tabViews[i], i == index)
        }
    }

    private fun refreshTabState(tabView: View, isSelected: Boolean) {
        val selectedColor = Color.parseColor(COLOR_SELECTED)
        val unselectedColor = Color.parseColor(COLOR_UNSELECTED)

        (tabView as? LinearLayout)?.let { ll ->
            for (j in 0 until ll.childCount) {
                when (val child = ll.getChildAt(j)) {
                    is TextView -> child.setTextColor(if (isSelected) selectedColor else unselectedColor)
                    is View -> {
                        // 最后一个子视图是指示条
                        if (j == ll.childCount - 1) {
                            child.visibility = if (isSelected) VISIBLE else GONE
                        }
                    }
                }
            }
        }
    }

    private fun refreshFavoriteState() {
        favoriteIconView?.setImageResource(
            if (isFavorite) R.drawable.ic_photo_icon_unlike_black
            else R.drawable.ic_photo_icon_like_black
        )
        favoriteTextView?.setText(if (isFavorite) R.string.edit_action_cancel_favorite else R.string.edit_action_favorite)
    }

    private enum class ActionType {
        FAVORITE
    }
}
