package com.jieli.ai.glasses.ui.ai.translation

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.jieli.ai.glasses.data.local.repository.TranslationRepository
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.data.model.translation.TranslationSessionRecord
import com.jieli.ai.glasses.ui.base.BaseViewModel
import com.jieli.ai.glasses.util.TranslateUtil
import com.jieli.bluetooth.constant.ErrorCode

/**
 * TranslationRecordViewModel
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译记录逻辑实现
 * @since 2026/8/18
 */
class TranslationRecordViewModel : BaseViewModel() {

    companion object {

        const val OP_QUERY_TRANSLATION_SESSION_RECORD = 0x9001

        const val OP_DELETE_TRANSLATION_SESSION = 0x9002

        const val PAGE_LIMIT = 20

        private val MIN_START_TIME = TranslateUtil.getDayStartTime(
            TranslateUtil.getDateFormYMD(2026, 1, 1)
        )
    }

    /** 翻译记录数据库 */
    private val repository = TranslationRepository.getInstance()

    /** 翻译会议记录回调 */
    private val _sessionRecordMLD =
        MutableLiveData<StateResult<MutableList<TranslationSessionRecord>>>()
    val sessionRecordMLD: LiveData<StateResult<MutableList<TranslationSessionRecord>>> =
        _sessionRecordMLD

    /** 删除会议记录结果回调 */
    private val _deleteSessionMLD = MutableLiveData<StateResult<Map<Int, Boolean>>>()
    val deleteSessionMLD: LiveData<StateResult<Map<Int, Boolean>>> = _deleteSessionMLD

    fun queryTranslationSessions(translationMode: Int, endTime: Long) {
        if (_sessionRecordMLD.value?.state == StateResult.STATE_WORKING) {
            //查询中
            return
        }
        _sessionRecordMLD.value = StateResult(
            OP_QUERY_TRANSLATION_SESSION_RECORD, StateResult.STATE_WORKING,
            ErrorCode.ERR_NONE
        )
        repository.querySessionRecords(
            translationMode,
            endTime,
            MIN_START_TIME,
            PAGE_LIMIT
        ) { records ->
            _sessionRecordMLD.postValue(
                StateResult(
                    OP_QUERY_TRANSLATION_SESSION_RECORD,
                    StateResult.STATE_STOP,
                    ErrorCode.ERR_NONE,
                    data = records.toMutableList()
                )
            )
        }
    }


    fun deleteSessions(sessionRecords: List<TranslationSessionRecord>) {
        if (_deleteSessionMLD.value?.state == StateResult.STATE_WORKING) {
            //删除中
            return
        }
        val sessionIdList = sessionRecords.map { it.session.id }
        if (sessionIdList.isEmpty()) {
            _deleteSessionMLD.postValue(
                StateResult(
                    OP_DELETE_TRANSLATION_SESSION,
                    StateResult.STATE_STOP,
                    ErrorCode.SUB_ERR_PARAMETER
                )
            )
            return
        }
        _deleteSessionMLD.value = StateResult(
            OP_DELETE_TRANSLATION_SESSION, StateResult.STATE_WORKING,
            ErrorCode.ERR_NONE
        )
        repository.removeTranslationSession(sessionIdList) { resultMap ->
            _deleteSessionMLD.postValue(
                StateResult(
                    OP_DELETE_TRANSLATION_SESSION,
                    StateResult.STATE_STOP,
                    ErrorCode.ERR_NONE, data = resultMap
                )
            )
        }
    }

}