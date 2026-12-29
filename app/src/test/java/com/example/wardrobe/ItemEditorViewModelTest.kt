package com.example.wardrobe

import android.widget.ImageView
import com.example.wardrobe.data.snapshotTargets
import com.example.wardrobe.model.ItemPart
import com.example.wardrobe.model.PaymentEntry
import com.example.wardrobe.model.PurchaseGroup
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.WardrobeState
import com.example.wardrobe.viewmodel.EditorChange
import com.example.wardrobe.domain.WardrobeQuery
import com.example.wardrobe.viewmodel.WardrobeFilters
import com.example.wardrobe.viewmodel.reorderedIds
import com.example.wardrobe.viewmodel.EditorResult
import com.example.wardrobe.viewmodel.EditorRules
import com.example.wardrobe.viewmodel.EditorSnapshot
import com.example.wardrobe.viewmodel.EditorTotals
import org.junit.Assert.*
import org.junit.Test

class ItemEditorViewModelTest {
    @Test fun draftPromotionChecksBothSnapshotsEvenAfterRotation() {
        val saved = WardrobeItem(name = "收藏", wardrobeId = "A")
        val draft = saved.copy(notes = "草稿")
        val state = WardrobeState(items = listOf(saved), drafts = listOf(draft))
        val bytes = java.io.ByteArrayOutputStream()
        java.io.ObjectOutputStream(bytes).use {
            it.writeObject(EditorSnapshot(draft, draft, null, emptyMap(), saved, draft))
        }
        val form = java.io.ObjectInputStream(bytes.toByteArray().inputStream()).use { it.readObject() as EditorSnapshot }
        EditorRules.checkSave(form, draft.id, state, false)
        EditorRules.checkSave(form, draft.id, state.copy(items = listOf(saved.copy(order = 7))), true)
        listOf(state.copy(items = emptyList()), state.copy(items = listOf(saved.copy(wardrobeId = "B"))),
            state.copy(drafts = emptyList()), state.copy(drafts = listOf(draft.copy(notes = "更新")))).forEach { newer ->
            for (saveDraft in listOf(true, false)) {
                assertThrows(IllegalArgumentException::class.java) { EditorRules.checkSave(form, draft.id, newer, saveDraft) }
            }
        }
    }

    @Test fun existingDraftCannotBeSilentlyReplacedOrPromotedTwice() {
        val item = WardrobeItem(name = "旧商品")
        val draft = item.copy(notes = "草稿")
        val state = WardrobeState(items = listOf(item), drafts = listOf(draft))
        val editing = EditorSnapshot(item, item, null, emptyMap(), item)
        EditorRules.checkSave(editing, item.id, state, false)
        assertThrows(IllegalArgumentException::class.java) { EditorRules.checkSave(editing, item.id, state, true) }
        val standalone = EditorSnapshot(draft, draft, null, emptyMap(), null, draft)
        EditorRules.checkSave(standalone, item.id, state.copy(items = emptyList()), false)
        assertThrows(IllegalArgumentException::class.java) { EditorRules.checkSave(standalone, item.id, state, false) }
    }

    @Test fun amountChangesHandlePartialInputAndMultipleEditsWithoutChangingTheForm() {
        val staged = listOf(PaymentEntry(type = "定金", amountCents = 100), PaymentEntry(type = "尾款", amountCents = 200))
        val item = WardrobeItem(shippingMode = "金额", shippingCents = 50, payments = staged)
        val form = EditorSnapshot(item, item, null, emptyMap())
        val key = "payment:" + staged.last().id
        assertNull(form.totals(mapOf(key to "123.456")).goods)
        assertNull(form.totals(mapOf(key to "")).goods)
        assertEquals(650L, form.totals(mapOf(key to "4", "shipping" to "1.50")).current)
        assertEquals(350L, form.totals().current)
    }

    @Test fun groupedPriceUpdatesAffectOnlyCurrentPurchaseAndLinkedPartPrices() {
        val a = ItemPart(name = "上衣", priceCents = 110)
        val b = ItemPart(name = "袖子", priceCents = 250)
        val first = PurchaseGroup(partIds = listOf(a.id), priceCents = 110)
        val second = PurchaseGroup(partIds = listOf(b.id), priceCents = 250)
        val item = WardrobeItem(parts = listOf(a, b), purchaseGroups = listOf(first, second))
        val form = EditorSnapshot(item, item, first.id, emptyMap())
        assertEquals(550L, form.totals(mapOf("price" to "3")).total)
        val split = item.copy(pricingMode = "按部件计价")
        val preview = EditorSnapshot(split, split, first.id, emptyMap()).totals(mapOf("part:" + a.id to "4"))
        assertEquals(400L, preview.current)
        assertEquals(650L, preview.total)
    }

    @Test fun changedOrDeletedRecordCannotBeOverwrittenByAnOlderForm() {
        val before = WardrobeItem(wardrobeId = "A", name = "上衣")
        val moved = before.copy(wardrobeId = "B")
        val state = WardrobeState(items = listOf(moved))
        assertThrows(IllegalArgumentException::class.java) { EditorRules.checkOriginal(before, state) }
        assertThrows(IllegalArgumentException::class.java) { EditorRules.checkOriginal(before, WardrobeState()) }
        assertThrows(IllegalArgumentException::class.java) {
            EditorRules.checkOriginal(before, state.copy(items = listOf(before.copy(status = "已拥有"))))
        }
        EditorRules.checkOriginal(null, state)
        EditorRules.checkOriginal(before, state.copy(items = listOf(before.copy(order = 5))))
    }

    @Test fun restoredFormKeepsEditedFieldsAndOriginalRecordSeparate() {
        val before = WardrobeItem(wardrobeId = "A", name = "上衣")
        val edited = before.copy(wardrobeId = "B", notes = "保留修改")
        val bytes = java.io.ByteArrayOutputStream()
        java.io.ObjectOutputStream(bytes).use { it.writeObject(EditorSnapshot(edited, edited, null, emptyMap(), before)) }
        val restored = java.io.ObjectInputStream(bytes.toByteArray().inputStream()).use { it.readObject() as EditorSnapshot }
        assertEquals(before, restored.original)
        assertEquals(edited, restored.restore())
        EditorRules.checkOriginal(restored.original, WardrobeState(items = listOf(before)))
    }

    @Test fun preparedPartsKeepDuplicateLabelsAndAssignOnlyAddedPartsToTheActiveGroup() {
        val parts = listOf(ItemPart(name = "上衣"), ItemPart(name = "裙子"), ItemPart(name = "上衣"))
        val first = PurchaseGroup(partIds = listOf(parts.first().id, "removed"))
        val second = PurchaseGroup(partIds = listOf(parts[1].id))
        val plan = EditorRules.replaceParts(parts, listOf(first, second), second.id)
        assertEquals("上衣 · 1", plan.labels[parts.first().id])
        assertEquals("裙子、上衣 · 2", plan.summary)
        assertEquals(listOf(parts.first().id), plan.groups.first().partIds)
        assertEquals(listOf(parts[1].id, parts[2].id), plan.groups.last().partIds)
        assertEquals(first.id, plan.owners[parts.first().id]?.id)
        assertEquals(second.id, plan.owners[parts.last().id]?.id)
        assertFalse(plan.owners.containsKey("removed"))
    }

    @Test fun duplicatePartNumbersFollowFormOrderEvenForLargeLists() {
        val parts = List(3000) { ItemPart(id = it.toString(), name = if (it % 2 == 0) "上衣" else "配件") }
        val plan = EditorRules.replaceParts(parts, emptyList(), null)
        assertEquals(3000, plan.labels.size)
        assertEquals("配件 · 1500", plan.labels["2999"])
        assertTrue(plan.groups.isEmpty())
    }

    @Test fun switchingToFullPricePreservesExtraFeesAndIncompleteAmounts() {
        val extra = PaymentEntry(type = "其他费用", amountCents = 12)
        val stages = listOf(PaymentEntry(type = "定金", amountCents = 60), PaymentEntry(type = "尾款", amountCents = 140))
        val full = EditorRules.paymentMode(stages + extra, listOf("全款"), true)
        assertEquals(200L, full.price)
        assertEquals("全款", full.entries.first().type)
        assertEquals(extra, full.entries.last())
        assertNull(EditorRules.paymentMode(stages.dropLast(1), listOf("全款"), true).price)
        assertNull(EditorRules.paymentMode(stages, listOf("全款"), false).price)
    }

    @Test fun overflowingStageTransferFailsBeforeChangingRowsAndCanBeCorrected() {
        val stages = listOf(PaymentEntry(type = "定金", amountCents = Long.MAX_VALUE), PaymentEntry(type = "尾款", amountCents = 1))
        val error = assertThrows(IllegalArgumentException::class.java) {
            EditorRules.paymentMode(stages, listOf("全款"), true)
        }
        assertEquals("金额合计超出支持范围", error.message)
        assertEquals("定金", stages.first().type)
        val corrected = listOf(stages.first().copy(amountCents = 99), stages.last())
        assertEquals(100L, EditorRules.paymentMode(corrected, listOf("全款"), true).price)
    }

    @Test fun overflowingPartDraftCanStillBeOpenedAndCorrected() {
        val parts = listOf(ItemPart(priceCents = Long.MAX_VALUE), ItemPart(priceCents = 1))
        val draft = WardrobeItem(pricingMode = "按部件计价", parts = parts)
        val form = EditorResult.Changed(draft, null)
        assertNull(form.goods)
        assertEquals(parts, form.parts.rows)
        assertEquals(1L, EditorResult.Changed(draft.copy(parts = parts.drop(1)), null).goods)
    }

    @Test fun editingDraftTakesPriorityAndCopyGetsIndependentParts() {
        val original = WardrobeItem(parts = listOf(ItemPart(name = "上衣")), payments = listOf(PaymentEntry()))
        val draft = original.copy(name = "已编辑")
        val source = WardrobeState(items = listOf(original), drafts = listOf(draft))
        assertEquals(draft, EditorRules.initial(source, draft.id, original.id, null, null))
        val copy = EditorRules.initial(source, null, null, original.id, null)
        assertNotEquals(original.id, copy.id)
        assertNotEquals(original.parts.single().id, copy.parts.single().id)
        assertTrue(copy.payments.isEmpty())
    }

    @Test fun newItemRespectsRequestedWardrobeAndPreviousDefaults() {
        val source = WardrobeState(wardrobes = listOf(Wardrobe(), Wardrobe()))
        val item = EditorRules.initial(source, null, null, null, source.wardrobes.last().id)
        assertEquals(source.wardrobes.last().id, item.wardrobeId)
        assertTrue(item.isSet)
        assertEquals("包邮", item.shippingMode)
    }

    @Test fun submittedPriceAndPreviewUseSameStagesAndIncludeShippingOnce() {
        val input = WardrobeItem(priceCents = 9999, shippingMode = "金额", shippingCents = 60,
            payments = listOf(PaymentEntry(type = "定金", amountCents = 100),
                PaymentEntry(type = "尾款", amountCents = 600), PaymentEntry(type = "其他费用", amountCents = 40)))
        val captured = EditorSnapshot(input, input, null, emptyMap())
        assertEquals(700L, captured.resolve().priceCents)
        assertEquals(EditorTotals(700, 800, null, false), captured.totals())
        assertEquals(9999L, input.priceCents)
    }

    @Test fun incompleteStagesRemainUnknownForDraft() {
        val item = WardrobeItem(priceCents = 200, shippingMode = "包邮",
            payments = listOf(PaymentEntry(type = "定金", amountCents = 10), PaymentEntry(type = "尾款")))
        val captured = EditorSnapshot(item, item, null, emptyMap())
        assertNull(captured.resolve().priceCents)
        assertNull(captured.totals().current)
    }

    @Test fun splitPriceAndLinkedFullPaymentUseOnlyActivePartsAndRetainPaidAmounts() {
        val parts = listOf(ItemPart(priceCents = 100), ItemPart(priceCents = 250))
        val full = PaymentEntry(type = "全款")
        val paid = PaymentEntry(type = "全款", paid = true, amountCents = 180)
        val a = PurchaseGroup(partIds = listOf(parts[0].id), payments = listOf(full))
        val b = PurchaseGroup(partIds = listOf(parts[1].id), payments = listOf(paid))
        val input = WardrobeItem(parts = parts, pricingMode = "按部件计价", purchaseGroups = listOf(a, b))
        val captured = EditorSnapshot(input, input, a.id, mapOf(full.id to true, paid.id to true))
        assertEquals(EditorTotals(100, 100, 350, true), captured.totals())
        val groups = captured.resolve().purchaseGroups
        assertEquals(100L, groups[0].payments.single().amountCents)
        assertEquals(180L, groups[1].payments.single().amountCents)
    }

    @Test fun standaloneFullAmountUpdatesOnlyIfLinked() {
        val full = PaymentEntry(type = "全款", amountCents = 70)
        val item = WardrobeItem(priceCents = 150, payments = listOf(full))
        fun amount(linked: Boolean) = EditorSnapshot(item, item, null, mapOf(full.id to linked))
            .resolve().payments.single().amountCents
        assertEquals(70L, amount(false))
        assertEquals(150L, amount(true))
    }

    @Test fun partQueryMergesDraftHistoryWithoutDuplicatesOrOtherCategories() {
        val item = WardrobeItem(category = "汉服", parts = listOf(ItemPart(name = "自定上衣")))
        val draft = item.copy(parts = listOf(ItemPart(name = "自定披风")))
        val other = item.copy(category = "小物", parts = listOf(ItemPart(name = "自定发夹")))
        val source = WardrobeState(items = listOf(item, other), drafts = listOf(draft))
        val matches = EditorRules.choices(source, "汉服", listOf("自定上衣", "自定袜子"), "自定")
        assertEquals(listOf("自定上衣", "自定披风", "自定袜子"), matches.flatMap { it.names })
    }

    @Test fun restoredCaptureResolvesStagedAmountsWithoutReplayingEditActions() {
        val item = WardrobeItem(name = "草稿", payments = listOf(
            PaymentEntry(type = "定金", amountCents = 60), PaymentEntry(type = "尾款", amountCents = 140)))
        val bytes = java.io.ByteArrayOutputStream()
        java.io.ObjectOutputStream(bytes).use { it.writeObject(EditorSnapshot(item, item, null, emptyMap())) }
        val restored = java.io.ObjectInputStream(bytes.toByteArray().inputStream()).use { it.readObject() as EditorSnapshot }
        assertEquals(item.copy(priceCents = 200), restored.restore())
    }

    @Test fun groupTransitionsKeepTheOriginalStageAmountsWhenLeavingSplitMode() {
        val source = WardrobeState()
        val item = WardrobeItem(parts = listOf(ItemPart(name = "上衣")), shippingMode = "金额", shippingCents = 12,
            payments = listOf(PaymentEntry(type = "定金", amountCents = 75), PaymentEntry(type = "尾款", amountCents = 120)))
        val split = EditorSnapshot(item, item, null, emptyMap()).change(EditorChange.Enable, source)
        val added = EditorSnapshot(split.item, split.item, split.activeId, emptyMap()).change(EditorChange.Add, source)
        assertEquals(2, added.item.purchaseGroups.size)
        val removed = EditorSnapshot(added.item, added.item, added.activeId, emptyMap()).change(EditorChange.Delete, source)
        assertEquals(split.activeId, removed.activeId)
        val flat = EditorSnapshot(removed.item, removed.item, removed.activeId, emptyMap()).change(EditorChange.Disable, source)
        assertEquals(item.copy(priceCents = 195), flat.item)
        assertNull(flat.activeId)
    }

    @Test fun movingAPartRecalculatesLinkedPaymentsForBothGroupsUsingPartIds() {
        val parts = listOf(ItemPart(name = "上衣", priceCents = 30), ItemPart(name = "上衣", priceCents = 50),
            ItemPart(name = "上衣", priceCents = 70))
        val a = PurchaseGroup(partIds = parts.take(2).map { it.id }, payments = listOf(PaymentEntry(type = "全款", amountCents = 80)))
        val b = PurchaseGroup(partIds = listOf(parts.last().id), payments = listOf(PaymentEntry(type = "全款", amountCents = 70)))
        val item = WardrobeItem(pricingMode = "按部件计价", parts = parts, purchaseGroups = listOf(a, b))
        val selected = EditorSnapshot(item, item, a.id, emptyMap()).change(EditorChange.Select(b.id), WardrobeState())
        val next = EditorSnapshot(item, selected.item, selected.activeId, emptyMap())
            .change(EditorChange.Assign(setOf(parts[1].id, parts[2].id)), WardrobeState())
        assertEquals(listOf(30L, 120L), next.item.purchaseGroups.map { it.payments.single().amountCents })
        assertEquals(b.id, next.activeId)
    }

    @Test fun imageMergeKeepsCoverOrderAndRejectsAttributesOutsideWardrobeType() {
        val wardrobe = Wardrobe(category = "汉服")
        val item = WardrobeItem(wardrobeId = wardrobe.id, name = "原名", category = "其他", photos = listOf("first", "second"))
        val image = EditorChange.Image("crop", "second", "", "红色", null, mapOf("朝代参考" to "宋", "鞋码" to "36"))
        val updated = EditorSnapshot(item, item, null, emptyMap()).change(image, WardrobeState(wardrobes = listOf(wardrobe))).item
        assertEquals(listOf("first", "crop"), updated.photos)
        assertEquals(mapOf("朝代参考" to "宋"), updated.attributes)
        assertEquals("原名", updated.name)
        assertEquals("汉服", updated.category)
        assertEquals("红色", updated.color)
    }

    @Test(expected = IllegalArgumentException::class)
    fun savedItemStillRejectsPaidPaymentWithoutAmount() {
        val item = WardrobeItem(name = "裙子", payments = listOf(PaymentEntry(paid = true)))
        EditorRules.validate(item)
    }
}

class WardrobeScreenRegressionTest {
    private val closet = Wardrobe(name = "春日", category = "汉服")
    private val other = Wardrobe(name = "冬日", category = "汉服")
    private val state = WardrobeState(wardrobes = listOf(closet, other), selectedWardrobeId = closet.id)
    private val filters = WardrobeFilters(null, false, "", "全部状态", "", "", "", "", "", "", "", WardrobeQuery.DEFAULT)

    @Test fun switchingBlocksActionsUntilTheMatchingPageIsVisible() {
        val old = filters.build(state)
        assertTrue(old.canAct(state, closet.id, false))
        assertFalse(old.canAct(state, closet.id, true))
        val latest = state.copy(selectedWardrobeId = other.id)
        assertFalse(old.canAct(latest, closet.id, false))
        assertFalse(old.canAct(latest, other.id, false))
        val page = filters.copy(selectedId = other.id).build(latest)
        assertFalse(page.canAct(latest, closet.id, false))
        assertTrue(page.canAct(latest, other.id, false))
    }

    @Test fun lastWeakTargetMayDisappearBetweenSizeCheckAndIteration() {
        // Model a cleared weak key without relying on the device GC running at an exact instant.
        val collected = object : Set<ImageView> by emptySet() {
            override val size get() = 1
        }
        assertTrue(snapshotTargets(collected).isEmpty())
    }

    @Test fun editedStagedPriceSearchAndCoverProjectionUseTheSameSnapshot() {
        val input = WardrobeItem(name = "套装", wardrobeId = closet.id, size = "M", splitSizing = true,
            parts = listOf(ItemPart(name = "裙子", sizeOverride = "L")), photos = listOf("cover.img"), payments = listOf(
                PaymentEntry(type = "定金", amountCents = 1200), PaymentEntry(type = "尾款", amountCents = 2400)))
        val item = EditorSnapshot(input, input, null, emptyMap()).resolve()
        val snapshot = state.copy(items = listOf(item, item.copy(id = "b", wardrobeId = other.id)))
        val search = filters.copy(query = "裙", minPrice = "36", maxPrice = "36", sizeFilter = "L", partFilter = "裙子")
        val page = search.build(snapshot)
        assertEquals(listOf(item), page.rows)
        assertEquals("cover.img", page.firstPhoto)
        assertEquals("¥36.00", page.total)
        assertEquals(2, search.copy(allItems = true).build(snapshot).rows.size)
        assertTrue(search.copy(maxPrice = "35.99").build(snapshot).rows.isEmpty())
        val hidden = search.build(snapshot.copy(hideAmounts = true))
        assertEquals("金额已隐藏", hidden.labels.single().price)
        assertEquals("••••", hidden.total)
    }

    @Test fun sameCountsDoNotAuthorizeDeletionOfNewerRecordsOrDrafts() {
        val item = WardrobeItem(wardrobeId = closet.id, name = "旧商品")
        val draft = item.copy(id = "draft")
        val snapshot = state.copy(items = listOf(item), drafts = listOf(draft))
        val page = filters.copy(query = "无结果").build(snapshot)
        assertTrue(page.canDelete(closet.id, snapshot))
        assertFalse(page.canDelete(other.id, snapshot))
        assertFalse(page.canDelete(closet.id, snapshot.copy(items = listOf(item.copy(id = "new")))))
        assertFalse(page.canDelete(closet.id, snapshot.copy(drafts = listOf(draft.copy(name = "新草稿")))))
        assertFalse(filters.copy(allItems = true).build(snapshot).canDelete(closet.id, snapshot))
    }

    @Test fun secondDragUsesTheCommittedOrderEvenWhenViewsStillShowTheOldPositions() {
        val items = listOf("a", "b", "c", "d").mapIndexed { i, id -> WardrobeItem(id = id, wardrobeId = closet.id, order = i) }
        val first = state.copy(items = items).reorderedIds(closet.id, "a", "c")
        assertEquals(listOf("b", "c", "a", "d"), first)
        val updated = state.copy(items = items.map { it.copy(order = first.indexOf(it.id)) })
        assertEquals(listOf("d", "b", "c", "a"), updated.reorderedIds(closet.id, "d", "b"))
        assertThrows(IllegalArgumentException::class.java) { updated.reorderedIds(closet.id, "d", "missing") }
    }

    @Test fun largeWardrobeKeepsUnknownPricesLastAndNeverMutatesTheSource() {
        val items = List(2000) { index ->
            WardrobeItem(id = index.toString(), wardrobeId = closet.id, name = "收藏$index",
                priceCents = if (index % 10 == 0) null else index.toLong(), order = index)
        }
        val snapshot = state.copy(items = items)
        val page = filters.copy(sortMode = WardrobeQuery.PRICE_HIGH).build(snapshot)
        assertEquals(2000, page.count)
        assertEquals("1999", page.rows.first().id)
        assertEquals(2000, page.labels.size)
        assertTrue(page.rows.takeLast(200).all { it.priceCents == null })
        assertTrue(page.total.contains("200 条价格待确认"))
        assertEquals("0", snapshot.items.first().id)
    }
}
