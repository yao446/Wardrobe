package com.example.wardrobe

import com.example.wardrobe.domain.PurchaseGroups
import com.example.wardrobe.model.ItemPart
import com.example.wardrobe.model.PaymentEntry
import com.example.wardrobe.model.PurchaseGroup
import com.example.wardrobe.model.WardrobeItem
import org.junit.Assert.*
import org.junit.Test

class PurchaseGroupsTest {
    private fun outfit(): WardrobeItem {
        val parts = listOf(ItemPart(name = "上衣", sizeOverride = "S"),
            ItemPart(name = "上衣", sizeOverride = "M"), ItemPart(name = "上衣", sizeOverride = "L"),
            ItemPart(name = "下裙"), ItemPart(name = "大袖衫"))
        return WardrobeItem(name = "五件一套", parts = parts, splitSizing = true,
            photos = listOf("cover"), attributes = mapOf("上架日期" to "2022年春季"),
            purchaseGroups = listOf(
                PurchaseGroup(name = "定尾组", partIds = parts.take(4).map { it.id }, status = "待补尾款",
                    priceCents = 60000, payments = listOf(PaymentEntry(type = "定金", amountCents = 10000))),
                PurchaseGroup(name = "单买", partIds = listOf(parts.last().id), status = "已拥有",
                    priceCents = 15000, payments = listOf(PaymentEntry(type = "全款", amountCents = 15000)))))
    }

    @Test fun sameNamedPartsRemainIndependentAndProjectionKeepsParentIdentity() {
        val item = outfit()
        PurchaseGroups.validate(item)
        val group = PurchaseGroups.asItem(item, item.purchaseGroups.first())
        assertEquals(item.id, group.id)
        assertEquals(4, group.parts.size)
        assertEquals(listOf("S", "M", "L"), group.parts.take(3).map { it.sizeOverride })
        assertEquals(3, group.parts.take(3).map { it.id }.distinct().size)
        assertEquals(item.photos, group.photos)
        assertEquals(item.attributes, group.attributes)
        assertTrue(group.purchaseGroups.isEmpty())
        assertEquals("待补尾款", group.status)
        assertEquals(60000L, group.priceCents)
    }

    @Test fun summaryStatusAndFilteringUseEachGroupsProgress() {
        val item = outfit().copy(status = "已拥有")
        assertEquals("待补尾款", PurchaseGroups.effectiveStatus(item))
        assertTrue(PurchaseGroups.matchesStatus(item, "待补尾款"))
        assertTrue(PurchaseGroups.matchesStatus(item, "已拥有"))
        assertTrue(PurchaseGroups.matchesStatus(item, "全部状态"))
        assertFalse(PurchaseGroups.matchesStatus(item, "待收货"))
        val received = item.copy(purchaseGroups = item.purchaseGroups.map { it.copy(status = "已拥有") })
        assertEquals("已拥有", PurchaseGroups.effectiveStatus(received))
        val stages = listOf("待入定", "待补尾款", "待发货", "待收货")
        stages.forEach { stage ->
            assertEquals(stage, PurchaseGroups.effectiveStatus(received.copy(purchaseGroups =
                received.purchaseGroups.mapIndexed { index, group -> if (index == 0) group.copy(status = stage) else group })))
        }
    }

    @Test fun formalSaveRequiresExactlyOneGroupForEveryPart() {
        val item = outfit()
        val first = item.purchaseGroups.first()
        val second = item.purchaseGroups.last()
        rejects(item.copy(purchaseGroups = listOf(first, second.copy(partIds = emptyList()))))
        rejects(item.copy(purchaseGroups = listOf(first, second.copy(partIds = listOf(first.partIds.first())))))
        rejects(item.copy(purchaseGroups = listOf(first.copy(partIds = first.partIds.drop(1)), second)))
        rejects(item.copy(purchaseGroups = listOf(first, second.copy(partIds = listOf("missing")))))
        rejects(item.copy(purchaseGroups = listOf(first.copy(partIds = first.partIds + first.partIds.first()), second)))
    }

    @Test fun duplicateGroupPartAndPaymentIdentitiesAreRejected() {
        val item = outfit()
        rejects(item.copy(parts = item.parts + item.parts.first()))
        rejects(item.copy(purchaseGroups = item.purchaseGroups.map { it.copy(id = "same") }))
        rejects(item.copy(purchaseGroups = item.purchaseGroups.map { it.copy(status = "") }))
        val payment = PaymentEntry(type = "全款", amountCents = 10)
        rejects(item.copy(purchaseGroups = item.purchaseGroups.map { it.copy(payments = listOf(payment)) }))
    }

    @Test fun copyRegeneratesGroupAndPartIdsWithoutKeepingPayments() {
        val item = outfit()
        val copy = PurchaseGroups.copyForNew(item)
        PurchaseGroups.validate(copy)
        assertNotEquals(item.id, copy.id)
        assertEquals("五件一套（副本）", copy.name)
        assertEquals(item.parts.map { it.name }, copy.parts.map { it.name })
        assertEquals(item.parts.map { it.sizeOverride }, copy.parts.map { it.sizeOverride })
        assertTrue(copy.parts.none { part -> item.parts.any { it.id == part.id } })
        assertTrue(copy.purchaseGroups.none { group -> item.purchaseGroups.any { it.id == group.id } })
        assertEquals(copy.parts.take(4).map { it.id }, copy.purchaseGroups.first().partIds)
        assertEquals(listOf(copy.parts.last().id), copy.purchaseGroups.last().partIds)
        assertTrue(copy.purchaseGroups.all { it.status == "待入定" && it.payments.isEmpty() })
        assertEquals(item.purchaseGroups.map { it.priceCents }, copy.purchaseGroups.map { it.priceCents })
        assertTrue(item.purchaseGroups.all { it.payments.isNotEmpty() })
    }

    @Test fun ungroupedRecordsKeepLegacyStatusAndCopySemantics() {
        val original = WardrobeItem(status = "旧记录", name = "旧衣裙", priceCents = 5000,
            payments = listOf(PaymentEntry(type = "全款", amountCents = 5000)), size = "M")
        assertEquals("旧记录", PurchaseGroups.effectiveStatus(original))
        assertTrue(PurchaseGroups.matchesStatus(original, "旧记录"))
        PurchaseGroups.validate(original)
        val copy = PurchaseGroups.copyForNew(original)
        assertEquals("待入定", copy.status)
        assertEquals(original.priceCents, copy.priceCents)
        assertEquals(original.size, copy.size)
        assertTrue(copy.payments.isEmpty())
        assertTrue(copy.purchaseGroups.isEmpty())
    }


    private fun linkedFullOutfit(): WardrobeItem {
        val parts = listOf(ItemPart(id = "a", name = "上衣", priceCents = 1000),
            ItemPart(id = "b", name = "上衣", priceCents = 2000),
            ItemPart(id = "c", name = "下裙", priceCents = 3000))
        val payment = PaymentEntry(id = "full-a", type = "全款", amountCents = 3000,
            date = "2026-11-27", dueDate = "2026-12", note = "保留付款备注")
        return WardrobeItem(pricingMode = "按部件计价", parts = parts, purchaseGroups = listOf(
            PurchaseGroup(id = "source", partIds = listOf("a", "b"), payments = listOf(payment)),
            PurchaseGroup(id = "target", partIds = listOf("c"), payments = listOf(payment.copy(id = "full-b")))))
    }

    @Test fun movingPartsRefreshesFullPaymentsInBothSourceAndTargetGroups() {
        val before = linkedFullOutfit()
        val after = before.copy(purchaseGroups = before.purchaseGroups.map { group ->
            group.copy(partIds = if (group.id == "source") listOf("a") else listOf("b", "c"))
        })
        val updated = PurchaseGroups.refreshLinkedFullPayments(before, after)
        assertEquals(listOf(1000L, 5000L), updated.purchaseGroups.map { it.payments.single().amountCents })
        assertEquals(before.purchaseGroups[0].payments.single().copy(amountCents = 1000),
            updated.purchaseGroups[0].payments.single())
        assertEquals(before.purchaseGroups[1].payments.single().copy(amountCents = 5000),
            updated.purchaseGroups[1].payments.single())
        assertEquals(listOf(3000L, 3000L), before.purchaseGroups.map { it.payments.single().amountCents })
    }

    @Test fun removedPartsAndChangedPricesRefreshLinkedAmountsWithoutTouchingMembership() {
        val before = linkedFullOutfit()
        val after = before.copy(parts = before.parts.filter { it.id != "b" }.map {
            if (it.id == "c") it.copy(priceCents = 4500) else it
        }, purchaseGroups = before.purchaseGroups.map { it.copy(partIds = it.partIds - "b") })
        val updated = PurchaseGroups.refreshLinkedFullPayments(before, after)
        assertEquals(listOf(1000L, 4500L), updated.purchaseGroups.map { it.payments.single().amountCents })
        assertEquals(after.parts, updated.parts)
        assertEquals(after.purchaseGroups.map { it.partIds }, updated.purchaseGroups.map { it.partIds })
    }

    @Test fun linkedFullPaymentsFollowUnknownPricesInBothDirections() {
        val known = linkedFullOutfit()
        val before = known.copy(parts = known.parts.map { if (it.id == "a") it.copy(priceCents = null) else it },
            purchaseGroups = known.purchaseGroups.map { group ->
                if (group.id == "source") group.copy(payments = group.payments.map { it.copy(amountCents = null) }) else group
            })
        val after = before.copy(parts = known.parts.map { if (it.id == "c") it.copy(priceCents = null) else it })
        val updated = PurchaseGroups.refreshLinkedFullPayments(before, after)
        assertEquals(3000L, updated.purchaseGroups[0].payments.single().amountCents)
        assertNull(updated.purchaseGroups[1].payments.single().amountCents)
    }

    @Test fun manualIndependentAndPaidHistoricalAmountsArePreserved() {
        val initial = linkedFullOutfit()
        val before = initial.copy(purchaseGroups = initial.purchaseGroups.map { group ->
            group.copy(payments = group.payments.map {
                if (group.id == "source") it.copy(amountCents = 1234) else it.copy(paid = true)
            })
        })
        val after = before.copy(parts = before.parts.map { it.copy(priceCents = 5000) })
        val updated = PurchaseGroups.refreshLinkedFullPayments(before, after, mapOf("full-b" to true))
        assertEquals(before.purchaseGroups.map { it.payments }, updated.purchaseGroups.map { it.payments })
    }

    @Test fun explicitLinkOverridesWinOverAmountEqualityHeuristics() {
        val initial = linkedFullOutfit()
        val before = initial.copy(purchaseGroups = initial.purchaseGroups.map { group ->
            if (group.id == "target") group.copy(payments = group.payments.map { it.copy(amountCents = 7777) }) else group
        })
        val after = before.copy(parts = before.parts.map { it.copy(priceCents = 4000) })
        val updated = PurchaseGroups.refreshLinkedFullPayments(before, after,
            mapOf("full-a" to false, "full-b" to true))
        assertEquals(listOf(3000L, 4000L), updated.purchaseGroups.map { it.payments.single().amountCents })
    }

    @Test fun newGroupsNewPaymentIdsAndNonFullRowsAreNotRelinked() {
        val before = linkedFullOutfit()
        val source = before.purchaseGroups[0].copy(payments = listOf(
            before.purchaseGroups[0].payments.single().copy(type = "定金"),
            PaymentEntry(id = "new-full", type = "全款", amountCents = 321)))
        val target = before.purchaseGroups[1].copy(id = "new-group")
        val after = before.copy(parts = before.parts.map { it.copy(priceCents = 9999) },
            purchaseGroups = listOf(source, target))
        assertEquals(after, PurchaseGroups.refreshLinkedFullPayments(before, after, mapOf("new-full" to true)))
        val ungrouped = after.copy(purchaseGroups = emptyList())
        assertSame(ungrouped, PurchaseGroups.refreshLinkedFullPayments(before, ungrouped))
    }

    private fun rejects(item: WardrobeItem) {
        try { PurchaseGroups.validate(item); fail("Expected invalid purchase groups") }
        catch (_: IllegalArgumentException) { }
    }
}
