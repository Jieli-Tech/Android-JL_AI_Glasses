package com.jieli.ai.glasses.ui.ai.translation

import android.content.Context
import android.view.ViewGroup
import android.widget.TextView
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.QuickViewHolder
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.ai.glasses.data.model.translation.TranslationSession
import com.jieli.ai.glasses.data.model.translation.TranslationSessionRecord
import com.jieli.ai.glasses.util.TranslateUtil
import com.jieli.bluetooth.bean.translation.TranslationMode

/**
 * SessionRecordAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/19 9:55
 * note: 会议记录适配器
 */
class SessionRecordAdapter(
    val listener: OnStateListener? = null
) : BaseQuickAdapter<TranslationSessionRecord, QuickViewHolder>() {

    var isEditMode: Boolean = false
        set(value) {
            if (value != field) {
                field = value
                listener?.onEditMode(value)
                clearSelectedItems()
            }
        }

    val selectedItemList = mutableListOf<TranslationSessionRecord>()

    override fun onBindViewHolder(
        holder: QuickViewHolder,
        position: Int,
        item: TranslationSessionRecord?
    ) {
        if (item == null) return
        val record = getFirstRecord(item) ?: return
        val startTime = item.session.startTime
        holder.getView<TextView>(R.id.tvMode).apply {
            text = getTranslationModeName(item.session)
            setCompoundDrawablesRelativeWithIntrinsicBounds(
                getTranslationModeRes(item.session),
                0, 0, 0
            )
        }
        holder.setText(R.id.tvDate, TranslateUtil.formatSessionRecordTime(startTime))
        holder.setText(R.id.tvSrc, record.srcText)
        holder.setText(R.id.tvDest, record.destText)
        holder.setGone(R.id.ivStatus, !isEditMode)
        if (isEditMode) {
            val isSelectedItem = isSelectedITem(item)
            holder.setImageResource(
                R.id.ivStatus,
                if (isSelectedItem) R.drawable.ic_choose_sel else R.drawable.ic_choose_nor
            )
        }
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int
    ): QuickViewHolder = QuickViewHolder(R.layout.item_session_record, parent)


    fun isSelectedITem(sessionRecord: TranslationSessionRecord?): Boolean {
        if (null == sessionRecord || selectedItemList.isEmpty()) return false
        return selectedItemList.contains(sessionRecord)
    }

    fun findItemBySessionID(sessionID: Int): TranslationSessionRecord? {
        if (items.isEmpty()) return null
        for (record in items) {
            if (record.session.id == sessionID) return record
        }
        return null
    }

    fun updateSelectedItem(sessionRecord: TranslationSessionRecord?) {
        if (null == sessionRecord || !isEditMode) return
        if (isSelectedITem(sessionRecord)) {
            selectedItemList.remove(sessionRecord)
        } else {
            selectedItemList.add(sessionRecord)
        }
        notifyDataSetChanged()
        listener?.onSelectedItem(selectedItemList.toList())
    }

    fun clearSelectedItems() {
        selectedItemList.clear()
        notifyDataSetChanged()
        if (isEditMode) {
            listener?.onSelectedItem(selectedItemList.toList())
        }
    }

    fun allSelectedItems() {
        if (!isEditMode) return
        selectedItemList.clear()
        for (record in items) {
            selectedItemList.add(record)
        }
        notifyDataSetChanged()
        listener?.onSelectedItem(selectedItemList.toList())
    }

    private fun getFirstRecord(sessionRecord: TranslationSessionRecord): TranslationRecord? {
        return sessionRecord.records.firstOrNull()
    }

    private fun getTranslationModeRes(session: TranslationSession): Int {
        return when (session.translationMode) {
            TranslationMode.MODE_RECORDING_TRANSLATION -> R.drawable.ic_simultaneous_translation_small_blue
            TranslationMode.MODE_FACE_TO_FACE_TRANSLATION -> R.drawable.ic_face_to_face_translation_small_orange
            TranslationMode.MODE_CALL_TRANSLATION -> R.drawable.ic_call_translation_blue
            else -> 0
        }
    }

    private fun getTranslationModeName(session: TranslationSession): String {
        return when (session.translationMode) {
            TranslationMode.MODE_RECORDING_TRANSLATION -> context.getString(R.string.simultaneous_interpreting)
            TranslationMode.MODE_FACE_TO_FACE_TRANSLATION -> context.getString(R.string.face_to_face_translation)
            TranslationMode.MODE_CALL_TRANSLATION -> "Call Translation"
            else -> ""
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
         * 回调选择项的变化
         *
         * @param selectedItems 选择项
         */
        fun onSelectedItem(selectedItems: List<TranslationSessionRecord>)

    }
}