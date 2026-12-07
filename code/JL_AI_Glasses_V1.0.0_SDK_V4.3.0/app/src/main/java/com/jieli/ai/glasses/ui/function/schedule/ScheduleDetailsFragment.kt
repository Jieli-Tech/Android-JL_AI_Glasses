package com.jieli.ai.glasses.ui.function.schedule

import android.bluetooth.BluetoothDevice
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.ViewModelProvider
import com.github.gzuliyujiang.dialog.ModalDialog
import com.github.gzuliyujiang.wheelpicker.DatimePicker
import com.github.gzuliyujiang.wheelpicker.OptionPicker
import com.github.gzuliyujiang.wheelpicker.annotation.DateMode
import com.github.gzuliyujiang.wheelpicker.annotation.TimeMode
import com.github.gzuliyujiang.wheelpicker.entity.DateEntity
import com.github.gzuliyujiang.wheelpicker.entity.DatimeEntity
import com.github.gzuliyujiang.wheelpicker.entity.TimeEntity
import com.github.gzuliyujiang.wheelview.widget.WheelView
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.data.model.schedule.ScheduleInfo
import com.jieli.ai.glasses.databinding.FragmentScheduleDetailsBinding
import com.jieli.ai.glasses.tool.schedule.ScheduleManager
import com.jieli.ai.glasses.tool.schedule.ScheduleRepeat
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.ui.base.DeviceCtrlFragment
import com.jieli.ai.glasses.util.ScheduleUtil
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.ai.glasses.util.hide
import java.util.Calendar


/**
 * ScheduleDetailsFragment
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 日程详情界面 —— **新增/修改**一条日程
 * @since 2026/8/21
 *
 * note: 带着 [KEY_SCHEDULE] 进来就是修改(值从那条日程回填), 不带就是新增。两者的差别只有「回填」与
 *       保存后的落库动作(见 ScheduleRemindersViewModel.saveSchedule), 界面本身是同一套。
 *
 *       关闭日程([ScheduleInfo.isEnable] = false)**不会删掉这条日程**: 记录还在、列表里还看得到, 只是
 *       到点不再提醒 —— 用户想「先停一阵子」时不必把它删了再重建。
 */
class ScheduleDetailsFragment : DeviceCtrlFragment() {

    companion object {

        /**
         * 待修改的日程 ([ScheduleInfo])
         *
         * 不带它 = 新建。
         */
        const val KEY_SCHEDULE = "key_schedule"
    }

    private lateinit var binding: FragmentScheduleDetailsBinding
    private lateinit var viewModel: ScheduleRemindersViewModel

    /** 正在修改的日程; 新建时为 null */
    private var editingSchedule: ScheduleInfo? = null

    /** 当前选中的提醒时间 */
    private var selectedDatime: DatimeEntity? = null

    /** 当前选中的重复方式 (见 [ScheduleRepeat]) */
    private var selectedRepeat: Int? = null

    /** 当前选中的开关状态 */
    private var selectedEnable: Boolean? = null

    /** 进入本页时原日程的备份 —— 判断用户改没改过就看它(见 [hasScheduleChanged]); 新建时为 null */
    private var originalSchedule: OriginalSchedule? = null

    /** 重复方式选项: 文案 ↔ 取值 (滚轮上就是这几挡, 与设计稿一致) */
    private val repeatOptions: List<Pair<String, Int>> by lazy {
        listOf(
            getString(R.string.repeat_none) to ScheduleRepeat.NONE,
            getString(R.string.repeat_hourly) to ScheduleRepeat.HOURLY,
            getString(R.string.repeat_daily) to ScheduleRepeat.DAILY,
            getString(R.string.repeat_weekly) to ScheduleRepeat.WEEKLY,
            getString(R.string.repeat_monthly) to ScheduleRepeat.MONTHLY
        )
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentScheduleDetailsBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    @Suppress("DEPRECATION")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val device = arguments?.getParcelable<BluetoothDevice>(Constants.KEY_BLUETOOTH_DEVICE)
        if (device == null) {
            finish()
            return
        }
        targetDevice = device
        editingSchedule = arguments?.getParcelable(KEY_SCHEDULE)
        viewModel = ViewModelProvider(
            this,
            ScheduleRemindersViewModel.Factory(device)
        )[ScheduleRemindersViewModel::class]
        initUI()
        addObservers()
    }

    override fun getBluetoothViewModel(): BluetoothViewModel? =
        if (::viewModel.isInitialized) viewModel else null

    override fun addObservers() {
        super.addObservers()
        viewModel.saveScheduleMLD.observe(viewLifecycleOwner) {
            if (!isFragmentValid || it.state != StateResult.STATE_STOP) return@observe
            dismissLoading()
            if (!it.isSuccess()) {
                // 失败就**留在本页**: 用户填的东西还在, 可以直接改了再存一次(退出去就白填了)
                showError(getString(R.string.save_schedule_failed))
                return@observe
            }
            finish()
        }
    }

    private fun initUI() {
        binding.viewTopBar.tvTitle.text = getString(
            if (editingSchedule == null) R.string.create_schedule else R.string.edit_schedule
        )
        binding.viewTopBar.btnLeft.setOnClickListener { finish() }

        // 默认值: 修改时用那条日程原有的, 新建时用「当前时间 / 不重复 / 开启」
        if (selectedDatime == null) {
            selectedDatime =
                editingSchedule?.let { datimeOf(it.dateTime) } ?: DatimeEntity.now()
        }
        if (selectedRepeat == null) {
            selectedRepeat = editingSchedule?.repeat ?: ScheduleRepeat.NONE
        }
        if (selectedEnable == null) {
            selectedEnable = editingSchedule?.isEnable ?: true
        }
        // 回填后就把原值备份下来: 用户接着一改, 上面这几个 selectedXxx 就不是原值了, 没得比
        // (转屏重建时 selectedXxx 还在, 不覆盖)
        if (originalSchedule == null) {
            originalSchedule = editingSchedule?.let {
                OriginalSchedule(
                    name = it.name.trim(),
                    dateTime = datimeOf(it.dateTime).toTimeInMillis(),
                    repeat = it.repeat,
                    isEnable = it.isEnable
                )
            }
        }

        binding.etEventName.addTextChangedListener { _ ->
            updateSaveBtn()
        }
        // 重新创建界面(如转屏)时保留用户已经填的内容, 只补还没有值的
        if (binding.etEventName.text.isNullOrEmpty()) {
            binding.etEventName.setText(editingSchedule?.name.orEmpty())
        }

        binding.btnSave.setOnClickListener {
            saveSchedule()
        }

        ViewUtil.updateSettingSwitch(
            binding.viewScheduleSwitch,
            getString(R.string.schedule_settings),
            isChecked = selectedEnable == true,
            onCheckedChangeListener = { _, isChecked ->
                selectedEnable = isChecked
                updateSaveBtn()
            }
        )

        ViewUtil.updateSettingsText(
            binding.viewDate,
            title = getString(R.string.schedule_date),
            value = formatDatime(),
            onClickListener = { showDateTimePicker() }
        )

        ViewUtil.updateSettingsText(
            binding.viewRepeat,
            title = getString(R.string.schedule_repeat),
            value = formatRepeat(),
            onClickListener = { showRepeatPicker() }
        )
        updateSaveBtn()
    }

    /**
     * 显示日期时间滚轮选择器（年/月/日/时/分）
     */
    private fun showDateTimePicker() {
        val picker = DatimePicker(requireActivity())
        picker.getWheelLayout().apply {
            setDateLabel(
                getString(R.string.picker_year),
                getString(R.string.picker_month),
                getString(R.string.picker_day)
            )
            setTimeLabel(
                getString(R.string.picker_hour),
                getString(R.string.picker_minute),
                getString(R.string.picker_second)
            )
            setDateMode(DateMode.YEAR_MONTH_DAY)
            // 24小时制，不显示秒
            setTimeMode(TimeMode.HOUR_24_NO_SECOND)
            // 可选范围：见 [minDatime]
            setRange(minDatime(), DatimeEntity.yearOnFuture(10))
            selectedDatime?.let { setDefaultValue(it) }
            setResetWhenLinkage(false, false)
        }
        picker.setOnDatimePickedListener { year, month, day, hour, minute, _ ->
            selectedDatime = DatimeEntity().apply {
                date = DateEntity.target(year, month, day)
                time = TimeEntity.target(hour, minute, 0)
            }
            binding.viewDate.tvValue.text = formatDatime()
            updateSaveBtn()
        }
        styleWheelView(picker.getWheelLayout().yearWheelView)
        styleWheelView(picker.getWheelLayout().monthWheelView)
        styleWheelView(picker.getWheelLayout().dayWheelView)
        styleWheelView(picker.getWheelLayout().hourWheelView)
        styleWheelView(picker.getWheelLayout().minuteWheelView)
        // 铺满整行的指示线：关闭各列短指示线，改为整行自绘
        applyFullWidthIndicator(picker)
        stylePicker(picker)
        picker.show()
    }

    /**
     * 显示重复方式滚轮选择器
     */
    private fun showRepeatPicker() {
        val picker = OptionPicker(requireActivity())
        picker.setData(repeatOptions.map { it.first })
        picker.setDefaultValue(formatRepeat())
        picker.setOnOptionPickedListener { _, item ->
            selectedRepeat = repeatOptions.firstOrNull { it.first == item.toString() }?.second
            binding.viewRepeat.tvValue.text = formatRepeat()
            updateSaveBtn()
        }
        stylePicker(picker)
        picker.show()
    }

    /**
     * 统一弹窗样式：取消/确定按钮改为设计稿蓝色、白色圆角底部弹窗
     */
    private fun stylePicker(dialog: ModalDialog) {
        val blue = ContextCompat.getColor(requireContext(), R.color.blue_165DFF)
        dialog.getCancelView().setTextColor(blue)
        dialog.getOkView().setTextColor(blue)
        dialog.topLineView.hide()
        dialog.bodyView.let {
            val lp = it.layoutParams
            val dp16 = ViewUtil.dp2px(requireContext(), 16)
            if (lp is LinearLayout.LayoutParams) {
                lp.setMargins(dp16, dp16, dp16, dp16)
            }
            it.layoutParams = lp
        }
        // 白色背景 + 顶部圆角（底部弹窗）
        dialog.setBackgroundResource(R.drawable.bg_c16_0_16_0_white_shape)
    }

    /**
     * 按设计稿统一样式：非选中 15sp、选中 16sp、颜色 #1D2129、右对齐、无渐变无指示线
     */
    private fun styleWheelView(wheel: WheelView) {
        wheel.apply {
            textSize = ViewUtil.dp2px(requireContext(), 15).toFloat()
            textColor = ContextCompat.getColor(requireContext(), R.color.black_4D1D2129)
            selectedTextSize = ViewUtil.dp2px(requireContext(), 16).toFloat()
            selectedTextColor = ContextCompat.getColor(requireContext(), R.color.black_1D2129)
            visibleItemCount = 5
            isSameWidthEnabled = true
            isAtmosphericEnabled = false
            isIndicatorEnabled = false
            isCyclicEnabled = false
        }
    }

    /**
     * 时间选择器的下界
     *
     * 新建议「现在」为起点(给过去的时间设提醒没有意义); 修改一条**已经过期**的日程时要放它原来那一刻
     * —— 否则滚轮会把默认值顶到范围内, 用户不动时间直接保存, 时间就被悄悄挪到了现在。
     */
    private fun minDatime(): DatimeEntity {
        val existMillis = editingSchedule?.dateTime ?: return DatimeEntity.now()
        return if (existMillis < System.currentTimeMillis()) {
            datimeOf(existMillis)
        } else {
            DatimeEntity.now()
        }
    }

    /**
     * 毫秒时间戳 → 滚轮实体(年/月/日 + 时/分)
     */
    private fun datimeOf(millis: Long): DatimeEntity {
        val calendar = Calendar.getInstance().apply { timeInMillis = millis }
        return DatimeEntity().apply {
            date = DateEntity.target(calendar)
            time = TimeEntity.target(calendar)
        }
    }

    private fun formatDatime(): String? {
        val millis = selectedDatime?.toTimeInMillis() ?: return null
        return ScheduleUtil.formatScheduleTime(millis)
    }

    /**
     * 重复方式的展示文案
     *
     * 「工作日」不在滚轮的那几挡里(设计稿是 5 挡), 但 AI 对话建的日程可能是工作日重复 —— 它至少要能
     * **显示出来**, 否则用户打开这条日程随手一保存, 就被静默改成了「不重复」。用户在滚轮里选了别的,
     * 才真的改掉它。
     */
    private fun formatRepeat(): String {
        val value = selectedRepeat ?: ScheduleRepeat.NONE
        if (value == ScheduleRepeat.WEEKDAY) return getString(R.string.repeat_weekday)
        return repeatOptions.firstOrNull { it.second == value }?.first
            ?: getString(R.string.repeat_none)
    }

    /**
     * 时间选择器：各列自带的指示线只会画在本列宽度内，
     * 这里关闭它们，改为在整行上、下各画一条铺满的指示线。
     */
    private fun applyFullWidthIndicator(picker: DatimePicker) {
        val layout = picker.getWheelLayout()
        // 关闭各列自带的短指示线
        layout.setIndicatorEnabled(false)
        // 铺满整行的两条指示线（背景 Drawable）
        layout.background = FullWidthIndicatorDrawable(
            lineColor = ContextCompat.getColor(requireContext(), R.color.gray_E5E6EB),
            lineHeightPx = ViewUtil.dp2px(requireContext(), 1).toFloat(),
            visibleItemCount = layout.yearWheelView.visibleItemCount
        )
    }

    private fun checkScheduleIsValid(): Boolean {
        val eventName = binding.etEventName.text.toString().trim()
        if (eventName.isEmpty()) return false
        return selectedDatime != null && selectedRepeat != null
    }

    /**
     * 用户改过这条日程没有
     *
     * 新建时没有可比的原值, 只要能存就放开按钮; 修改时逐项跟 [originalSchedule] 比 —— 一项没动 = 没改过,
     * 按钮就不使能(用户点进来又原样保存, 只会白白刷一遍日程, 还可能把重复日程的下一次触发时刻往后挪)。
     */
    private fun hasScheduleChanged(): Boolean {
        val original = originalSchedule ?: return true
        if (binding.etEventName.text.toString().trim() != original.name) return true
        if (selectedDatime?.toTimeInMillis() != original.dateTime) return true
        if (selectedRepeat != original.repeat) return true
        if (selectedEnable != original.isEnable) return true
        return false
    }

    private fun updateSaveBtn() {
        val enabled = checkScheduleIsValid() && hasScheduleChanged()
        binding.btnSave.apply {
            isEnabled = enabled
            isClickable = enabled
            setBackgroundResource(if (enabled) R.drawable.bg_btn_c25_blue_gray_selector else R.drawable.bg_c25_gray_shape)
        }
    }

    /**
     * 保存日程
     *
     * 序号沿用被修改的那条 —— 它同时是「新增还是修改」的判据(见 ScheduleRemindersViewModel.saveSchedule),
     * 新建用占位值。
     */
    private fun saveSchedule() {
        val millis = selectedDatime?.toTimeInMillis() ?: return
        if (!checkScheduleIsValid()) return
        val exist = editingSchedule
        val schedule = ScheduleInfo(
            id = exist?.id ?: ScheduleManager.NO_ID,
            type = exist?.type ?: ScheduleManager.TYPE_NORMAL,
            name = binding.etEventName.text.toString().trim(),
            dateTime = millis,
            repeat = selectedRepeat ?: ScheduleRepeat.NONE,
            isEnable = selectedEnable == true
        )
        showLoading()
        viewModel.saveSchedule(schedule)
    }

    /**
     * 铺满整行的滚轮指示线：在选中项上、下各画一条横线
     */
    private class FullWidthIndicatorDrawable(
        lineColor: Int,
        private val lineHeightPx: Float,
        private val visibleItemCount: Int
    ) : Drawable() {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lineColor
            style = Paint.Style.FILL
        }

        override fun draw(canvas: Canvas) {
            if (bounds.width() <= 0 || bounds.height() <= 0) return
            val centerY = bounds.exactCenterY()
            // 行高 = 整个滚轮高度 / 可见项数
            val halfItem = bounds.height() / (2f * visibleItemCount)
            val halfLine = lineHeightPx / 2f
            val right = bounds.width().toFloat()
            canvas.drawRect(
                0f,
                centerY - halfItem - halfLine,
                right,
                centerY - halfItem + halfLine,
                paint
            )
            canvas.drawRect(
                0f,
                centerY + halfItem - halfLine,
                right,
                centerY + halfItem + halfLine,
                paint
            )
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /**
     * 进入本页时原日程的备份 (用于 [hasScheduleChanged] 的比对)
     *
     * [dateTime] 存的是**归一化后**的毫秒值 —— 与时间滚轮取同一套换算, 用户没动过滚轮时两边必然相等,
     * 不会因为原数据带着秒/毫秒就被判成「改过了」。
     */
    private data class OriginalSchedule(
        val name: String,
        val dateTime: Long,
        val repeat: Int,
        val isEnable: Boolean
    )

}
