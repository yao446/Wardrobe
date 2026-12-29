package com.example.wardrobe

import com.example.wardrobe.domain.TailPlanCalculator
import com.example.wardrobe.model.ItemPart
import com.example.wardrobe.model.PaymentEntry
import com.example.wardrobe.model.PurchaseGroup
import com.example.wardrobe.model.WardrobeItem
import org.junit.Assert.*
import org.junit.Test
import java.math.BigInteger
import java.time.LocalTime
import java.time.LocalDate
import java.time.YearMonth

class TailPlanCalculatorTest {

    private fun groupedPlans(explicit: Boolean): WardrobeItem {
        val parts = listOf(ItemPart(name = "上衣"), ItemPart(name = "上衣"), ItemPart(name = "大袖衫"))
        return WardrobeItem(id = "parent", name = "一套", status = "已拥有", parts = parts,
            purchaseGroups = listOf(
                PurchaseGroup(id = "first", name = "第一笔", partIds = listOf(parts[0].id), status = "待补尾款",
                    priceCents = 10000, payments = listOf(PaymentEntry(type = "定金", amountCents = 1000)) +
                        if (explicit) listOf(PaymentEntry(type = "尾款", amountCents = 9000, dueDate = "2026-11")) else emptyList()),
                PurchaseGroup(id = "second", name = "第二笔", partIds = listOf(parts[1].id), status = "待补尾款",
                    priceCents = 20000, payments = listOf(PaymentEntry(type = "定金", amountCents = 2000)) +
                        if (explicit) listOf(PaymentEntry(type = "尾款", amountCents = 18000, dueDate = "2026-12-01")) else emptyList()),
                PurchaseGroup(id = "full", name = "单买", partIds = listOf(parts[2].id), status = "已拥有",
                    priceCents = 5000, payments = listOf(PaymentEntry(type = "全款", amountCents = 5000)))))
    }

    @Test fun multipleGroupPlansRetainParentIdentityAndSeparateDeposits() {
        val item = groupedPlans(true)
        val data = TailPlanCalculator.build(listOf(item, item))
        assertEquals(listOf("first", "second"), data.plans.map { it.groupId })
        assertEquals(listOf("第一笔", "第二笔"), data.plans.map { it.groupName })
        assertTrue(data.plans.all { it.item.id == item.id })
        assertEquals(listOf(1000L, 2000L), data.plans.map { it.depositCents })
        assertEquals(listOf(9000L, 18000L), data.plans.map { it.amountCents })
        val total = TailPlanCalculator.total(data.plans + data.plans)
        assertEquals(2, total.count)
        assertEquals(BigInteger.valueOf(27000), total.knownCents)
        assertEquals(BigInteger.valueOf(3000), total.depositCents)
        assertEquals(listOf("first"), TailPlanCalculator.forMonth(data.plans, YearMonth.of(2026, 11)).map { it.groupId })
    }

    @Test fun missingTailRowsInDifferentGroupsAreNotMergedOrOffsetByFullPurchase() {
        val data = TailPlanCalculator.build(listOf(groupedPlans(false)))
        assertTrue(data.plans.isEmpty())
        assertEquals(2, data.incomplete.size)
        assertTrue(data.incomplete.all { it.payment == null })
        assertEquals(listOf(9000L, 18000L), data.incomplete.map { it.amountCents })
        val total = TailPlanCalculator.total(data.incomplete + data.incomplete)
        assertEquals(2, total.count)
        assertEquals(BigInteger.valueOf(27000), total.knownCents)
        assertEquals(BigInteger.valueOf(3000), total.depositCents)
    }

    @Test fun settlingOneGroupRemovesOnlyItsPlanAndUnknownTailRemainsUnknown() {
        val item = groupedPlans(true)
        val changed = item.copy(purchaseGroups = item.purchaseGroups.mapIndexed { index, group ->
            when (index) {
                0 -> group.copy(status = "待发货")
                1 -> group.copy(payments = group.payments.map { if (it.type == "尾款") it.copy(amountCents = null) else it })
                else -> group
            }
        })
        val rows = TailPlanCalculator.build(listOf(changed)).plans
        assertEquals("second", rows.single().groupId)
        assertNull(rows.single().amountCents)
        assertEquals(1, TailPlanCalculator.total(rows).unknownCount)
        assertEquals(BigInteger.valueOf(2000), TailPlanCalculator.total(rows).depositCents)
    }

    // Existing cases exercise legacy paid flags; ownership rules have separate explicit cases below.
    @Test fun parsesMonthAndDayWithoutInventingDates() {
        val month = TailPlanCalculator.parseDate("2026-11")!!
        assertEquals(YearMonth.of(2026, 11), month.month); assertNull(month.day)
        val day = TailPlanCalculator.parseDate(" 2026-11-21 ")!!
        assertEquals(LocalDate.of(2026, 11, 21), day.day)
        assertEquals(month.month, day.month)
    }
    @Test fun blankAllowedButImpossibleAndNonstandardDatesRejected() {
        assertTrue(TailPlanCalculator.validDate("  "))
        assertNull(TailPlanCalculator.parseDate(""))
        listOf("2026-13", "2026-00", "2026-02-29", "2026-04-31", "2026-1-2", "明天", "0000-01").forEach {
            assertFalse(TailPlanCalculator.validDate(it)); assertNull(TailPlanCalculator.parseDate(it))
        }
        assertTrue(TailPlanCalculator.validDate("2024-02-29"))
    }
    @Test fun chronologicalOrderKeepsMonthOnlyAfterExactDatesAndUnknownLast() {
        val rows = listOf(tail("未知"), tail("十一月", "2026-11"), tail("月末", "2026-11-30"),
            tail("逾期", "2020-01-10"), tail("月初", "2026-11-02"), tail("十月", "2026-10"), tail("十二月", "2026-12-01"))
        assertEquals(listOf("逾期", "十月", "月初", "月末", "十一月", "十二月", "未知"),
            TailPlanCalculator.build(rows).plans.map { it.item.name })
    }
    @Test fun monthIncludesExactAndMonthOnlyExcludesUnknown() {
        val rows = TailPlanCalculator.build(listOf(tail("日期", "2026-11-02"), tail("月份", "2026-11"),
            tail("其他", "2026-12-02"), tail("未知"))).plans
        assertEquals(listOf("日期", "月份"), TailPlanCalculator.forMonth(rows, YearMonth.of(2026, 11)).map { it.item.name })
    }
    @Test fun dayDoesNotIncludeMonthOnly() {
        val rows = TailPlanCalculator.build(listOf(tail("一日", "2026-11-01"), tail("二日", "2026-11-02"),
            tail("仅月份", "2026-11"), tail("未知"))).plans
        assertEquals(listOf("一日"), TailPlanCalculator.forDay(rows, LocalDate.of(2026, 11, 1)).map { it.item.name })
    }
    @Test fun actualDateIsNeverUsedAsPlannedDate() {
        val item = tail("无预计日期").let { it.copy(payments = it.payments.map { p -> p.copy(date = "2026-11-20", dueDate = "") }) }
        assertNull(TailPlanCalculator.build(listOf(item)).plans.single().due)
    }
    @Test fun plansIncludeOnlyUnpaidTailsOfNonCancelledItems() {
        val fee = WardrobeItem(status = "旧记录", name = "费用", payments = listOf(PaymentEntry(type = "邮费", amountCents = 1000),
            PaymentEntry(type = "其他费用", amountCents = 500)))
        val data = TailPlanCalculator.build(listOf(tail("已付", paid = true), tail("已取消", status = "已取消"),
            tail("旧取消", status = "取消"), fee, tail("待补")))
        assertEquals(listOf("待补"), data.plans.map { it.item.name }); assertTrue(data.incomplete.isEmpty())
    }
    @Test fun explicitTailUsesItsOwnAmountNotWholeOrderBalance() {
        val item = WardrobeItem(status = "旧记录", name = "明确尾款", priceCents = 60000, shippingMode = "金额", shippingCents = 1000,
            payments = listOf(deposit(10000), PaymentEntry(type = "尾款", amountCents = 18000, dueDate = "2026-11"),
                PaymentEntry(type = "其他费用", amountCents = 500)))
        val data = TailPlanCalculator.build(listOf(item))
        assertEquals(18000L, data.plans.single().amountCents); assertEquals(10000L, data.plans.single().depositCents)
        assertTrue(data.incomplete.isEmpty())
    }
    @Test fun paidTailAndRefundDoNotCreateNewDebt() {
        val item = WardrobeItem(status = "旧记录", name = "退款", priceCents = 60000, payments = listOf(deposit(10000),
            PaymentEntry(type = "尾款", amountCents = 50000, paid = true), PaymentEntry(type = "退款", amountCents = 30000, paid = true)))
        val data = TailPlanCalculator.build(listOf(item))
        assertTrue(data.plans.isEmpty()); assertTrue(data.incomplete.isEmpty())
    }
    @Test fun recordedPaidTailDoesNotCreateSecondInferredTailEvenIfAmountDiffers() {
        val item = WardrobeItem(status = "旧记录", name = "需核对金额", priceCents = 60000, payments = listOf(deposit(10000),
            PaymentEntry(type = "尾款", amountCents = 40000, paid = true)))
        assertTrue(TailPlanCalculator.build(listOf(item)).incomplete.isEmpty())
    }
    @Test fun incompleteReferenceDeductsCreditedIntentAndDepositButNotFees() {
        val item = WardrobeItem(status = "旧记录", name = "未建计划", priceCents = 60000, shippingMode = "金额", shippingCents = 1000,
            payments = listOf(PaymentEntry(type = "意向金", amountCents = 2000, paid = true, creditToGoods = true),
                deposit(10000), PaymentEntry(type = "邮费", amountCents = 1000, paid = true),
                PaymentEntry(type = "其他费用", amountCents = 500, paid = true)))
        val data = TailPlanCalculator.build(listOf(item))
        assertTrue(data.plans.isEmpty())
        val row = data.incomplete.single()
        assertEquals(48000L, row.amountCents); assertEquals(10000L, row.depositCents)
        assertNull(row.payment); assertNull(row.due)
    }
    @Test fun nonCreditedIntentDoesNotDeductReferenceBalance() {
        val item = WardrobeItem(status = "旧记录", name = "不抵扣", priceCents = 60000, payments = listOf(deposit(10000),
            PaymentEntry(type = "意向金", amountCents = 2000, paid = true, creditToGoods = false)))
        assertEquals(50000L, TailPlanCalculator.build(listOf(item)).incomplete.single().amountCents)
    }
    @Test fun refundDoesNotIncreaseInferredBalance() {
        val item = WardrobeItem(status = "旧记录", name = "退款", priceCents = 60000, payments = listOf(deposit(10000),
            PaymentEntry(type = "退款", amountCents = 10000, paid = true)))
        assertEquals(50000L, TailPlanCalculator.build(listOf(item)).incomplete.single().amountCents)
        assertTrue(TailPlanCalculator.build(listOf(item.copy(status = "已取消"))).incomplete.isEmpty())
    }
    @Test fun shippingAloneDoesNotBecomeTail() {
        val item = WardrobeItem(status = "旧记录", name = "只欠邮费", priceCents = 60000, shippingMode = "金额", shippingCents = 1000,
            payments = listOf(deposit(60000)))
        val data = TailPlanCalculator.build(listOf(item))
        assertTrue(data.plans.isEmpty()); assertTrue(data.incomplete.isEmpty())
    }
    @Test fun unknownGoodsRemainUnknownNotZero() {
        val item = WardrobeItem(status = "旧记录", name = "未定价", payments = listOf(deposit(10000)))
        val row = TailPlanCalculator.build(listOf(item)).incomplete.single()
        assertNull(row.amountCents)
        val sum = TailPlanCalculator.total(listOf(row))
        assertEquals(BigInteger.ZERO, sum.knownCents); assertEquals(1, sum.unknownCount)
        assertEquals(BigInteger.valueOf(10000), sum.depositCents)
    }
    @Test fun componentPricingIgnoresSeparateSetPrice() {
        val item = WardrobeItem(status = "旧记录", name = "部件价", isSet = true, priceCents = 999999, pricingMode = "按部件计价",
            parts = listOf(ItemPart(name = "上衣", priceCents = 20000), ItemPart(name = "裙子", priceCents = 30000)),
            payments = listOf(deposit(10000)))
        assertEquals(40000L, TailPlanCalculator.build(listOf(item)).incomplete.single().amountCents)
        assertNull(TailPlanCalculator.build(listOf(item.copy(parts = item.parts + ItemPart(name = "未知部件")))).incomplete.single().amountCents)
    }
    @Test fun unpaidDepositAndIntentOnlyDoNotBecomeIncompleteTail() {
        val items = listOf(WardrobeItem(status = "旧记录", name = "未付定金", priceCents = 60000, payments = listOf(deposit(10000).copy(paid = false))),
            WardrobeItem(status = "旧记录", name = "仅意向金", priceCents = 60000, payments = listOf(PaymentEntry(type = "意向金", amountCents = 10000, paid = true))))
        assertTrue(TailPlanCalculator.build(items).incomplete.isEmpty())
    }
    @Test fun unknownZeroAndKnownAmountsRemainDistinct() {
        val rows = TailPlanCalculator.build(listOf(tail("未知", amount = null), tail("零元", amount = 0), tail("已知", amount = 1234))).plans
        val sum = TailPlanCalculator.total(rows)
        assertEquals(BigInteger.valueOf(1234), sum.knownCents); assertEquals(1, sum.unknownCount); assertEquals(3, sum.count)
        assertEquals("¥12.34", TailPlanCalculator.format(sum.knownCents)); assertEquals("¥0.00", TailPlanCalculator.format(BigInteger.ZERO))
    }
    @Test fun duplicateItemsAndPaymentsDoNotDuplicatePlans() {
        val item = tail("重复", amount = 100).let { it.copy(payments = it.payments + it.payments) }
        val rows = TailPlanCalculator.build(listOf(item, item)).plans
        assertEquals(1, rows.size)
        val sum = TailPlanCalculator.total(rows + rows)
        assertEquals(1, sum.count); assertEquals(BigInteger.valueOf(100), sum.knownCents)
    }
    @Test fun paymentIdIsScopedByItemId() {
        val first = tail("第一件", amount = 100)
        val sum = TailPlanCalculator.total(TailPlanCalculator.build(listOf(first, first.copy(id = "another", name = "第二件"))).plans)
        assertEquals(2, sum.count); assertEquals(BigInteger.valueOf(200), sum.knownCents)
    }
    @Test fun depositCountedOnceEvenForMultipleTailRows() {
        val item = WardrobeItem(status = "旧记录", name = "定金去重", payments = listOf(deposit(500),
            PaymentEntry(type = "尾款", amountCents = 1000), PaymentEntry(type = "尾款", amountCents = 2000)))
        val rows = TailPlanCalculator.build(listOf(item)).plans
        val sum = TailPlanCalculator.total(rows + rows)
        assertEquals(2, sum.count); assertEquals(BigInteger.valueOf(3000), sum.knownCents); assertEquals(BigInteger.valueOf(500), sum.depositCents)
    }
    @Test fun totalsBeyondLongRangeRemainExact() {
        fun large(name: String) = WardrobeItem(status = "旧记录", name = name, payments = listOf(deposit(Long.MAX_VALUE), PaymentEntry(type = "尾款", amountCents = Long.MAX_VALUE)))
        val sum = TailPlanCalculator.total(TailPlanCalculator.build(listOf(large("一"), large("二"))).plans)
        val expected = BigInteger.valueOf(Long.MAX_VALUE).multiply(BigInteger.valueOf(2))
        assertEquals(expected, sum.knownCents); assertEquals(expected, sum.depositCents)
        assertEquals("¥184467440737095516.14", TailPlanCalculator.format(sum.knownCents))
    }
    @Test fun emptyTotalsHaveNoInventedUnknownRecords() {
        val sum = TailPlanCalculator.total(emptyList())
        assertEquals(BigInteger.ZERO, sum.knownCents); assertEquals(BigInteger.ZERO, sum.depositCents)
        assertEquals(0, sum.unknownCount); assertEquals(0, sum.count)
    }
    private fun deposit(amount: Long) = PaymentEntry(type = "定金", amountCents = amount, paid = true)
    private fun tail(name: String, date: String = "", amount: Long? = 10000, paid: Boolean = false, status: String = "旧记录") =
        WardrobeItem(name = name, status = status, payments = listOf(PaymentEntry(type = "尾款", amountCents = amount, paid = paid, dueDate = date)))

    @Test fun minutePrecisionIsStrictAndDoesNotInventMissingDayOrTime() {
        assertNull(TailPlanCalculator.parseDate("2026-11")!!.time)
        assertNull(TailPlanCalculator.parseDate("2026-11-21")!!.time)
        val minute = TailPlanCalculator.parseDate("2024-02-29 09:05")!!
        assertEquals(LocalDate.of(2024, 2, 29), minute.day)
        assertEquals(LocalTime.of(9, 5), minute.time)
        assertEquals(minute, TailPlanCalculator.parseDate("2024-02-29T09:05"))
        listOf("2026-02-29 09:00", "2026-11-21 24:00", "2026-11-21 12:60",
            "2026-11-21 9:05", "2026-11-21 09:05:00", "0000-11-21 09:05").forEach {
            assertFalse(it, TailPlanCalculator.validDate(it))
        }
    }
    @Test fun minutePlansSortAndAggregateWithoutConvertingMonthOnlyPlansToDays() {
        val rows = TailPlanCalculator.build(listOf(
            tail("月份", "2026-11", status = "待补尾款"),
            tail("下午", "2026-11-21 15:30", status = "待补尾款"),
            tail("日期", "2026-11-21", status = "待补尾款"),
            tail("上午", "2026-11-21 09:05", status = "待补尾款"),
            tail("待定", status = "待补尾款"))).plans
        assertEquals(listOf("上午", "下午", "日期", "月份", "待定"), rows.map { it.item.name })
        assertEquals(4, TailPlanCalculator.forMonth(rows, YearMonth.of(2026, 11)).size)
        val day = TailPlanCalculator.forDay(rows, LocalDate.of(2026, 11, 21))
        assertEquals(listOf("上午", "下午", "日期"), day.map { it.item.name })
        assertEquals(BigInteger.valueOf(30000L), TailPlanCalculator.total(day).knownCents)
    }
    @Test fun settledStatusesExcludeTailsAndMissingTailReferencesEvenWithUnpaidStoredFlags() {
        listOf("待发货", "待收货", "已拥有").forEach { status ->
            val withTail = tail(status, "2026-12", status = status)
            val withoutTail = WardrobeItem(name = "未填尾款", status = status, priceCents = 60000L,
                payments = listOf(deposit(10000).copy(paid = false)))
            val data = TailPlanCalculator.build(listOf(withTail, withoutTail))
            assertTrue(data.plans.isEmpty()); assertTrue(data.incomplete.isEmpty())
        }
    }
    @Test fun pendingStatusesControlDepositTotalsAndKeepTailPendingDespiteStoredPaidFlag() {
        val base = WardrobeItem(name = "按状态", priceCents = 60000L,
            payments = listOf(deposit(10000).copy(paid = false),
                PaymentEntry(type = "尾款", amountCents = 50000L, paid = true,
                    date = "2026-10-01 12:00", dueDate = "2026-12-01 09:05")))
        val initial = TailPlanCalculator.build(listOf(base.copy(status = "待入定"))).plans.single()
        val balance = TailPlanCalculator.build(listOf(base.copy(status = "待补尾款"))).plans.single()
        assertEquals(0L, initial.depositCents); assertEquals(10000L, balance.depositCents)
        assertEquals(LocalDate.of(2026, 12, 1), balance.due!!.day)
        assertEquals(LocalTime.of(9, 5), balance.due.time)
        assertTrue(base.payments.last().paid); assertEquals("2026-10-01 12:00", base.payments.last().date)
        val missing = base.copy(status = "待补尾款", payments = listOf(base.payments.first()))
        assertEquals(50000L, TailPlanCalculator.build(listOf(missing)).incomplete.single().amountCents)
    }
}
