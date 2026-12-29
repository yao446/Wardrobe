package com.example.wardrobe

import com.example.wardrobe.domain.StatisticsAmount
import com.example.wardrobe.domain.StatisticsCalculator
import com.example.wardrobe.model.ItemPart
import com.example.wardrobe.model.PaymentEntry
import com.example.wardrobe.model.PurchaseGroup
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.WardrobeState
import org.junit.Assert.*
import org.junit.Test
import java.math.BigInteger
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

class StatisticsCalculatorTest {

    private fun groupedStatistics(): WardrobeItem {
        val parts = listOf(ItemPart(name = "主套"), ItemPart(name = "大袖衫"))
        return item("分开买", "已拥有", 999999).copy(parts = parts,
            purchaseGroups = listOf(
                PurchaseGroup(id = "staged", partIds = listOf(parts[0].id), status = "待补尾款",
                    priceCents = 60000, shippingMode = "金额", shippingCents = 1000,
                    payments = listOf(payment("意向金", 2000), payment("定金", 10000), payment("尾款", 48000, "2026-12"))),
                PurchaseGroup(id = "full", partIds = listOf(parts[1].id), status = "已拥有",
                    priceCents = 15000, shippingMode = "金额", shippingCents = 2000,
                    payments = listOf(payment("全款", 15000)))))
    }

    @Test fun groupedSpendingIsSummedButCollectionAndRankingsCountOnce() {
        val item = groupedStatistics()
        val summary = build(item, item)
        assertAmount(25000, 0, summary.total)
        assertEquals(1, summary.itemCount)
        assertEquals(0, summary.ownedCount)
        assertEquals(1, summary.pendingCount)
        assertAmount(48000, 0, summary.pending)
        assertEquals(YearMonth.of(2026, 12), summary.pendingDue!!.month)
        assertEquals(1, summary.types.single().count)
        assertEquals(1, summary.wardrobes.single().count)
        assertEquals(listOf(item.id), summary.top.map { it.id })
        val allOwned = item.copy(purchaseGroups = item.purchaseGroups.map { it.copy(status = "已拥有") })
        val owned = build(allOwned)
        assertEquals(1, owned.ownedCount)
        assertAmount(75000, 0, owned.owned)
        assertAmount(75000, 0, owned.total)
        assertEquals(0, owned.pendingCount)
    }

    @Test fun groupedStagesRemainIndependentAndUnknownSpendingCountsOneCollection() {
        val item = groupedStatistics()
        val intent = item.copy(purchaseGroups = item.purchaseGroups.mapIndexed { index, group ->
            if (index == 0) group.copy(status = "待入定") else group
        })
        assertAmount(17000, 0, build(intent).total)
        val unknown = item.copy(purchaseGroups = item.purchaseGroups.map { group ->
            group.copy(status = "待补尾款", payments = listOf(payment("定金", null), payment("尾款", null)))
        })
        assertAmount(0, 1, build(unknown).total)
        assertEquals(2, build(unknown).pendingCount)
        assertAmount(0, 2, build(unknown).pending)
    }

    private fun item(name: String, status: String = "已拥有", price: Long? = 60000L) =
        WardrobeItem(name = name, status = status, priceCents = price, wardrobeId = "closet", shippingMode = "包邮")
    private fun payment(type: String, amount: Long?, due: String = "") =
        PaymentEntry(type = type, amountCents = amount, dueDate = due)
    private fun build(vararg items: WardrobeItem) = StatisticsCalculator.build(WardrobeState(items = items.toList()))
    private fun assertAmount(known: Long, unknown: Int, actual: StatisticsAmount) {
        assertEquals(BigInteger.valueOf(known), actual.knownCents)
        assertEquals(unknown, actual.unknownCount)
    }

    @Test fun emptyDataHasNoInventedAmountsPlansOrRankings() {
        val summary = StatisticsCalculator.build(WardrobeState())
        assertEquals(0, summary.itemCount); assertEquals(0, summary.ownedCount); assertEquals(0, summary.pendingCount)
        assertAmount(0, 0, summary.total); assertAmount(0, 0, summary.owned); assertAmount(0, 0, summary.pending)
        assertNull(summary.pendingDue)
        assertTrue(summary.types.isEmpty()); assertTrue(summary.wardrobes.isEmpty()); assertTrue(summary.top.isEmpty())
    }

    @Test fun statusContributionDoesNotAddIntentToDepositOrUseStoredPaidFlags() {
        val payments = listOf(payment("意向金", 2000L), payment("定金", 10000L), payment("尾款", 48000L))
        val expected = mapOf("待入定" to 2000L, "待补尾款" to 10000L,
            "待发货" to 60000L, "待收货" to 60000L, "已拥有" to 60000L, "旧记录" to 60000L)
        expected.forEach { (status, amount) ->
            val value = item(status, status).copy(payments = payments)
            assertAmount(amount, 0, build(value).total)
            assertAmount(amount, 0, build(value.copy(payments = payments.map { it.copy(paid = true) })).total)
            assertEquals(if (status == "已拥有") 1 else 0, build(value).ownedCount)
        }
    }

    @Test fun shippingFeesRefundsAndActualDatesDoNotChangeSpending() {
        listOf("待入定", "待补尾款", "已拥有").forEach { status ->
            val value = item(status, status).copy(payments = listOf(payment("意向金", 2000L), payment("定金", 10000L)))
            val extra = value.copy(shippingMode = "金额", shippingCents = 1234L, payments = value.payments +
                listOf(payment("邮费", 1234L), payment("其他费用", 800L).copy(label = "改衣费"),
                    payment("退款", 50000L).copy(paid = true, date = "2026-11-01 08:30")))
            assertEquals(build(value).total, build(extra).total)
        }
    }

    @Test fun splitPriceUsesComponentsAndStillCountsASetOnce() {
        val value = item("分价套装", price = 999999L).copy(isSet = true, splitSizing = true, pricingMode = "按部件计价",
            parts = listOf(ItemPart(name = "上衣", sizeOverride = "M", priceCents = 10000L),
                ItemPart(name = "裙子", sizeOverride = "L", priceCents = 20000L)))
        val summary = build(value)
        assertEquals(1, summary.itemCount); assertEquals(1, summary.ownedCount)
        assertAmount(30000L, 0, summary.total); assertAmount(30000L, 0, summary.owned)
        assertEquals(listOf(value), summary.top)
        val incomplete = value.copy(parts = value.parts + ItemPart(name = "未定价"))
        assertAmount(0, 1, build(incomplete).total)
        assertTrue(build(incomplete).top.isEmpty())
    }

    @Test fun cancelledItemsDraftsAndDuplicateIdsDoNotCount() {
        val active = item("保留", price = 1234L)
        val summary = StatisticsCalculator.build(WardrobeState(
            items = listOf(active, active.copy(name = "重复", priceCents = 99999L),
                item("已取消", "已取消"), item("旧取消", "取消")),
            drafts = listOf(item("草稿", price = 999999L))))
        assertEquals(1, summary.itemCount); assertEquals(1, summary.ownedCount)
        assertAmount(1234L, 0, summary.total)
        assertEquals(listOf(active), summary.top)
        assertEquals(1, summary.types.single().count)
    }

    @Test fun missingAndUnknownStagesRemainDifferentFromZero() {
        val noIntent = item("未录意向", "待入定")
        val unknownIntent = noIntent.copy(id = "unknown-intent", payments = listOf(payment("意向金", null)))
        val zeroIntent = noIntent.copy(id = "zero-intent", payments = listOf(payment("意向金", 0L)))
        val noDeposit = item("缺定金", "待补尾款")
        val unknownDeposit = noDeposit.copy(id = "unknown-deposit", payments = listOf(payment("定金", null)))
        val zeroDeposit = noDeposit.copy(id = "zero-deposit", payments = listOf(payment("定金", 0L)))
        assertAmount(0, 0, build(noIntent).total)
        assertAmount(0, 1, build(unknownIntent).total)
        assertAmount(0, 0, build(zeroIntent).total)
        assertAmount(0, 1, build(noDeposit).total)
        assertAmount(0, 1, build(unknownDeposit).total)
        assertAmount(0, 0, build(zeroDeposit).total)
        assertAmount(0, 1, build(item("未知货价", price = null)).total)
        assertAmount(0, 0, build(item("零元", price = 0L)).total)
    }

    @Test fun rankingsUseSameStatusAmountsAndStableDescendingOrder() {
        val first = item("汉服", "待入定", 90000L).copy(category = "汉服", payments = listOf(payment("意向金", 1000L)))
        val second = item("Lolita", "待补尾款", 99000L).copy(category = "Lolita", payments = listOf(payment("定金", 2000L)))
        val third = item("小物", price = 2000L).copy(category = "小物")
        val fourth = item("另一件汉服", price = 500L).copy(category = "汉服")
        val summary = build(first, second, third, fourth)
        assertEquals(listOf("Lolita", "小物", "汉服"), summary.types.map { it.key })
        assertEquals(listOf(1, 1, 2), summary.types.map { it.count })
        assertAmount(5500L, 0, summary.total)
        assertEquals(summary.total.knownCents, summary.types.fold(BigInteger.ZERO) { total, row -> total.add(row.amount.knownCents) })
        assertAmount(1500L, 0, summary.types.last().amount)
        assertEquals(summary.total, summary.wardrobes.single().amount)
    }

    @Test fun identicallyNamedWardrobesKeepSeparateIdsAndEmptyWardrobesDoNotRank() {
        val first = item("一", price = 2000L).copy(wardrobeId = "one")
        val second = item("二", price = 1000L).copy(wardrobeId = "two")
        val summary = StatisticsCalculator.build(WardrobeState(items = listOf(first, second),
            wardrobes = listOf(Wardrobe(id = "one", name = "同名"), Wardrobe(id = "two", name = "同名"),
                Wardrobe(id = "empty", name = "空衣柜"))))
        assertEquals(listOf("one", "two"), summary.wardrobes.map { it.key })
        assertEquals(listOf("同名", "同名"), summary.wardrobes.map { it.label })
        assertEquals(listOf(1, 1), summary.wardrobes.map { it.count })
    }

    @Test fun totalsAndPendingAmountsBeyondLongRangeRemainExact() {
        val owned = listOf(item("大额一", price = Long.MAX_VALUE), item("大额二", price = Long.MAX_VALUE))
        val expected = BigInteger.valueOf(Long.MAX_VALUE).multiply(BigInteger.valueOf(2))
        val summary = build(*owned.toTypedArray())
        assertEquals(expected, summary.total.knownCents); assertEquals(expected, summary.owned.knownCents)
        assertEquals(expected, summary.types.single().amount.knownCents)
        assertEquals(expected, summary.wardrobes.single().amount.knownCents)
        val pending = owned.map { it.copy(status = "待补尾款",
            payments = listOf(payment("定金", 0L), payment("尾款", Long.MAX_VALUE))) }
        assertEquals(expected, build(*pending.toTypedArray()).pending.knownCents)
    }

    @Test fun pendingUsesOnlyWaitingBalanceRecordsAndExplicitTailAmounts() {
        val explicit = item("明确尾款", "待补尾款").copy(payments = listOf(payment("定金", 10000L),
            payment("尾款", 12345L, "2026-12").copy(paid = true)))
        val initial = explicit.copy(id = "initial", status = "待入定")
        val settled = explicit.copy(id = "settled", status = "待发货")
        val cancelled = explicit.copy(id = "cancelled", status = "取消")
        val missing = item("缺尾款", "待补尾款").copy(payments = listOf(payment("定金", 10000L)))
        val unknown = item("未知尾款", "待补尾款").copy(payments = listOf(payment("定金", 10000L), payment("尾款", null)))
        val zero = item("零尾款", "待补尾款").copy(payments = listOf(payment("定金", 10000L), payment("尾款", 0L)))
        val summary = build(explicit, initial, settled, cancelled, missing, unknown, zero)
        assertEquals(4, summary.pendingCount)
        assertAmount(12345L, 2, summary.pending)
        assertEquals(YearMonth.of(2026, 12), summary.pendingDue!!.month)
        assertNull(summary.pendingDue.day)
    }

    @Test fun pendingCountsDistinctTailRowsAndDoesNotUseActualPaymentDates() {
        val first = payment("尾款", 100L).copy(date = "2020-01-01")
        val second = payment("尾款", 200L)
        val value = item("多笔旧尾款", "待补尾款").copy(payments = listOf(first, first, second))
        val summary = build(value)
        assertEquals(2, summary.pendingCount); assertAmount(300L, 0, summary.pending)
        assertNull(summary.pendingDue)
    }

    @Test fun earliestPendingDateKeepsPrecisionAndDoesNotDiscardOverdue() {
        fun tail(name: String, date: String) = item(name, "待补尾款").copy(payments = listOf(payment("尾款", 100L, date)))
        val month = tail("仅月份", "2026-11")
        val day = tail("仅日期", "2026-11-21")
        val late = tail("下午", "2026-11-21 15:30")
        val early = tail("上午", "2026-11-21 09:05")
        val invalid = tail("无效日期", "2026-02-29 08:00")
        val overdue = tail("逾期", "2020-05")
        val precise = build(month, day, late, early, invalid).pendingDue!!
        assertEquals(LocalDate.of(2026, 11, 21), precise.day); assertEquals(LocalTime.of(9, 5), precise.time)
        val dayOnly = build(month, day).pendingDue!!
        assertEquals(LocalDate.of(2026, 11, 21), dayOnly.day); assertNull(dayOnly.time)
        val monthOnly = build(month, invalid).pendingDue!!
        assertEquals(YearMonth.of(2026, 11), monthOnly.month); assertNull(monthOnly.day); assertNull(monthOnly.time)
        assertEquals(YearMonth.of(2020, 5), build(month, early, overdue).pendingDue!!.month)
    }

    @Test fun topFiveUsesKnownGoodsPricesRatherThanStatusContributions() {
        val highest = item("高货价低定金", "待补尾款", 9000L).copy(payments = listOf(payment("定金", 1L)))
        val items = listOf(item("未知", price = null), item("零", price = 0L), item("四", price = 400L),
            item("三", price = 300L), item("二先", price = 200L), item("二后", price = 200L),
            item("一", price = 100L), highest)
        assertEquals(listOf("高货价低定金", "四", "三", "二先", "二后"), build(*items.toTypedArray()).top.map { it.name })
        assertEquals(listOf("零"), build(item("未知", price = null), item("零", price = 0L)).top.map { it.name })
    }
}
