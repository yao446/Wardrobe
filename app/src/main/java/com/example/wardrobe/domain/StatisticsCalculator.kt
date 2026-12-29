package com.example.wardrobe.domain

import com.example.wardrobe.model.PaymentEntry
import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.WardrobeState
import java.math.BigInteger

data class StatisticsAmount(val knownCents: BigInteger, val unknownCount: Int)
data class StatisticsRanking(val key: String, val label: String, val count: Int, val amount: StatisticsAmount)
data class StatisticsSummary(
    val itemCount: Int,
    val total: StatisticsAmount,
    val ownedCount: Int,
    val owned: StatisticsAmount,
    val pendingCount: Int,
    val pending: StatisticsAmount,
    val pendingDue: PlanDate?,
    val types: List<StatisticsRanking>,
    val wardrobes: List<StatisticsRanking>,
    val top: List<WardrobeItem>
)

object StatisticsCalculator {
    fun build(state: WardrobeState): StatisticsSummary {
        val items = state.items.distinctBy { it.id }.filterNot { PurchaseGroups.effectiveStatus(it) in setOf("已取消", "取消") }
        val prices = items.associate { it.id to PaymentCalculator.goodsPrice(it) }
        val amounts = items.associate { it.id to contribution(it, prices[it.id]) }
        val owned = items.filter { PurchaseGroups.effectiveStatus(it) == "已拥有" }
        val pendingAmounts = mutableListOf<Long?>()
        val dueDates = mutableListOf<PlanDate>()
        items.flatMap { item ->
            if (item.purchaseGroups.isEmpty()) listOf(item)
            else item.purchaseGroups.map { PurchaseGroups.asItem(item, it) }
        }.filter { it.status == "待补尾款" }.forEach { item ->
            val tails = item.payments.distinctBy { it.id }.filter { it.type == "尾款" }
            if (tails.isEmpty()) pendingAmounts.add(null)
            tails.forEach { payment ->
                pendingAmounts.add(payment.amountCents)
                TailPlanCalculator.parseDate(payment.dueDate)?.let(dueDates::add)
            }
        }
        val wardrobeNames = state.wardrobes.associate { it.id to it.name }
        fun rankings(key: (WardrobeItem) -> String, label: (String) -> String): List<StatisticsRanking> =
            items.groupBy(key).map { (group, rows) ->
                StatisticsRanking(group, label(group), rows.size, sum(rows.map { amounts.getValue(it.id) }))
            }.sortedByDescending { it.amount.knownCents }
        return StatisticsSummary(
            itemCount = items.size,
            total = sum(items.map { amounts.getValue(it.id) }),
            ownedCount = owned.size,
            owned = fromValues(owned.map { prices[it.id] }),
            pendingCount = pendingAmounts.size,
            pending = fromValues(pendingAmounts),
            pendingDue = dueDates.minWithOrNull(dateOrder),
            types = rankings({ it.category }) { it.ifBlank { "未分类" } },
            wardrobes = rankings({ it.wardrobeId }) { wardrobeNames[it]?.ifBlank { "未命名衣柜" } ?: "衣柜不存在" },
            top = items.filter { prices[it.id] != null }.sortedByDescending { prices[it.id] }.take(5)
        )
    }

    private fun contribution(item: WardrobeItem, goodsCents: Long?): StatisticsAmount {
        if (item.purchaseGroups.isNotEmpty()) {
            val amount = sum(item.purchaseGroups.map {
                val group = PurchaseGroups.asItem(item, it)
                contribution(group, PaymentCalculator.goodsPrice(group))
            })
            return amount.copy(unknownCount = if (amount.unknownCount > 0) 1 else 0)
        }
        return when (item.status) {
            "待入定" -> stage(item.payments, "意向金", missingUnknown = false)
            "待补尾款" -> stage(item.payments, "定金", missingUnknown = true)
            else -> fromValues(listOf(goodsCents))
        }
    }

    private fun stage(payments: List<PaymentEntry>, type: String, missingUnknown: Boolean): StatisticsAmount {
        val rows = payments.distinctBy { it.id }.filter { it.type == type }
        if (rows.isEmpty()) return StatisticsAmount(BigInteger.ZERO, if (missingUnknown) 1 else 0)
        val amount = fromValues(rows.map { it.amountCents })
        // Spending uncertainty counts collections, while pending uncertainty counts payment rows.
        return amount.copy(unknownCount = if (amount.unknownCount > 0) 1 else 0)
    }

    private fun fromValues(values: List<Long?>): StatisticsAmount = StatisticsAmount(
        values.fold(BigInteger.ZERO) { total, value -> if (value == null) total else total.add(BigInteger.valueOf(value)) },
        values.count { it == null }
    )

    private fun sum(values: List<StatisticsAmount>): StatisticsAmount = StatisticsAmount(
        values.fold(BigInteger.ZERO) { total, value -> total.add(value.knownCents) },
        values.sumOf { it.unknownCount }
    )

    private val dateOrder = compareBy<PlanDate> { it.month }
        .thenBy { it.day == null }.thenBy { it.day }
        .thenBy { it.time == null }.thenBy { it.time }
}
