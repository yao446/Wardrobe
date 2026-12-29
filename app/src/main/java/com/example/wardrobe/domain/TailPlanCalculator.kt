package com.example.wardrobe.domain

import com.example.wardrobe.model.PaymentEntry
import com.example.wardrobe.model.WardrobeItem
import java.math.BigDecimal
import java.math.BigInteger
import java.time.DateTimeException
import java.time.LocalDate
import java.time.YearMonth
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

data class PlanDate(val month: YearMonth, val day: LocalDate?, val time: LocalTime? = null)
data class TailPlanRow(
    val item: WardrobeItem,
    val payment: PaymentEntry?,
    val amountCents: Long?,
    val due: PlanDate?,
    val depositCents: Long,
    val groupId: String? = null,
    val groupName: String = ""
)
data class TailPlanData(val plans: List<TailPlanRow>, val incomplete: List<TailPlanRow>)
data class TailPlanTotal(
    val knownCents: BigInteger,
    val unknownCount: Int,
    val count: Int,
    val depositCents: BigInteger
)

object TailPlanCalculator {
    private val monthPattern = Regex("[0-9]{4}-[0-9]{2}")
    private val dayPattern = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

    private val timePattern = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}[ T][0-9]{2}:[0-9]{2}")
    private val minuteFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(ResolverStyle.STRICT)

    fun parseDate(raw: String): PlanDate? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        return try {
            val result = when {
                monthPattern.matches(value) -> PlanDate(YearMonth.parse(value), null)
                dayPattern.matches(value) -> {
                    val day = LocalDate.parse(value)
                    PlanDate(YearMonth.from(day), day)
                }
                timePattern.matches(value) -> {
                    val moment = LocalDateTime.parse(value.replace('T', ' '), minuteFormat)
                    PlanDate(YearMonth.from(moment), moment.toLocalDate(), moment.toLocalTime())
                }
                else -> null
            }
            result?.takeIf { it.month.year in 1..9999 }
        } catch (_: DateTimeException) { null }
    }

    fun validDate(raw: String): Boolean = raw.isBlank() || parseDate(raw) != null

    fun build(items: List<WardrobeItem>): TailPlanData {
        val plans = mutableListOf<TailPlanRow>()
        val incomplete = mutableListOf<TailPlanRow>()
        items.distinctBy { it.id }.forEach { parent ->
            val sources = if (parent.purchaseGroups.isEmpty()) listOf(Triple(null, "", parent))
                else parent.purchaseGroups.mapIndexed { index, group ->
                    Triple(group.id, group.name.ifBlank { "第${index + 1}笔购买" }, PurchaseGroups.asItem(parent, group))
                }
            sources.forEach source@ { (groupId, groupName, item) ->
                if (item.status == "已取消" || item.status == "取消" || PaymentCalculator.isSettled(item)) return@source
                val payments = item.payments.distinctBy { it.id }
                val paidDeposits = payments.filter { it.type == "定金" && PaymentCalculator.isPaid(item, it) }
                val depositCents = BigDecimal(knownSum(paidDeposits)).longValueExact()
                val tails = payments.filter { it.type == "尾款" }
                tails.filterNot { PaymentCalculator.isPaid(item, it) }.forEach { payment ->
                    plans.add(TailPlanRow(parent, payment, payment.amountCents, parseDate(payment.dueDate), depositCents, groupId, groupName))
                }
                // A recorded paid tail must not create another inferred tail.
                if (tails.isEmpty() && paidDeposits.isNotEmpty()) {
                    val paidGoods = payments.filter { payment ->
                        PaymentCalculator.isPaid(item, payment) && (payment.type == "全款" || payment.type == "定金" ||
                            payment.type == "尾款" || (payment.type == "意向金" && payment.creditToGoods))
                    }
                    val goodsCents = PaymentCalculator.goodsPrice(item)
                    val remainingCents = if (goodsCents == null || paidGoods.any { it.amountCents == null }) null else {
                        // Shipping, extra fees and refunds do not change goods paid.
                        BigDecimal(BigInteger.valueOf(goodsCents).subtract(knownSum(paidGoods)).max(BigInteger.ZERO)).longValueExact()
                    }
                    if (remainingCents == null || remainingCents > 0L) {
                        incomplete.add(TailPlanRow(parent, null, remainingCents, null, depositCents, groupId, groupName))
                    }
                }
            }
        }
        return TailPlanData(plans.sortedWith(dateOrder), incomplete.sortedWith(dateOrder))
    }

    fun forMonth(rows: List<TailPlanRow>, month: YearMonth): List<TailPlanRow> =
        rows.filter { it.due?.month == month }
    fun forDay(rows: List<TailPlanRow>, day: LocalDate): List<TailPlanRow> =
        rows.filter { it.due?.day == day }

    fun total(rows: List<TailPlanRow>): TailPlanTotal {
        val uniqueRows = rows.distinctBy { Triple(it.item.id, it.groupId, it.payment?.id) }
        val knownCents = uniqueRows.fold(BigInteger.ZERO) { total, row ->
            row.amountCents?.let { total.add(BigInteger.valueOf(it)) } ?: total
        }
        val depositCents = uniqueRows.distinctBy { it.item.id to it.groupId }.fold(BigInteger.ZERO) { total, row ->
            total.add(BigInteger.valueOf(row.depositCents))
        }
        return TailPlanTotal(knownCents, uniqueRows.count { it.amountCents == null }, uniqueRows.size, depositCents)
    }

    fun format(cents: BigInteger): String = "¥" + BigDecimal(cents, 2).toPlainString()
    private fun knownSum(payments: List<PaymentEntry>): BigInteger =
        payments.fold(BigInteger.ZERO) { total, payment ->
            payment.amountCents?.let { total.add(BigInteger.valueOf(it)) } ?: total
        }

    private val dateOrder = Comparator<TailPlanRow> { left, right ->
        val leftDue = left.due
        val rightDue = right.due
        when {
            leftDue == null && rightDue == null -> 0
            leftDue == null -> 1
            rightDue == null -> -1
            else -> {
                val monthOrder = leftDue.month.compareTo(rightDue.month)
                if (monthOrder != 0) monthOrder else {
                    val dayOrder = compareDays(leftDue.day, rightDue.day)
                    if (dayOrder != 0) dayOrder else when {
                        leftDue.time == null && rightDue.time == null -> 0
                        leftDue.time == null -> 1
                        rightDue.time == null -> -1
                        else -> leftDue.time.compareTo(rightDue.time)
                    }
                }
            }
        }
    }
    private fun compareDays(left: LocalDate?, right: LocalDate?): Int = when {
        left == null && right == null -> 0
        left == null -> 1
        right == null -> -1
        else -> left.compareTo(right)
    }
}
