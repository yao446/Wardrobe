package com.example.wardrobe.ui

import android.app.DatePickerDialog
import android.graphics.drawable.RotateDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.view.doOnPreDraw
import androidx.fragment.app.Fragment
import com.example.wardrobe.MainActivity
import com.example.wardrobe.R
import com.example.wardrobe.data.ImageStore
import com.example.wardrobe.domain.TailPlanCalculator
import androidx.lifecycle.ViewModelProvider
import com.example.wardrobe.viewmodel.TailPlanViewModel
import com.example.wardrobe.domain.TailPlanTotal
import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

class TailPlanFragment : Fragment(R.layout.fragment_tail_plan) {
    private val host: MainActivity get() = requireActivity() as MainActivity
    private var viewContent: LinearLayout? = null
    private var selectedMonth = YearMonth.now()
    private var selectedDay = LocalDate.now()
    private var mode = MODE_MONTH
    private var scope = SCOPE_CALENDAR
    private var datePicker: DatePickerDialog? = null
    private val model by lazy { ViewModelProvider(this)[TailPlanViewModel::class.java] }
    private val images by lazy { ImageStore(requireContext()) }
    private var pendingScroll: Int? = null

    internal fun cancelScrollRestore() {
        if (viewContent != null) pendingScroll = null
    }

    private var renderVersion = 0
    private class PhotoRow(val section: View, val card: View, val photo: ImageView, val name: String?) {
        val top get() = section.top + card.top
        val bottom get() = section.top + card.bottom
    }
    private val photoRows = mutableListOf<PhotoRow>()
    private var boundPhotos = IntRange.EMPTY
    private var hidden = false
    private val renderPage: () -> Unit = { model.page.value?.let(::render) }
    private val monthFormat = DateTimeFormatter.ofPattern("uuuu年M月", Locale.CHINA)
    private val dayFormat = DateTimeFormatter.ofPattern("uuuu年M月d日", Locale.CHINA)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        WardrobeUi.styleNavigation(requireActivity().findViewById(R.id.bottom_navigation))
        viewContent = view.findViewById(R.id.tail_plan_content)
        (view as ScrollView).setOnScrollChangeListener { _, _, _, _, _ -> bindVisiblePhotos(view) }
        if (savedInstanceState != null) {
            selectedMonth = runCatching { YearMonth.parse(savedInstanceState.getString(KEY_MONTH)) }.getOrDefault(YearMonth.now())
            selectedDay = runCatching { LocalDate.parse(savedInstanceState.getString(KEY_DAY)) }.getOrDefault(selectedMonth.atDay(1))
            mode = savedInstanceState.getString(KEY_MODE)?.takeIf { it == MODE_MONTH || it == MODE_DAY } ?: MODE_MONTH
            scope = savedInstanceState.getString(KEY_SCOPE)?.takeIf {
                it in listOf(SCOPE_CALENDAR, SCOPE_ALL, SCOPE_UNDATED, SCOPE_INCOMPLETE)
            } ?: SCOPE_CALENDAR
        }
        pendingScroll = savedInstanceState?.getInt(KEY_SCROLL) ?: pendingScroll
        model.page.observe(viewLifecycleOwner) { page ->
            if (page.source === model.updates.value) render(page)
        }
    }

    override fun onResume() {
        super.onResume()
        model.checkDate()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(KEY_SCROLL, pendingScroll ?: (view as? ScrollView)?.scrollY ?: 0)
        outState.putString(KEY_MONTH, selectedMonth.toString())
        outState.putString(KEY_DAY, selectedDay.toString())
        outState.putString(KEY_MODE, mode)
        outState.putString(KEY_SCOPE, scope)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        datePicker?.dismiss()
        datePicker = null
        renderVersion++
        pendingScroll = pendingScroll ?: (view as? ScrollView)?.scrollY
        (view as? ScrollView)?.setOnScrollChangeListener(null as View.OnScrollChangeListener?)
        clearPhotos()
        viewContent = null
        super.onDestroyView()
    }

    private fun render(page: TailPlanViewModel.Page) {
        val content = viewContent ?: return
        if (!isAdded) return
        val scroller = view as? ScrollView
        val scrollPosition = pendingScroll ?: scroller?.scrollY ?: 0
        val version = ++renderVersion
        clearPhotos()
        hidden = page.source.hideAmounts
        content.removeAllViews()
        WardrobeUi.header(content, "定尾计划", "把喜欢的到来，记在日历里。")
        val overview = block(content, "全部待补计划", true)
        val overall = page.all.total
        financialRow(overview, "待补收藏", "${page.all.itemCount} 件 · ${page.all.cards.size} 笔")
        financialRow(overview, "这些记录已付定金", amount(overall.depositCents))
        financialRow(overview, "待补尾款", totalAmount(overall))
        text(overview, "按月份和日期查看补款；金额不含邮费。", 12, WardrobeUi.muted)

        val shortcuts = HorizontalScrollView(requireContext()).apply { isHorizontalScrollBarEnabled = false }
        val shortcutRow = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
        shortcuts.addView(shortcutRow)
        content.addView(shortcuts, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        choice(shortcutRow, "全部 ${page.all.cards.size}", scope == SCOPE_ALL) { scope = SCOPE_ALL; renderPage() }
        choice(shortcutRow, "日期待定 ${page.undated.cards.size}", scope == SCOPE_UNDATED) { scope = SCOPE_UNDATED; renderPage() }
        choice(shortcutRow, "待完善 ${page.incomplete.cards.size}", scope == SCOPE_INCOMPLETE) { scope = SCOPE_INCOMPLETE; renderPage() }

        val calendar = block(content, "选择时间")
        val modeRow = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
        calendar.addView(modeRow, LinearLayout.LayoutParams(-1, -2))
        choice(modeRow, "按月", scope == SCOPE_CALENDAR && mode == MODE_MONTH, true, R.drawable.ic_plan) {
            mode = MODE_MONTH; scope = SCOPE_CALENDAR; renderPage()
        }
        choice(modeRow, "按日", scope == SCOPE_CALENDAR && mode == MODE_DAY, true, R.drawable.ic_plan) {
            mode = MODE_DAY; scope = SCOPE_CALENDAR; renderPage()
        }
        val yearRow = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        calendar.addView(yearRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val previous = Button(requireContext()).apply {
            WardrobeUi.styleButton(this, "text")
            contentDescription = "上一年"; minWidth = dp(48); minimumWidth = dp(48)
            WardrobeUi.buttonIcon(this, R.drawable.ic_back)
            compoundDrawablePadding = 0
            isEnabled = selectedMonth.year > 1
            setOnClickListener { selectMonth(selectedMonth.minusYears(1)); scope = SCOPE_CALENDAR; renderPage() }
        }
        val year = TextView(requireContext()).apply {
            WardrobeUi.styleText(this, true); text = "${selectedMonth.year}年"; gravity = Gravity.CENTER; textSize = 18f
        }
        val next = Button(requireContext()).apply {
            WardrobeUi.styleButton(this, "text")
            contentDescription = "下一年"; minWidth = dp(48); minimumWidth = dp(48)
            WardrobeUi.buttonIcon(this, R.drawable.ic_back, atEnd = true)
            compoundDrawablesRelative[2]?.let { arrow ->
                val rotated = RotateDrawable().apply {
                    drawable = arrow; fromDegrees = 180f; toDegrees = 180f
                    setBounds(0, 0, dp(18), dp(18))
                    setLevel(10_000)
                }
                setCompoundDrawablesRelative(null, null, rotated, null)
            }
            compoundDrawablePadding = 0
            isEnabled = selectedMonth.year < 9999
            setOnClickListener { selectMonth(selectedMonth.plusYears(1)); scope = SCOPE_CALENDAR; renderPage() }
        }
        yearRow.addView(previous, LinearLayout.LayoutParams(-2, -2))
        yearRow.addView(year, LinearLayout.LayoutParams(0, -2, 1f))
        yearRow.addView(next, LinearLayout.LayoutParams(-2, -2))
        val columns = if (resources.configuration.screenWidthDp >= 420 && resources.configuration.fontScale <= 1.2f) 4 else 3
        val months = GridLayout(requireContext()).apply { columnCount = columns }
        calendar.addView(months, LinearLayout.LayoutParams(-1, -2))
        for (monthNumber in 1..12) {
            val month = YearMonth.of(selectedMonth.year, monthNumber)
            val monthRows = page.months[month] ?: page.empty
            val monthTotal = monthRows.total
            val moneyLine = if (monthTotal.unknownCount > 0) "已知 ${amount(monthTotal.knownCents)}" else amount(monthTotal.knownCents)
            val unknownLine = if (monthTotal.unknownCount > 0) "\n+ ${monthTotal.unknownCount} 笔待确认" else ""
            val monthButton = Button(requireContext()).apply {
                WardrobeUi.styleSelection(this)
                isSelected = scope == SCOPE_CALENDAR && selectedMonth == month
                text = "${monthNumber}月\n$moneyLine$unknownLine"
                textSize = 12f; isAllCaps = false; setSingleLine(false); setHorizontallyScrolling(false)
                maxLines = Int.MAX_VALUE; ellipsize = null; minHeight = dp(70)
                setPadding(dp(4), dp(10), dp(4), dp(10))
                contentDescription = "${month.format(monthFormat)}，${monthRows.cards.size} 笔待补计划，${totalAmount(monthTotal)}"
                setOnClickListener {
                    if (selectedMonth == month && mode == MODE_MONTH && scope == SCOPE_CALENDAR) return@setOnClickListener
                    selectMonth(month); mode = MODE_MONTH; scope = SCOPE_CALENDAR; renderPage()
                }
            }
            months.addView(monthButton, GridLayout.LayoutParams().apply {
                width = 0; height = -2
                columnSpec = GridLayout.spec((monthNumber - 1) % columns, 1f)
                rowSpec = GridLayout.spec((monthNumber - 1) / columns)
                setMargins(dp(4), dp(4), dp(4), dp(4))
            })
        }
        if (mode == MODE_DAY) {
            val dateButton = Button(requireContext()).apply {
                text = "选择日期：${selectedDay.format(dayFormat)}"; WardrobeUi.styleButton(this, "secondary")
                WardrobeUi.buttonIcon(this, R.drawable.ic_plan)
                setOnClickListener { chooseDate() }
            }
            calendar.addView(dateButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        val sections = mutableListOf<Sequence<() -> Unit>>()
        when (scope) {
            SCOPE_ALL -> sections += showPlans(content, "全部待补计划", page.all)
            SCOPE_UNDATED -> sections += showPlans(content, "日期待定", page.undated, "补充预计月份或日期后，就能在日历中查看。")
            SCOPE_INCOMPLETE -> sections += showPlans(content, "待完善计划", page.incomplete,
                "已付定金，尚未填写尾款。参考金额不计入上方总额，请按店铺通知补充计划。", true)
            else -> {
                if (mode == MODE_DAY) {
                    sections += showPlans(content, selectedDay.format(dayFormat), page.days[selectedDay] ?: page.empty)
                    sections += showPlans(content, "本月日期未定", page.monthOnly[selectedMonth] ?: page.empty,
                        "仅确定 ${selectedMonth.format(monthFormat)}，不计入所选当天。")
                } else sections += showPlans(content, selectedMonth.format(monthFormat), page.months[selectedMonth] ?: page.empty)
            }
        }
        // Keep view creation on the main thread and bound the work per frame.
        val remaining = sections.asSequence().flatten().iterator()
        pendingScroll = scrollPosition.takeIf { it > 0 }
        fun appendRows() {
            if (version != renderVersion || viewContent !== content) return
            var added = 0
            while (remaining.hasNext() && added++ < 5) remaining.next().invoke()
            if (scroller != null) content.doOnPreDraw {
                if (version == renderVersion && viewContent === content) bindVisiblePhotos(scroller)
            }
            val more = remaining.hasNext()
            if (pendingScroll != null) scroller?.post {
                if (version == renderVersion && view === scroller && pendingScroll != null) {
                    scroller.scrollTo(0, scrollPosition)
                    if (!more || scroller.scrollY >= scrollPosition) pendingScroll = null
                }
            }
            if (more) content.postOnAnimation { appendRows() }
        }
        appendRows()
    }

    private fun selectMonth(month: YearMonth) {
        selectedMonth = month
        selectedDay = month.atDay(minOf(selectedDay.dayOfMonth, month.lengthOfMonth()))
    }

    private fun chooseDate() {
        datePicker?.dismiss()
        datePicker = DatePickerDialog(requireContext(), { _, year, zeroBasedMonth, day ->
            if (viewContent != null && isAdded) {
                val chosen = LocalDate.of(year, zeroBasedMonth + 1, day)
                if (chosen != selectedDay || mode != MODE_DAY || scope != SCOPE_CALENDAR) {
                    selectedDay = chosen; selectedMonth = YearMonth.from(selectedDay)
                    mode = MODE_DAY; scope = SCOPE_CALENDAR; renderPage()
                }
            }
        }, selectedDay.year, selectedDay.monthValue - 1, selectedDay.dayOfMonth).also { picker ->
            picker.setOnDismissListener { if (datePicker === picker) datePicker = null }
            picker.show()
        }
    }

    private fun showPlans(parent: LinearLayout, title: String, data: TailPlanViewModel.Section,
        explanation: String? = null, incomplete: Boolean = false): Sequence<() -> Unit> {
        val section = block(parent, title)
        if (explanation != null) text(section, explanation, 12, WardrobeUi.muted)
        text(section, "${data.itemCount} 件收藏 · ${data.cards.size} 笔${if (incomplete) "待完善" else "待补"}计划", 13, WardrobeUi.muted)
        if (!incomplete) {
            financialRow(section, "待补尾款", totalAmount(data.total))
            financialRow(section, "这些记录已付定金", amount(data.total.depositCents))
        }
        if (data.cards.isEmpty()) text(section, if (incomplete) "暂时没有需要完善的计划。" else "这里还没有待补计划。", 14, WardrobeUi.muted)
        return data.cards.asSequence().map { card -> { showPlanRow(section, card, incomplete) } }
    }

    private fun showPlanRow(parent: LinearLayout, data: TailPlanViewModel.Card, incomplete: Boolean) {
        val row = data.row
        val card = layoutInflater.inflate(R.layout.item_tail_plan, parent, false)
        WardrobeUi.surface(card, radius = 16)
        val item = row.item
        val name = data.name
        card.findViewById<TextView>(R.id.tail_plan_name).apply {
            text = name
            if (row.groupId != null) maxLines = 2
            contentDescription = name
        }
        card.findViewById<TextView>(R.id.tail_plan_wardrobe).text = data.wardrobe
        card.findViewById<TextView>(R.id.tail_plan_due).text = "预计：${data.date}"
        val badge = card.findViewById<TextView>(R.id.tail_plan_status)
        badge.text = data.status
        WardrobeUi.surface(badge, soft = true, radius = 10); badge.setTextColor(WardrobeUi.accent)
        card.findViewById<TextView>(R.id.tail_plan_deposit).text = data.deposit
        card.findViewById<TextView>(R.id.tail_plan_amount_label).text = if (incomplete) "参考尾款" else "待补尾款"
        card.findViewById<TextView>(R.id.tail_plan_amount).text = data.amount
        val photo = card.findViewById<ImageView>(R.id.tail_plan_photo)
        photo.contentDescription = "$name 的照片"
        photoRows.add(PhotoRow(parent, card, photo, item.photos.firstOrNull()))
        card.setOnClickListener { host.showItem(item.id) }; card.isFocusable = true
        card.findViewById<Button>(R.id.tail_plan_edit).apply {
            text = when { incomplete -> "完善计划"; row.due?.day == null -> "补充日期"; else -> "编辑计划" }
            WardrobeUi.styleButton(this, "text")
            setOnClickListener { host.showEditor(itemId = item.id) }
        }
        parent.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    }

    private fun clearPhotos() {
        boundPhotos.forEach { images.clear(photoRows[it].photo) }
        boundPhotos = IntRange.EMPTY
        photoRows.clear()
    }

    private fun bindVisiblePhotos(scroll: ScrollView) {
        // Rows are appended in display order. Wait until newly added cards have been laid out.
        if (photoRows.isEmpty() || !photoRows.last().card.isLaidOut) return
        val edge = dp(96)
        val top = scroll.scrollY - edge
        val bottom = scroll.scrollY + scroll.height + edge
        var first = 0
        var end = photoRows.size
        while (first < end) {
            val mid = (first + end) ushr 1
            if (photoRows[mid].bottom < top) first = mid + 1 else end = mid
        }
        while (end < photoRows.size && photoRows[end].top <= bottom) end++
        val next = first until end
        boundPhotos.forEach { if (it !in next) images.clear(photoRows[it].photo) }
        next.forEach { index ->
            if (index !in boundPhotos) {
                val row = photoRows[index]
                images.loadThumbnail(row.name, row.photo, edge)
                WardrobeUi.surface(row.photo, soft = true, radius = 12)
                row.photo.clipToOutline = true
                row.photo.scaleType = ImageView.ScaleType.FIT_CENTER
            }
        }
        boundPhotos = next
    }

    private fun amount(cents: BigInteger): String = if (hidden) "••••" else TailPlanCalculator.format(cents)
    private fun totalAmount(total: TailPlanTotal): String {
        val known = if (hidden) "••••" else TailPlanCalculator.format(total.knownCents)
        return if (total.unknownCount > 0) "已知 $known + ${total.unknownCount} 笔金额待确认" else known
    }
    private fun block(parent: LinearLayout, title: String, soft: Boolean = false): LinearLayout {
        val block = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14)); WardrobeUi.surface(this, soft = soft, radius = 20)
        }
        parent.addView(block, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        text(block, title, 17, WardrobeUi.ink, true)
        return block
    }
    private fun text(parent: LinearLayout, value: String, size: Int, color: Int, heading: Boolean = false): TextView =
        TextView(requireContext()).apply {
            WardrobeUi.styleText(this, heading); text = value; textSize = size.toFloat(); setTextColor(color)
            setLineSpacing(dp(2).toFloat(), 1f)
            parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
        }
    private fun financialRow(parent: LinearLayout, label: String, value: String) {
        val line = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val labelView = TextView(requireContext()).apply {
            WardrobeUi.styleText(this); text = label; textSize = 12f; setTextColor(WardrobeUi.muted); setPadding(0, 0, dp(10), 0)
        }
        val amountView = TextView(requireContext()).apply {
            WardrobeUi.styleText(this); text = value; textSize = 15f; setTextColor(WardrobeUi.accent); gravity = Gravity.END
        }
        line.addView(labelView, LinearLayout.LayoutParams(dp(112), -2))
        line.addView(amountView, LinearLayout.LayoutParams(0, -2, 1f))
        parent.addView(line, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5); bottomMargin = dp(8) })
    }
    private fun choice(parent: LinearLayout, label: String, selected: Boolean, fill: Boolean = false,
        icon: Int = 0, action: () -> Unit) {
        val button = Button(requireContext()).apply {
            text = label; isAllCaps = false; WardrobeUi.styleSelection(this)
            isSelected = selected; contentDescription = label + if (selected) "，已选中" else ""
            if (icon != 0) WardrobeUi.buttonIcon(this, icon)
            setOnClickListener { if (!selected) action() }
        }
        val params = if (fill) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(-2, -2)
        if (parent.childCount > 0) params.marginStart = dp(8)
        parent.addView(button, params)
    }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    companion object {
        private const val MODE_MONTH = "month"
        private const val MODE_DAY = "day"
        private const val SCOPE_CALENDAR = "calendar"
        private const val SCOPE_ALL = "all"
        private const val SCOPE_UNDATED = "undated"
        private const val SCOPE_INCOMPLETE = "incomplete"
        private const val KEY_MONTH = "tail_selected_month"
        private const val KEY_DAY = "tail_selected_day"
        private const val KEY_MODE = "tail_mode"
        private const val KEY_SCROLL = "tail_plan_scroll_position"
        private const val KEY_SCOPE = "tail_scope"
    }
}
