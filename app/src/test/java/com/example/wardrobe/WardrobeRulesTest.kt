package com.example.wardrobe

import com.example.wardrobe.domain.PaymentCalculator
import com.example.wardrobe.model.ItemPart
import com.example.wardrobe.model.PaymentEntry
import com.example.wardrobe.model.PurchaseGroup
import com.example.wardrobe.model.WardrobeItem
import org.junit.Assert.*
import org.junit.Test

class WardrobeRulesTest {

    private fun separatelyPurchased(): WardrobeItem {
        val parts = listOf(ItemPart(name = "主套"), ItemPart(name = "大袖衫"))
        return WardrobeItem(status = "已拥有", priceCents = 999999, shippingMode = "金额", shippingCents = 9999,
            parts = parts, payments = listOf(PaymentEntry(type = "全款", amountCents = 999999)),
            purchaseGroups = listOf(
                PurchaseGroup(name = "主套", partIds = listOf(parts[0].id), status = "待补尾款",
                    priceCents = 60000, shippingMode = "金额", shippingCents = 1000,
                    payments = listOf(PaymentEntry(type = "定金", amountCents = 10000),
                        PaymentEntry(type = "尾款", amountCents = 50000))),
                PurchaseGroup(name = "单买", partIds = listOf(parts[1].id), status = "已拥有",
                    priceCents = 15000, shippingMode = "金额", shippingCents = 2000,
                    payments = listOf(PaymentEntry(type = "全款", amountCents = 15000)))))
    }

    @Test fun separateFullAndStagedPaymentsDoNotDoubleCountLegacyTopLevelValues() {
        val item = separatelyPurchased()
        val summary = PaymentCalculator.calculate(item)
        assertEquals(75000L, summary.goodsCents)
        assertEquals(78000L, summary.totalCents)
        assertEquals(27000L, summary.paidCents)
        assertEquals(51000L, summary.pendingCents)
        assertFalse(PaymentCalculator.isSettled(item))
        assertFalse(PaymentCalculator.isPaid(item, item.purchaseGroups.first().payments.last()))
        assertTrue(PaymentCalculator.isPaid(item, item.purchaseGroups.last().payments.single()))
        assertFalse(PaymentCalculator.isPaid(item, item.payments.single()))
    }

    @Test fun paymentConflictsAndDuplicatesAreScopedToEachPurchase() {
        val item = separatelyPurchased()
        PaymentCalculator.validate(item)
        val first = item.purchaseGroups.first()
        rejects { PaymentCalculator.validate(item.copy(purchaseGroups = listOf(first.copy(
            payments = first.payments + PaymentEntry(type = "全款", amountCents = 60000)), item.purchaseGroups.last()))) }
        rejects { PaymentCalculator.validate(item.copy(purchaseGroups = listOf(first.copy(
            payments = first.payments + PaymentEntry(type = "定金", amountCents = 100)), item.purchaseGroups.last()))) }
    }

    @Test fun groupedPartPricingUsesOnlyAssignedPartsAndKeepsUnknownTotalsUnknown() {
        val item = separatelyPurchased().copy(pricingMode = "按部件计价")
        val priced = item.copy(parts = item.parts.mapIndexed { index, part -> part.copy(priceCents = (index + 1) * 1000L) })
        assertEquals(3000L, PaymentCalculator.goodsPrice(priced))
        val unknown = priced.copy(parts = priced.parts.mapIndexed { index, part -> if (index == 1) part.copy(priceCents = null) else part })
        assertNull(PaymentCalculator.goodsPrice(unknown))
        assertNull(PaymentCalculator.calculate(unknown).totalCents)
        assertTrue(PaymentCalculator.calculate(unknown).hasUnknown)
    }

    @Test fun groupSettlementDoesNotSettleAnotherPurchaseAndSumsAreChecked() {
        val item = separatelyPurchased()
        val pending = item.copy(purchaseGroups = item.purchaseGroups.map {
            it.copy(status = "待补尾款", shippingMode = "包邮", payments = listOf(
                PaymentEntry(type = "定金", amountCents = 1000), PaymentEntry(type = "尾款", amountCents = 10000)))
        })
        val changed = pending.copy(purchaseGroups = pending.purchaseGroups.mapIndexed { index, group ->
            if (index == 0) group.copy(status = "待发货") else group
        })
        assertFalse(PaymentCalculator.isSettled(changed))
        assertTrue(PaymentCalculator.isPaid(changed, changed.purchaseGroups.first().payments.last()))
        assertFalse(PaymentCalculator.isPaid(changed, changed.purchaseGroups.last().payments.last()))
        rejects { PaymentCalculator.goodsPrice(item.copy(purchaseGroups = item.purchaseGroups.mapIndexed { index, group ->
            group.copy(priceCents = if (index == 0) Long.MAX_VALUE else 1)
        })) }
    }

    // Legacy-status fixtures keep coverage for the original explicit paid flags.
    private fun item(price: Long? = 60000L) = WardrobeItem(status = "旧记录", name = "测试衣裙", priceCents = price, shippingMode = "包邮")
    @Test fun parsesExactCentsAndKeepsBlankUnknown() {
        assertNull(PaymentCalculator.parseCents("  "))
        assertEquals(0L, PaymentCalculator.parseCents("0") ?: -1L)
        assertEquals(1234L, PaymentCalculator.parseCents("12.34") ?: -1L)
        assertEquals(1200L, PaymentCalculator.parseCents("12") ?: -1L)
        assertEquals(50L, PaymentCalculator.parseCents(".50") ?: -1L)
        assertEquals(Long.MAX_VALUE, PaymentCalculator.parseCents("92233720368547758.07") ?: -1L)
        assertEquals("待确认", PaymentCalculator.format(null))
        assertEquals("¥0.00", PaymentCalculator.format(0L))
        assertEquals("¥12.30", PaymentCalculator.format(1230L))
    }
    @Test fun rejectsInvalidAndOverflowingAmounts() {
        listOf("-1", "1.234", "abc", "1e2", "NaN", "92233720368547758.08").forEach { value ->
            rejects { PaymentCalculator.parseCents(value) }
        }
    }
    @Test fun stagedPaymentsAndShippingAreNotAddedToPriceTwice() {
        val result = PaymentCalculator.calculate(item().copy(shippingMode = "金额", shippingCents = 1000L, payments = listOf(
            PaymentEntry(type = "意向金", amountCents = 2000L, paid = true),
            PaymentEntry(type = "定金", amountCents = 10000L, paid = true),
            PaymentEntry(type = "尾款", amountCents = 48000L, paid = true),
            PaymentEntry(type = "邮费", amountCents = 1000L, paid = true)
        )))
        assertEquals(60000L, result.goodsCents ?: -1L)
        assertEquals(61000L, result.totalCents ?: -1L)
        assertEquals(61000L, result.paidCents)
        assertEquals(0L, result.pendingCents ?: -1L)
        assertEquals("已付清", result.paymentStatus)
        assertFalse(result.hasUnknown)
    }
    @Test fun nonCreditedIntentAndExtraFeesIncreaseTotalOnce() {
        val result = PaymentCalculator.calculate(item().copy(payments = listOf(
            PaymentEntry(type = "全款", amountCents = 60000L, paid = true),
            PaymentEntry(type = "意向金", amountCents = 2000L, paid = true, creditToGoods = false),
            PaymentEntry(type = "其他费用", amountCents = 500L, paid = true)
        )))
        assertEquals(62500L, result.totalCents ?: -1L)
        assertEquals(62500L, result.paidCents)
        assertEquals(0L, result.pendingCents ?: -1L)
    }
    @Test fun componentPricingDoesNotAlsoCountSetPrice() {
        val value = item(999999L).copy(pricingMode = "按部件计价", parts = listOf(
            ItemPart(name = "上衣", priceCents = 10000L), ItemPart(name = "裙子", priceCents = 20000L)
        ))
        assertEquals(30000L, PaymentCalculator.goodsPrice(value) ?: -1L)
        assertEquals(999999L, PaymentCalculator.goodsPrice(value.copy(pricingMode = "整套计价")) ?: -1L)
        assertNull(PaymentCalculator.goodsPrice(value.copy(parts = value.parts + ItemPart(name = "未知"))))
    }
    @Test fun unknownGoodsShippingAndTailStayUnknown() {
        val unknown = PaymentCalculator.calculate(item(null).copy(shippingMode = "待确认"))
        assertNull(unknown.totalCents); assertNull(unknown.pendingCents); assertTrue(unknown.hasUnknown)
        val tail = PaymentCalculator.calculate(item().copy(payments = listOf(
            PaymentEntry(type = "定金", amountCents = 10000L, paid = true), PaymentEntry(type = "尾款")
        )))
        assertTrue(tail.hasUnknown)
        assertEquals("待补尾款", tail.paymentStatus)
        assertEquals(50000L, tail.pendingCents ?: -1L)
    }
    @Test fun refundsReduceNetSpendingWithoutCreatingNewBalance() {
        val result = PaymentCalculator.calculate(item().copy(payments = listOf(
            PaymentEntry(type = "全款", amountCents = 60000L, paid = true),
            PaymentEntry(type = "退款", amountCents = 20000L, paid = true)
        )))
        assertEquals(60000L, result.paidCents); assertEquals(20000L, result.refundedCents)
        assertEquals(40000L, result.netPaidCents); assertEquals(0L, result.pendingCents ?: -1L)
        assertEquals("部分退款", result.paymentStatus)
    }
    @Test fun cancelledOrderHasNoPendingBalance() {
        val result = PaymentCalculator.calculate(item().copy(status = "已取消", payments = listOf(
            PaymentEntry(type = "定金", amountCents = 10000L, paid = true),
            PaymentEntry(type = "退款", amountCents = 10000L, paid = true)
        )))
        assertEquals(0L, result.netPaidCents); assertEquals(0L, result.pendingCents ?: -1L)
        assertEquals("已取消", result.paymentStatus)
    }
    @Test fun sizeInheritancePreservesExplicitEmptyAndOverride() {
        val inherited = ItemPart(name = "上衣")
        assertEquals("M", inherited.effectiveSize("M"))
        assertEquals("L", inherited.effectiveSize("L"))
        assertEquals("", inherited.copy(sizeOverride = "").effectiveSize("M"))
        assertEquals("XL", inherited.copy(sizeOverride = "XL").effectiveSize("M"))
    }
    @Test fun noPaymentRowsIsUnrecordedAndUnpaidPlanIsUnpaid() {
        assertEquals("未记录", PaymentCalculator.calculate(item()).paymentStatus)
        val planned = item().copy(payments = listOf(PaymentEntry(type = "全款", amountCents = 60000L)))
        assertEquals("未付款", PaymentCalculator.calculate(planned).paymentStatus)
    }
    @Test fun onlyShippingRemainingIsNotCalledTailPayment() {
        val paidGoods = item().copy(payments = listOf(PaymentEntry(type = "全款", amountCents = 60000L, paid = true)))
        val unknownShipping = PaymentCalculator.calculate(paidGoods.copy(shippingMode = "待确认"))
        assertEquals("部分已付", unknownShipping.paymentStatus); assertTrue(unknownShipping.hasUnknown); assertNull(unknownShipping.pendingCents)
        val knownShipping = PaymentCalculator.calculate(paidGoods.copy(shippingMode = "金额", shippingCents = 1000L))
        assertEquals("部分已付", knownShipping.paymentStatus); assertEquals(1000L, knownShipping.pendingCents ?: -1L)
    }
    @Test fun paidDepositAndUnpaidTailRequireTailPayment() {
        val deposited = item().copy(payments = listOf(PaymentEntry(type = "定金", amountCents = 10000L, paid = true)))
        assertEquals("待补尾款", PaymentCalculator.calculate(deposited).paymentStatus)
        val tailOnly = item().copy(payments = listOf(PaymentEntry(type = "尾款")))
        assertEquals("待补尾款", PaymentCalculator.calculate(tailOnly).paymentStatus)
        assertTrue(PaymentCalculator.calculate(tailOnly).hasUnknown)
    }
    @Test fun zeroValueIsKnownAndCanBeFullyPaid() {
        val result = PaymentCalculator.calculate(item(0L).copy(payments = listOf(PaymentEntry(type = "全款", amountCents = 0L, paid = true))))
        assertEquals(0L, result.totalCents ?: -1L); assertEquals(0L, result.pendingCents ?: -1L)
        assertEquals("已付清", result.paymentStatus); assertFalse(result.hasUnknown)
    }
    @Test fun rejectsUnknownPaidAmountsAndDuplicateStages() {
        rejects { PaymentCalculator.calculate(item().copy(payments = listOf(PaymentEntry(paid = true)))) }
        rejects { PaymentCalculator.calculate(item().copy(payments = listOf(
            PaymentEntry(type = "定金", amountCents = 100L), PaymentEntry(type = "定金", amountCents = 200L)))) }
        rejects { PaymentCalculator.calculate(item().copy(payments = listOf(
            PaymentEntry(type = "全款", amountCents = 60000L), PaymentEntry(type = "定金", amountCents = 100L)))) }
    }
    @Test fun rejectsConflictingShippingAndTotalOverflow() {
        rejects { PaymentCalculator.calculate(item().copy(payments = listOf(PaymentEntry(type = "邮费", amountCents = 100L)))) }
        rejects { PaymentCalculator.calculate(item(Long.MAX_VALUE).copy(shippingMode = "金额", shippingCents = 1L)) }
    }
    private fun rejects(block: () -> Unit) {
        try { block(); fail("应拒绝无效数据") } catch (_: IllegalArgumentException) { }
    }
    @Test fun splitSizingKeepsOverridesWhenSwitchedOffAndOn() {
        val parts = listOf(ItemPart(name = "上衣"), ItemPart(name = "裙子", sizeOverride = "L"), ItemPart(name = "配件", sizeOverride = ""))
        val item = WardrobeItem(isSet = true, size = "M", parts = parts)
        assertFalse(item.splitSizing)
        parts.forEach { assertEquals("M", item.effectivePartSize(it)) }
        val enabled = item.copy(splitSizing = true)
        assertEquals(listOf("M", "L", ""), parts.map { enabled.effectivePartSize(it) })
        val closed = enabled.copy(splitSizing = false, size = "XL")
        assertEquals(parts, closed.parts)
        assertEquals("XL", closed.effectivePartSize(parts[1]))
        val reopened = closed.copy(splitSizing = true)
        assertEquals(listOf("XL", "L", ""), parts.map { reopened.effectivePartSize(it) })
    }
    @Test fun splitSizingDoesNotChangeLegacyComponentPrice() {
        val item = WardrobeItem(name = "旧套装", isSet = true, size = "M", splitSizing = true,
            priceCents = 999999, pricingMode = "按部件计价", shippingMode = "包邮",
            parts = listOf(ItemPart(name = "上衣", sizeOverride = "M", priceCents = 10000),
                ItemPart(name = "裙子", sizeOverride = "L", priceCents = 20000)))
        val before = PaymentCalculator.calculate(item)
        val closed = item.copy(splitSizing = false, size = "S")
        assertEquals(30000L, before.goodsCents)
        assertEquals(before, PaymentCalculator.calculate(closed))
        assertEquals(before, PaymentCalculator.calculate(closed.copy(splitSizing = true)))
        assertEquals(item.parts, closed.parts)
        assertEquals("S", closed.effectivePartSize(closed.parts[1]))
    }


    @Test fun pricingAndSizingSwitchesWorkInAllFourCombinations() {
        val parts = listOf(ItemPart(name = "上衣", priceCents = 10000L),
            ItemPart(name = "裙子", sizeOverride = "L", priceCents = 20000L))
        for (mode in listOf("整套计价", "按部件计价")) for (split in listOf(false, true)) {
            val item = WardrobeItem(name = "独立开关", isSet = true, size = "M", priceCents = 50000L,
                pricingMode = mode, splitSizing = split, shippingMode = "包邮", parts = parts)
            val expected = if (mode == "按部件计价") 30000L else 50000L
            assertEquals(expected, PaymentCalculator.goodsPrice(item) ?: -1L)
            assertEquals(expected, PaymentCalculator.calculate(item).totalCents ?: -1L)
            assertEquals("M", item.effectivePartSize(parts[0]))
            assertEquals(if (split) "L" else "M", item.effectivePartSize(parts[1]))
        }
    }

    @Test fun unknownComponentPriceDoesNotFallbackToWholePriceOrZero() {
        val item = WardrobeItem(name = "待确认部件", isSet = true, priceCents = 99999L,
            pricingMode = "按部件计价", shippingMode = "包邮", parts = listOf(
                ItemPart(name = "上衣", priceCents = 10000L), ItemPart(name = "裙子")))
        val unknown = PaymentCalculator.calculate(item)
        assertNull(unknown.goodsCents)
        assertNull(unknown.totalCents)
        assertNull(unknown.pendingCents)
        assertTrue(unknown.hasUnknown)
        val zero = item.copy(parts = listOf(item.parts[0], item.parts[1].copy(priceCents = 0L)))
        assertEquals(10000L, PaymentCalculator.calculate(zero).totalCents ?: -1L)
        assertFalse(PaymentCalculator.calculate(zero).hasUnknown)
    }

    @Test fun switchingPriceSourceKeepsActualPaymentsAndHiddenPartValues() {
        val parts = listOf(ItemPart(name = "上衣", priceCents = 15000L),
            ItemPart(name = "裙子", sizeOverride = "L", priceCents = 25000L))
        val payments = listOf(PaymentEntry(type = "定金", amountCents = 10000L, paid = true),
            PaymentEntry(type = "尾款", amountCents = 20000L, paid = true))
        val original = WardrobeItem(status = "旧记录", name = "保留实付", isSet = true, size = "M", priceCents = 60000L,
            pricingMode = "按部件计价", splitSizing = true, shippingMode = "包邮", parts = parts, payments = payments)
        val closed = original.copy(pricingMode = "整套计价", splitSizing = false)
        val reopened = closed.copy(pricingMode = "按部件计价", splitSizing = true)
        assertEquals(60000L, PaymentCalculator.goodsPrice(closed) ?: -1L)
        assertEquals(40000L, PaymentCalculator.goodsPrice(reopened) ?: -1L)
        assertEquals("M", closed.effectivePartSize(parts[1]))
        assertEquals("L", reopened.effectivePartSize(parts[1]))
        for (item in listOf(original, closed, reopened)) {
            assertEquals(parts, item.parts)
            assertEquals(payments, item.payments)
            assertEquals(30000L, PaymentCalculator.calculate(item).paidCents)
            assertEquals(30000L, PaymentCalculator.calculate(item).netPaidCents)
        }
    }

    @Test fun ownershipStatusDeterminesEachPaymentStageRegardlessOfStoredFlag() {
        val types = listOf("意向金", "定金", "尾款", "全款", "邮费", "其他费用")
        val expected = mapOf(
            "待入定" to setOf("意向金"),
            "待补尾款" to setOf("意向金", "定金"),
            "待发货" to types.toSet(), "待收货" to types.toSet(), "已拥有" to types.toSet())
        expected.forEach { (status, paidTypes) ->
            types.forEach { type -> listOf(false, true).forEach { storedPaid ->
                val payment = PaymentEntry(type = type, amountCents = 100L, paid = storedPaid)
                assertEquals("$status / $type / $storedPaid", type in paidTypes,
                    PaymentCalculator.isPaid(item().copy(status = status), payment))
            } }
        }
    }
    @Test fun stagedStatusCountsIntentDepositAndOtherFeesAtTheConfirmedStage() {
        val value = item().copy(shippingMode = "金额", shippingCents = 1000L, payments = listOf(
            PaymentEntry(type = "意向金", amountCents = 2000L),
            PaymentEntry(type = "定金", amountCents = 10000L),
            PaymentEntry(type = "尾款", amountCents = 48000L),
            PaymentEntry(type = "其他费用", amountCents = 500L, label = "改衣费")))
        val initial = PaymentCalculator.calculate(value.copy(status = "待入定"))
        assertEquals(2000L, initial.paidCents); assertEquals(59500L, initial.pendingCents)
        val balance = PaymentCalculator.calculate(value.copy(status = "待补尾款"))
        assertEquals(12000L, balance.paidCents); assertEquals(49500L, balance.pendingCents)
        listOf("待发货", "待收货", "已拥有").forEach { status ->
            val settled = PaymentCalculator.calculate(value.copy(status = status))
            assertEquals(61500L, settled.totalCents); assertEquals(61500L, settled.paidCents)
            assertEquals(0L, settled.pendingCents); assertEquals("已付清", settled.paymentStatus)
        }
    }
    @Test fun settlementUsesKnownPriceWithoutInventingRowsOrDatesOrDuplicatingShipping() {
        val entry = PaymentEntry(type = "定金", amountCents = 10000L, dueDate = "2026-12", date = "")
        val value = item().copy(status = "已拥有", shippingMode = "金额", shippingCents = 1000L,
            payments = listOf(entry, PaymentEntry(type = "邮费", amountCents = 1000L)))
        val before = value.copy()
        assertEquals(61000L, PaymentCalculator.calculate(value).paidCents)
        assertEquals(before, value); assertFalse(value.payments.first().paid)
        assertEquals("", value.payments.first().date); assertEquals("2026-12", value.payments.first().dueDate)
        assertEquals(60000L, PaymentCalculator.calculate(item().copy(status = "已拥有")).paidCents)
    }
    @Test fun unknownAmountsRemainUnknownWhenStatusImpliesPayment() {
        val value = item(null).copy(status = "已拥有", shippingMode = "待确认",
            payments = listOf(PaymentEntry(type = "全款"), PaymentEntry(type = "其他费用", label = "包装费")))
        val result = PaymentCalculator.calculate(value)
        assertNull(result.goodsCents); assertNull(result.totalCents); assertNull(result.pendingCents)
        assertEquals(0L, result.paidCents); assertTrue(result.hasUnknown)
        assertTrue(value.payments.all { it.amountCents == null && !it.paid && it.date.isEmpty() })
    }
    @Test fun refundsAndLegacyStatusesRetainExplicitFlags() {
        listOf("旧记录", "已取消", "取消").forEach { status ->
            listOf(false, true).forEach { paid ->
                val value = item().copy(status = status)
                assertEquals(paid, PaymentCalculator.isPaid(value, PaymentEntry(type = "定金", paid = paid)))
            }
        }
        listOf("待入定", "待补尾款", "已拥有").forEach { status ->
            listOf(false, true).forEach { paid ->
                assertEquals(paid, PaymentCalculator.isPaid(item().copy(status = status),
                    PaymentEntry(type = "退款", paid = paid)))
            }
        }
        val result = PaymentCalculator.calculate(item().copy(status = "已拥有", payments = listOf(
            PaymentEntry(type = "全款", amountCents = 60000L),
            PaymentEntry(type = "退款", amountCents = 20000L, paid = true))))
        assertEquals(60000L, result.paidCents); assertEquals(40000L, result.netPaidCents)
        assertEquals(0L, result.pendingCents); assertEquals("部分退款", result.paymentStatus)
    }
    @Test fun customPaymentLabelDoesNotChangeAccountingTypeOrLegacyNotes() {
        val fee = PaymentEntry(type = "其他费用", amountCents = 500L, label = "  改衣费  ", note = "保留备注")
        assertEquals("改衣费", fee.displayName)
        assertEquals("其他费用", fee.copy(label = " ").displayName)
        assertEquals("定金", fee.copy(type = "定金").displayName)
        val result = PaymentCalculator.calculate(item().copy(status = "待收货", payments = listOf(fee)))
        assertEquals(60500L, result.totalCents); assertEquals(60500L, result.paidCents)
        assertEquals("其他费用", fee.type); assertEquals("保留备注", fee.note)
    }
    @Test fun stagedGoodsPriceAddsOnlyCompleteGoodsStages() {
        val stages = listOf(PaymentEntry(type = "定金", amountCents = 10000L),
            PaymentEntry(type = "尾款", amountCents = 30000L))
        assertEquals(40000L, PaymentCalculator.stagedGoodsPrice(stages))
        val withIntent = stages + PaymentEntry(type = "意向金", amountCents = 5000L)
        assertEquals(45000L, PaymentCalculator.stagedGoodsPrice(withIntent))
        assertEquals(45000L, PaymentCalculator.stagedGoodsPrice(withIntent + listOf(
            PaymentEntry(type = "邮费", amountCents = 1200L),
            PaymentEntry(type = "其他费用", amountCents = 800L),
            PaymentEntry(type = "退款", amountCents = 900L))))
    }
    @Test fun stagedGoodsPriceKeepsMissingAmountsUnknownAndAcceptsZero() {
        val deposit = PaymentEntry(type = "定金", amountCents = 0L)
        val balance = PaymentEntry(type = "尾款", amountCents = 0L)
        assertNull(PaymentCalculator.stagedGoodsPrice(emptyList()))
        assertNull(PaymentCalculator.stagedGoodsPrice(listOf(deposit)))
        assertNull(PaymentCalculator.stagedGoodsPrice(listOf(balance)))
        assertNull(PaymentCalculator.stagedGoodsPrice(listOf(deposit, balance.copy(amountCents = null))))
        assertNull(PaymentCalculator.stagedGoodsPrice(listOf(deposit, balance, PaymentEntry(type = "意向金"))))
        assertNull(PaymentCalculator.stagedGoodsPrice(listOf(deposit, balance, deposit.copy())))
        assertNull(PaymentCalculator.stagedGoodsPrice(listOf(deposit, balance,
            PaymentEntry(type = "全款", amountCents = 123L))))
        assertEquals(0L, PaymentCalculator.stagedGoodsPrice(listOf(deposit, balance)))
    }
    @Test fun inferredStagePriceIsSavedWithoutSilentlyRepricingLegacyRecords() {
        val old = item(99999L).copy(payments = listOf(
            PaymentEntry(type = "定金", amountCents = 10000L),
            PaymentEntry(type = "尾款", amountCents = 30000L)))
        assertEquals(99999L, PaymentCalculator.goodsPrice(old))
        assertEquals(99999L, PaymentCalculator.totalPrice(old))
        val edited = old.copy(priceCents = PaymentCalculator.stagedGoodsPrice(old.payments))
        assertEquals(40000L, PaymentCalculator.goodsPrice(edited))
        assertEquals(40000L, PaymentCalculator.calculate(edited).totalCents)
        assertEquals(99999L, old.priceCents)
        assertEquals(old.payments, edited.payments)
    }
    @Test fun totalPriceIncludesShippingAndMultipleFeesOnceForFullOrStagedPurchases() {
        val stages = listOf(PaymentEntry(type = "定金", amountCents = 10000L),
            PaymentEntry(type = "尾款", amountCents = 30000L))
        val otherRows = listOf(PaymentEntry(type = "邮费", amountCents = 1200L),
            PaymentEntry(type = "其他费用", amountCents = 500L, label = "改衣费"),
            PaymentEntry(type = "其他费用", amountCents = 300L, label = "包装费"))
        val value = item(PaymentCalculator.stagedGoodsPrice(stages)).copy(status = "已拥有",
            shippingMode = "金额", shippingCents = 1200L, payments = stages + otherRows)
        listOf(value, value.copy(payments = listOf(PaymentEntry(type = "全款", amountCents = 40000L)) + otherRows))
            .forEach { purchase ->
                assertEquals(40000L, PaymentCalculator.goodsPrice(purchase))
                assertEquals(42000L, PaymentCalculator.totalPrice(purchase))
                val summary = PaymentCalculator.calculate(purchase)
                assertEquals(42000L, summary.totalCents)
                assertEquals(42000L, summary.paidCents)
            }
    }
    @Test fun legacyNonCreditedIntentRemainsAnExtraFeeOnce() {
        val rows = listOf(PaymentEntry(type = "意向金", amountCents = 5000L, creditToGoods = false),
            PaymentEntry(type = "定金", amountCents = 10000L), PaymentEntry(type = "尾款", amountCents = 30000L),
            PaymentEntry(type = "其他费用", amountCents = 800L))
        val value = item(PaymentCalculator.stagedGoodsPrice(rows)).copy(shippingMode = "金额",
            shippingCents = 1200L, payments = rows)
        assertEquals(40000L, value.priceCents)
        assertEquals(47000L, PaymentCalculator.totalPrice(value))
        assertEquals(47000L, PaymentCalculator.calculate(value).totalCents)
        val missingIntent = rows.map { if (it.type == "意向金") it.copy(amountCents = null) else it }
        assertEquals(40000L, PaymentCalculator.stagedGoodsPrice(missingIntent))
        assertNull(PaymentCalculator.totalPrice(value.copy(payments = missingIntent)))
    }
    @Test fun totalPriceRespectsComponentPricingBeforeAddingFees() {
        val rows = listOf(PaymentEntry(type = "定金", amountCents = 10000L),
            PaymentEntry(type = "尾款", amountCents = 30000L), PaymentEntry(type = "其他费用", amountCents = 800L))
        val value = item(PaymentCalculator.stagedGoodsPrice(rows)).copy(pricingMode = "按部件计价",
            parts = listOf(ItemPart(name = "上衣", priceCents = 10000L), ItemPart(name = "下裙", priceCents = 5000L)),
            shippingMode = "金额", shippingCents = 1200L, payments = rows)
        assertEquals(15000L, PaymentCalculator.goodsPrice(value))
        assertEquals(17000L, PaymentCalculator.totalPrice(value))
        assertEquals(42000L, PaymentCalculator.totalPrice(value.copy(pricingMode = "整套计价")))
        assertNull(PaymentCalculator.totalPrice(value.copy(parts = value.parts + ItemPart(name = "未知"))))
    }
    @Test fun groupedTotalsIncludeEachPurchasesFeesWithoutCountingParentPrices() {
        val parts = listOf(ItemPart(name = "主套"), ItemPart(name = "大袖衫"))
        val stages = listOf(PaymentEntry(type = "定金", amountCents = 10000L),
            PaymentEntry(type = "尾款", amountCents = 30000L), PaymentEntry(type = "其他费用", amountCents = 500L))
        val value = item(999999L).copy(parts = parts, shippingMode = "金额", shippingCents = 9999L,
            payments = listOf(PaymentEntry(type = "其他费用", amountCents = 9999L)), purchaseGroups = listOf(
                PurchaseGroup(name = "主套", partIds = listOf(parts[0].id), status = "待补尾款",
                    priceCents = PaymentCalculator.stagedGoodsPrice(stages), shippingMode = "金额",
                    shippingCents = 1200L, payments = stages),
                PurchaseGroup(name = "大袖衫", partIds = listOf(parts[1].id), status = "已拥有",
                    priceCents = 15000L, payments = listOf(PaymentEntry(type = "全款", amountCents = 15000L),
                        PaymentEntry(type = "其他费用", amountCents = 300L)))))
        assertEquals(55000L, PaymentCalculator.goodsPrice(value))
        assertEquals(57000L, PaymentCalculator.totalPrice(value))
        assertEquals(57000L, PaymentCalculator.calculate(value).totalCents)
        val unfinished = value.copy(purchaseGroups = value.purchaseGroups.map { it.copy(partIds = emptyList()) })
        assertEquals(57000L, PaymentCalculator.totalPrice(unfinished))
        rejects { PaymentCalculator.calculate(unfinished) }
        assertNull(PaymentCalculator.totalPrice(value.copy(purchaseGroups = value.purchaseGroups.mapIndexed { index, group ->
            if (index == 1) group.copy(priceCents = null) else group
        })))
    }
    @Test fun automaticTotalsKeepUnknownShippingOrFeesUnknownAndFreeShippingZero() {
        val value = item(40000L)
        assertEquals(40000L, PaymentCalculator.totalPrice(value.copy(shippingCents = 1200L)))
        assertNull(PaymentCalculator.totalPrice(value.copy(shippingMode = "金额", shippingCents = null)))
        assertNull(PaymentCalculator.totalPrice(value.copy(shippingMode = "待确认")))
        assertNull(PaymentCalculator.totalPrice(value.copy(priceCents = null)))
        assertNull(PaymentCalculator.totalPrice(value.copy(payments = listOf(PaymentEntry(type = "其他费用")))))
        assertEquals(40000L, PaymentCalculator.totalPrice(value.copy(payments = listOf(
            PaymentEntry(type = "其他费用", amountCents = 0L)))))
    }
    @Test fun automaticPriceHelpersRejectOverflowAndNegativeStageAmounts() {
        rejects { PaymentCalculator.stagedGoodsPrice(listOf(PaymentEntry(type = "定金", amountCents = Long.MAX_VALUE),
            PaymentEntry(type = "尾款", amountCents = 1L))) }
        rejects { PaymentCalculator.stagedGoodsPrice(listOf(PaymentEntry(type = "定金", amountCents = -1L),
            PaymentEntry(type = "尾款", amountCents = 100L))) }
        rejects { PaymentCalculator.totalPrice(item(Long.MAX_VALUE).copy(shippingMode = "金额", shippingCents = 1L)) }
        rejects { PaymentCalculator.totalPrice(item(0L).copy(payments = listOf(
            PaymentEntry(type = "其他费用", amountCents = Long.MAX_VALUE), PaymentEntry(type = "其他费用", amountCents = 1L)))) }
        rejects { PaymentCalculator.totalPrice(item(0L).copy(purchaseGroups = listOf(
            PurchaseGroup(priceCents = Long.MAX_VALUE), PurchaseGroup(priceCents = 1L)))) }
    }
}
