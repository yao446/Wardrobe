package com.example.wardrobe.viewmodel

import android.app.Application
import androidx.lifecycle.LiveData
import androidx.lifecycle.MediatorLiveData
import com.example.wardrobe.data.DataViewModel
import com.example.wardrobe.data.LatestTask
import com.example.wardrobe.domain.TailPlanCalculator
import com.example.wardrobe.domain.TailPlanRow
import com.example.wardrobe.domain.TailPlanTotal
import com.example.wardrobe.model.WardrobeState
import java.math.BigInteger
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

class TailPlanViewModel(application: Application) : DataViewModel(application) {
    data class Card(val row: TailPlanRow, val name: String, val wardrobe: String, val date: String,
        val status: String, val deposit: String, val amount: String)
    data class Section(val cards: List<Card>, val itemCount: Int, val total: TailPlanTotal)
    data class Page(val source: WardrobeState, val all: Section, val undated: Section, val incomplete: Section,
        val months: Map<YearMonth, Section>, val days: Map<LocalDate, Section>,
        val monthOnly: Map<YearMonth, Section>, val empty: Section)

    private val task = LatestTask<Page>()
    private val mutablePage = MediatorLiveData<Page>()
    val page: LiveData<Page> = mutablePage
    private val monthFormat = DateTimeFormatter.ofPattern("uuuu年M月", Locale.CHINA)
    private val dayFormat = DateTimeFormatter.ofPattern("uuuu年M月d日", Locale.CHINA)
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
    private var requestedDate: LocalDate? = null

    init {
        mutablePage.addSource(updates) { load(it, LocalDate.now()) }
    }

    fun checkDate() {
        val today = LocalDate.now()
        if (requestedDate != today) updates.value?.let { load(it, today) }
    }

    private fun load(snapshot: WardrobeState, today: LocalDate) {
        requestedDate = today
        task.submit({ build(snapshot, today) }) { if (updates.value === snapshot) mutablePage.value = it }
    }

    private fun build(snapshot: WardrobeState, today: LocalDate): Page {
        val data = TailPlanCalculator.build(snapshot.items)
        val names = snapshot.wardrobes.associate { it.id to it.name }
        val order = compareBy<TailPlanRow> {
            it.due?.day?.toEpochDay() ?: it.due?.month?.atEndOfMonth()?.toEpochDay() ?: Long.MAX_VALUE
        }.thenBy { if (it.due?.day == null) 1 else 0 }.thenBy { it.due?.time ?: LocalTime.MAX }
            .thenBy { it.item.createdAt }.thenBy { it.item.name }

        fun amount(value: Long?) = if (snapshot.hideAmounts) "••••"
            else value?.let { TailPlanCalculator.format(BigInteger.valueOf(it)) } ?: "待确认"
        fun cards(rows: List<TailPlanRow>, incomplete: Boolean) = rows.sortedWith(order).map { row ->
            val item = row.item
            val group = row.groupName.ifBlank {
                val index = item.purchaseGroups.indexOfFirst { it.id == row.groupId }
                if (index >= 0) "第 ${index + 1} 笔" else "购买分组"
            }
            val name = item.name.ifBlank { "未命名收藏" } + if (row.groupId == null) "" else " · " + group
            val due = row.due
            val status = when {
                incomplete -> "待完善"
                due?.day != null && due.day.isBefore(today) -> "已逾期 · 待付"
                due != null && due.day == null && due.month.isBefore(YearMonth.from(today)) -> "预计月份已过 · 待付"
                else -> "待付"
            }
            Card(row, name, names[item.wardrobeId] ?: "衣柜不存在", dateLabel(row), status,
                amount(row.depositCents), amount(row.amountCents))
        }

        // Build the calendar once per snapshot. Changing the selected month/day only looks up a section.
        val all = cards(data.plans, false)
        fun <K : Any> grouped(key: (Card) -> K?): Map<K, Section> =
            all.groupBy(key).entries.mapNotNull { (keyValue, rows) -> keyValue?.let { it to section(rows) } }.toMap()
        return Page(snapshot, section(all), section(all.filter { it.row.due == null }),
            section(cards(data.incomplete, true)), grouped { it.row.due?.month }, grouped { it.row.due?.day },
            grouped { it.row.due?.takeIf { due -> due.day == null }?.month }, section(emptyList()))
    }

    private fun section(cards: List<Card>): Section {
        val rows = cards.map { it.row }
        return Section(cards, rows.map { it.item.id }.toSet().size, TailPlanCalculator.total(rows))
    }

    private fun dateLabel(row: TailPlanRow): String {
        val due = row.due ?: return if (row.payment?.dueDate?.isNotBlank() == true) "日期待完善" else "日期待定"
        return due.day?.let { day ->
            day.format(dayFormat) + (due.time?.let { " " + it.format(timeFormat) } ?: "")
        } ?: "${due.month.format(monthFormat)}（日期未定）"
    }

    override fun onCleared() { task.cancel(); super.onCleared() }
}
