package com.example.wardrobe

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.wardrobe.data.WardrobeStore
import com.example.wardrobe.model.ItemPart
import com.example.wardrobe.model.PaymentEntry
import com.example.wardrobe.model.PurchaseGroup
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.WardrobeItem
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WardrobeStoreTest {
    private val databases = TestWardrobeDatabases()
    @After fun closeDatabases() = databases.close()

    @Test fun roundTripPreservesPhotosPartsPaymentsDraftsAndPreferences() {
        val context = isolatedContext()
        val store = databases.store(context)
        val wardrobe = Wardrobe(name = "汉服柜", description = "我的收藏", cover = "cover.img")
        store.saveWardrobe(wardrobe)
        val item = WardrobeItem(
            wardrobeId = wardrobe.id, name = "春日套装", category = "汉服", isSet = true, size = "M", status = "待发货",
            pricingMode = "按部件计价", priceCents = 99999L, shippingMode = "待确认", shop = "收藏店铺", brand = "测试品牌",
            platform = "手动记录", link = "https://example.com/item", color = "浅粉", notes = "需要记住的细节", tags = "春日,花",
            attributes = mapOf("朝代" to "宋风", "摆围" to "6米摆"), photos = listOf("front.img", "back.img"),
            parts = listOf(
                ItemPart(name = "上衣", attributes = mapOf("襟式" to "对襟"), priceCents = 10000L),
                ItemPart(name = "裙子", sizeOverride = "L", priceCents = 20000L),
                ItemPart(name = "配件", sizeOverride = "", priceCents = 0L)
            ),
            payments = listOf(
                PaymentEntry(type = "定金", amountCents = 5000L, paid = true, date = "2026-11-10", note = "已记录"),
                PaymentEntry(type = "尾款", amountCents = null)
            ), createdAt = 123456789L
        )
        store.saveItem(item)
        val draft = WardrobeItem(wardrobeId = wardrobe.id, name = "尚未完成", payments = listOf(PaymentEntry(paid = true, amountCents = null)))
        store.saveDraft(draft)
        store.updatePreferences(hideAmounts = true, columns = 2, nickname = "花间衣橱")
        val reloaded = databases.store(context)
        assertEquals(store.state, reloaded.state)
        assertEquals(item, reloaded.state.items.single())
        assertEquals(draft, reloaded.state.drafts.single())
        assertEquals("M", reloaded.state.items.single().parts[0].effectiveSize("M"))
        assertEquals("L", reloaded.state.items.single().parts[1].effectiveSize("M"))
        assertEquals("", reloaded.state.items.single().parts[2].effectiveSize("M"))
    }
    @Test fun wardrobeAndItemOrderSurviveReloadAndEditing() {
        val context = isolatedContext()
        val store = databases.store(context)
        val first = Wardrobe(name = "汉服"); val second = Wardrobe(name = "Lolita")
        store.saveWardrobe(first); store.saveWardrobe(second)
        val a = WardrobeItem(wardrobeId = first.id, name = "A", createdAt = 10L)
        val b = WardrobeItem(wardrobeId = first.id, name = "B", createdAt = 20L)
        val c = WardrobeItem(wardrobeId = first.id, name = "C", createdAt = 30L)
        store.saveItem(a); store.saveItem(b); store.saveItem(c)
        store.reorderWardrobes(listOf(second.id, first.id)); store.reorderItems(first.id, listOf(c.id, a.id, b.id))
        store.saveItem(a.copy(name = "A 已编辑", createdAt = 999L))
        val state = databases.store(context).state
        assertEquals(listOf(second.id, first.id), state.wardrobes.sortedBy { it.order }.map { it.id })
        assertEquals(listOf(c.id, a.id, b.id), state.items.sortedBy { it.order }.map { it.id })
        assertEquals(10L, state.items.single { it.id == a.id }.createdAt)
        assertEquals("A 已编辑", state.items.single { it.id == a.id }.name)
    }
    @Test fun detailChangesAndDeletingThePublishedItemKeepTheDraftUntilPromotion() {
        val context = isolatedContext()
        val store = databases.store(context)
        val first = Wardrobe(name = "甲", category = "汉服")
        val second = Wardrobe(name = "乙", category = "小物")
        store.saveWardrobe(first); store.saveWardrobe(second)
        val item = WardrobeItem(name = "衣服", wardrobeId = first.id)
        val draft = item.copy(notes = "待补尺寸", photos = listOf("pending.img"))
        store.saveItem(item)
        store.saveDraft(draft)
        store.updateItem(item.copy(status = "待发货"))
        val moved = store.state.items.single().copy(wardrobeId = second.id)
        store.updateItem(moved)
        val updatedDraft = draft.copy(status = "待发货", wardrobeId = second.id, category = second.category)
        val reopened = databases.store(context)
        assertEquals(updatedDraft, reopened.state.drafts.single())
        assertTrue(reopened.state.items.single().notes.isEmpty())
        reopened.deleteItem(item.id)
        assertTrue(reopened.state.items.isEmpty())
        assertTrue(runCatching { reopened.updateItem(moved) }.isFailure)
        assertEquals(updatedDraft, databases.store(context).state.drafts.single())
        reopened.saveItem(updatedDraft)
        val published = databases.store(context).state
        assertTrue(published.drafts.isEmpty())
        assertEquals(updatedDraft, published.items.single())
    }

    @Test fun detailChangesRespectIndependentlyEditedWardrobeAndGroupStatuses() {
        val context = isolatedContext()
        val store = databases.store(context)
        val first = Wardrobe(name = "甲", category = "汉服")
        val second = Wardrobe(name = "乙", category = "小物")
        val third = Wardrobe(name = "丙", category = "汉服")
        listOf(first, second, third).forEach(store::saveWardrobe)
        val item = groupedItem(first.id)
        store.saveItem(item)
        val (a, b) = item.purchaseGroups
        val edited = b.copy(status = "待收货", name = "草稿里的分组")
        val draft = item.copy(wardrobeId = third.id, status = "待发货", purchaseGroups = listOf(edited, a))
        store.saveDraft(draft)
        val updated = a.copy(status = "已拥有")
        store.updateItem(item.copy(wardrobeId = second.id, status = "已拥有",
            purchaseGroups = listOf(updated, b.copy(status = "待发货"))))
        val restored = databases.store(context).state
        assertEquals(draft.copy(purchaseGroups = listOf(edited, updated)), restored.drafts.single())
        assertEquals(second.id, restored.items.single().wardrobeId)
    }

    @Test fun promotingDraftRemovesOnlyTheMatchingDraft() {
        val context = isolatedContext(); val store = databases.store(context)
        val wardrobe = Wardrobe(name = "衣柜"); store.saveWardrobe(wardrobe)
        val first = WardrobeItem(wardrobeId = wardrobe.id, name = "草稿一", createdAt = 100L)
        val second = WardrobeItem(wardrobeId = wardrobe.id, name = "草稿二")
        store.saveDraft(first); store.saveDraft(second)
        store.saveItem(first.copy(name = "已保存", createdAt = 999L))
        val state = databases.store(context).state
        assertEquals(listOf(second.id), state.drafts.map { it.id })
        assertEquals(first.id, state.items.single().id)
        assertEquals(100L, state.items.single().createdAt)
    }
    @Test fun movingWardrobeContentsRetainsIdsAndAppendsToTargetOrder() {
        val context = isolatedContext(); val store = databases.store(context)
        val source = Wardrobe(name = "来源"); val target = Wardrobe(name = "目标", category = "汉服")
        store.saveWardrobe(source); store.saveWardrobe(target)
        val existing = WardrobeItem(wardrobeId = target.id, name = "原有物品")
        val moved = WardrobeItem(wardrobeId = source.id, name = "移动物品", photos = listOf("photo.img"))
        val draft = WardrobeItem(wardrobeId = source.id, name = "草稿")
        store.saveItem(existing); store.saveItem(moved); store.saveDraft(draft)
        store.deleteWardrobe(source.id, moveTo = target.id)
        val state = databases.store(context).state
        assertEquals(listOf(target.id), state.wardrobes.map { it.id })
        assertEquals(listOf(existing.id, moved.id), state.items.sortedBy { it.order }.map { it.id })
        assertTrue(state.items.all { it.wardrobeId == target.id })
        assertEquals(moved.photos, state.items.single { it.id == moved.id }.photos)
        assertEquals(target.id, state.drafts.single().wardrobeId)
    }
    @Test fun corruptedFileIsNotSilentlyReplacedWithEmptyState() {
        val context = isolatedContext(); val file = File(context.filesDir, WardrobeStore.FILE_NAME)
        val broken = "{broken json: do not overwrite"; file.writeText(broken)
        try { WardrobeStore(context, null); fail("损坏文件应导致明确的读取错误") }
        catch (_: IOException) { assertEquals(broken, file.readText()) }
    }
    @Test fun failedDiskWriteDoesNotPublishNewMemoryState() {
        val root = newDirectory(); val blocker = File(root, "not-a-directory").apply { writeText("keep") }
        val context = contextFor(File(blocker, "nested")); val store = WardrobeStore(context, null); val before = store.state
        try { store.saveWardrobe(Wardrobe(name = "不能写入")); fail("保存失败必须向调用方报告") }
        catch (_: IOException) { assertEquals(before, store.state); assertEquals("keep", blocker.readText()) }
    }
    @Test fun callerMutableCollectionsCannotChangeSavedState() {
        val context = isolatedContext(); val store = databases.store(context)
        val wardrobe = Wardrobe(name = "衣柜"); store.saveWardrobe(wardrobe)
        val attributes = mutableMapOf("形制" to "长衫"); val photos = mutableListOf("a.img")
        val item = WardrobeItem(wardrobeId = wardrobe.id, name = "衣物", attributes = attributes, photos = photos)
        store.saveItem(item); attributes["形制"] = "修改后的内容"; photos.add("b.img")
        assertEquals("长衫", store.state.items.single().attributes["形制"])
        assertEquals(listOf("a.img"), store.state.items.single().photos)
        assertEquals(store.state, databases.store(context).state)
    }
    @Test fun incompleteReorderingDoesNotLoseItemsOrChangeStoredOrder() {
        val context = isolatedContext(); val store = databases.store(context)
        val wardrobe = Wardrobe(name = "衣柜"); store.saveWardrobe(wardrobe)
        val first = WardrobeItem(wardrobeId = wardrobe.id, name = "第一件")
        val second = WardrobeItem(wardrobeId = wardrobe.id, name = "第二件")
        store.saveItem(first); store.saveItem(second); val before = store.state
        try { store.reorderItems(wardrobe.id, listOf(second.id)); fail("不完整的筛选结果不能覆盖完整顺序") }
        catch (_: IllegalArgumentException) { assertEquals(before, store.state); assertEquals(before, databases.store(context).state) }
    }
    @Test fun groupedPurchasesSurviveDraftPromotionReloadAndWardrobeMove() {
        val context = isolatedContext(); val store = WardrobeStore(context, null)
        val source = Wardrobe(name = "分开购买", category = "汉服")
        val target = Wardrobe(name = "移入衣柜", category = "Lolita")
        store.saveWardrobe(source); store.saveWardrobe(target)
        val item = groupedItem(source.id)
        store.saveDraft(item)
        val file = File(context.filesDir, WardrobeStore.FILE_NAME)
        assertEquals(3, org.json.JSONObject(file.readText()).getInt("version"))
        val reopened = databases.store(context)
        assertEquals(item, reopened.state.drafts.single())
        reopened.saveItem(reopened.state.drafts.single())
        assertTrue(reopened.state.drafts.isEmpty())
        assertEquals(item, databases.store(context).state.items.single())
        val otherDraft = item.copy(id = UUID.randomUUID().toString(), name = "分组草稿")
        reopened.saveDraft(otherDraft)
        reopened.deleteWardrobe(source.id, moveTo = target.id)
        reopened.updatePreferences(hideAmounts = true)
        val moved = databases.store(context).state
        assertEquals(item.copy(wardrobeId = target.id, category = "Lolita"), moved.items.single())
        assertEquals(otherDraft.copy(wardrobeId = target.id, category = "Lolita"), moved.drafts.single())
        assertEquals(3, moved.items.single().parts.count { it.name == "上衣" })
        assertEquals(listOf("S", "M", "L"), moved.items.single().parts.take(3).map { it.sizeOverride })
        assertEquals(3, org.json.JSONObject(file.readText()).getInt("version"))
    }

    @Test fun unfinishedPurchaseGroupsCanBeDraftedButMustBeAssignedBeforeSaving() {
        val context = isolatedContext(); val store = WardrobeStore(context, null)
        val wardrobe = Wardrobe(name = "未完成分组", category = "汉服")
        store.saveWardrobe(wardrobe)
        val complete = groupedItem(wardrobe.id)
        val draft = complete.copy(purchaseGroups = listOf(PurchaseGroup(name = "还没分配",
            payments = listOf(PaymentEntry(type = "定金", paid = true)))))
        store.saveDraft(draft)
        val reopened = databases.store(context)
        assertEquals(draft, reopened.state.drafts.single())
        val file = File(context.filesDir, WardrobeStore.FILE_NAME)
        val before = reopened.state; val bytes = file.readText()
        try { reopened.saveItem(draft); fail("未完成分组不能保存为正式收藏") }
        catch (_: IllegalArgumentException) {
            assertEquals(before, reopened.state); assertEquals(bytes, file.readText())
        }
        reopened.saveItem(draft.copy(purchaseGroups = complete.purchaseGroups))
        assertTrue(reopened.state.drafts.isEmpty())
        assertEquals(complete, databases.store(context).state.items.single())
    }

    @Test fun purchaseGroupCollectionsAreCopiedOnSaveAndSnapshot() {
        val context = isolatedContext(); val store = databases.store(context)
        val wardrobe = Wardrobe(name = "快照隔离", category = "汉服")
        store.saveWardrobe(wardrobe)
        val expected = groupedItem(wardrobe.id)
        val partIds = expected.purchaseGroups.first().partIds.toMutableList()
        val payments = expected.purchaseGroups.first().payments.toMutableList()
        val groups = expected.purchaseGroups.toMutableList()
        groups[0] = groups[0].copy(partIds = partIds, payments = payments)
        store.saveItem(expected.copy(purchaseGroups = groups))
        partIds.clear(); payments.clear(); groups.clear()
        assertEquals(expected, store.state.items.single())
        val returned = store.state.items.single()
        (returned.purchaseGroups.first().partIds as MutableList<String>).clear()
        (returned.purchaseGroups.first().payments as MutableList<PaymentEntry>).clear()
        (returned.purchaseGroups as MutableList<PurchaseGroup>).clear()
        assertEquals(expected, store.state.items.single())
        assertEquals(expected, databases.store(context).state.items.single())
    }

    @Test fun oldVersionsWithoutPurchaseGroupsKeepLegacyRecordsAndDoNotRewriteOnRead() {
        listOf(1, 2).forEach { version ->
            val context = isolatedContext(); val store = WardrobeStore(context, null)
            val wardrobe = Wardrobe(name = "旧衣柜", category = "汉服")
            store.saveWardrobe(wardrobe)
            val item = WardrobeItem(wardrobeId = wardrobe.id, name = "旧商品", priceCents = 12300,
                shippingMode = "包邮", status = "已拥有", payments = listOf(PaymentEntry(type = "全款", amountCents = 12300)))
            val draft = item.copy(id = UUID.randomUUID().toString(), name = "旧草稿")
            store.saveItem(item); store.saveDraft(draft)
            val file = File(context.filesDir, WardrobeStore.FILE_NAME)
            val json = org.json.JSONObject(file.readText())
            assertEquals(2, json.getInt("version"))
            json.put("version", version)
            listOf("items", "drafts").forEach { name ->
                val rows = json.getJSONArray(name)
                for (index in 0 until rows.length()) rows.getJSONObject(index).remove("purchaseGroups")
            }
            val legacy = json.toString(); file.writeText(legacy)
            val reopened = WardrobeStore(context, null)
            assertEquals(item, reopened.state.items.single()); assertEquals(draft, reopened.state.drafts.single())
            assertTrue(reopened.state.items.single().purchaseGroups.isEmpty())
            assertEquals(legacy, file.readText())
            reopened.updatePreferences(nickname = "仍是普通收藏")
            assertEquals(2, org.json.JSONObject(file.readText()).getInt("version"))
        }
    }

    @Test fun invalidPurchaseGroupAssignmentsDoNotReplaceSavedRecordOrFile() {
        val context = isolatedContext(); val store = WardrobeStore(context, null)
        val wardrobe = Wardrobe(name = "组归属校验", category = "汉服")
        store.saveWardrobe(wardrobe)
        val item = groupedItem(wardrobe.id)
        store.saveItem(item)
        val before = store.state
        val file = File(context.filesDir, WardrobeStore.FILE_NAME); val original = file.readText()
        val first = item.purchaseGroups[0]; val second = item.purchaseGroups[1]
        val invalid = listOf(
            listOf(first.copy(partIds = first.partIds.dropLast(1)), second),
            listOf(first, second.copy(partIds = second.partIds + first.partIds.first())),
            listOf(first, second.copy(partIds = listOf("missing-part"))),
            listOf(first, second.copy(id = first.id))
        )
        invalid.forEach { groups ->
            try { store.saveItem(item.copy(purchaseGroups = groups)); fail("不合法分组必须被拒绝") }
            catch (_: IllegalArgumentException) {
                assertEquals(before, store.state); assertEquals(original, file.readText())
            }
        }
        assertEquals(before, databases.store(context).state)
    }

    private fun groupedItem(wardrobeId: String): WardrobeItem {
        val parts = listOf(
            ItemPart(name = "上衣", sizeOverride = "S"),
            ItemPart(name = "上衣", sizeOverride = "M"),
            ItemPart(name = "上衣", sizeOverride = "L"),
            ItemPart(name = "下裙", sizeOverride = "L"),
            ItemPart(name = "大袖衫", sizeOverride = "均码")
        )
        return WardrobeItem(wardrobeId = wardrobeId, name = "分开买的一套", splitSizing = true,
            parts = parts, createdAt = 1234L, photos = listOf("front.img", "back.img"),
            attributes = mapOf("上架日期" to "2022年春季"), purchaseGroups = listOf(
                PurchaseGroup(name = "上衣和下裙", partIds = parts.take(4).map { it.id },
                    status = "待补尾款", priceCents = 40000, shippingMode = "金额", shippingCents = 1000,
                    payments = listOf(PaymentEntry(type = "定金", amountCents = 10000, date = "2026-11"),
                        PaymentEntry(type = "尾款", amountCents = 30000, dueDate = "2027-03"))),
                PurchaseGroup(name = "单买大袖衫", partIds = listOf(parts.last().id),
                    status = "已拥有", priceCents = 10000, shippingMode = "包邮",
                    payments = listOf(PaymentEntry(type = "全款", amountCents = 10000, date = "2026-11-27 10:15")))
            ))
    }

    private fun isolatedContext(): Context = contextFor(newDirectory())
    private fun newDirectory(): File = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
        "wardrobe-test-" + UUID.randomUUID().toString()).apply { check(mkdirs()) }
    private fun contextFor(directory: File): Context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
        override fun getFilesDir(): File = directory
        override fun getApplicationContext(): Context = this
    }
    @Test fun legacyUnpaidDatesBecomePlansWithoutDroppingOriginalText() {
        val context = isolatedContext()
        val store = WardrobeStore(context, null)
        val wardrobe = Wardrobe(name = "日期兼容")
        store.saveWardrobe(wardrobe)
        fun item(name: String, paid: Boolean) = WardrobeItem(
            wardrobeId = wardrobe.id, name = name, priceCents = 10000, shippingMode = "包邮", shippingCents = 0,
            payments = listOf(PaymentEntry(type = "尾款", amountCents = 10000, paid = paid)))
        val monthItem = item("旧版按月", false)
        val invalidItem = item("旧版非标准", false)
        val paidItem = item("旧版已付", true)
        listOf(monthItem, invalidItem, paidItem).forEach { store.saveItem(it) }
        val dates = mapOf(monthItem.id to "2026-12", invalidItem.id to "等店铺通知", paidItem.id to "2026-11-05")
        val file = File(context.filesDir, WardrobeStore.FILE_NAME)
        val json = org.json.JSONObject(file.readText())
        json.put("version", 1); json.remove("selectedWardrobeId")
        val wardrobes = json.getJSONArray("wardrobes")
        for (i in 0 until wardrobes.length()) {
            wardrobes.getJSONObject(i).remove("background"); wardrobes.getJSONObject(i).remove("createdAt")
        }
        val items = json.getJSONArray("items")
        for (i in 0 until items.length()) {
            val saved = items.getJSONObject(i)
            val payment = saved.getJSONArray("payments").getJSONObject(0)
            payment.remove("dueDate"); payment.put("date", dates.getValue(saved.getString("id")))
        }
        file.writeText(json.toString())
        val reopened = databases.store(context)
        val month = reopened.state.items.first { it.id == monthItem.id }.payments.single()
        val invalid = reopened.state.items.first { it.id == invalidItem.id }.payments.single()
        val paid = reopened.state.items.first { it.id == paidItem.id }.payments.single()
        assertEquals("2026-12", month.dueDate); assertEquals("2026-12", month.date)
        assertEquals("等店铺通知", invalid.dueDate); assertEquals("等店铺通知", invalid.date)
        assertEquals("", paid.dueDate); assertEquals("2026-11-05", paid.date)
    }

    @Test fun explicitEmptyPlanDoesNotFallBackToUnpaidDate() {
        val context = isolatedContext()
        val store = WardrobeStore(context, null)
        val wardrobe = Wardrobe(name = "明确待定")
        store.saveWardrobe(wardrobe)
        val item = WardrobeItem(wardrobeId = wardrobe.id, name = "已清空日期",
            payments = listOf(PaymentEntry(type = "尾款", paid = false, date = "2026-12", dueDate = "")))
        store.saveItem(item)
        val json = org.json.JSONObject(File(context.filesDir, WardrobeStore.FILE_NAME).readText())
        assertEquals(2, json.getInt("version"))
        val payment = json.getJSONArray("items").getJSONObject(0).getJSONArray("payments").getJSONObject(0)
        assertTrue(payment.has("dueDate")); assertEquals("", payment.getString("dueDate"))
        val restored = databases.store(context).state.items.single().payments.single()
        assertEquals("", restored.dueDate); assertEquals("2026-12", restored.date)
    }

    @Test fun paymentPlanSurvivesDraftAndPaidRoundTrips() {
        val context = isolatedContext()
        val store = databases.store(context)
        val wardrobe = Wardrobe(name = "计划与实际分开")
        store.saveWardrobe(wardrobe)
        val draft = WardrobeItem(wardrobeId = wardrobe.id, name = "保留日期", priceCents = 10000,
            shippingMode = "包邮", shippingCents = 0,
            payments = listOf(PaymentEntry(type = "尾款", amountCents = 10000, dueDate = "2026-12")))
        store.saveDraft(draft)
        val reopened = databases.store(context)
        val restored = reopened.state.drafts.single()
        assertEquals("2026-12", restored.payments.single().dueDate); assertEquals("", restored.payments.single().date)
        reopened.saveItem(restored.copy(payments = listOf(restored.payments.single().copy(paid = true, date = "2026-12-06"))))
        val saved = databases.store(context).state.items.single().payments.single()
        assertTrue(saved.paid); assertEquals("2026-12", saved.dueDate); assertEquals("2026-12-06", saved.date)
    }

    @Test fun wardrobeBackgroundCreationTimeAndSelectionSurviveReload() {
        val context = isolatedContext()
        val store = databases.store(context)
        val first = Wardrobe(name = "汉服", category = "汉服", cover = "cover.img", background = "background-a.img", createdAt = 1700000000000L)
        val second = Wardrobe(name = "Lolita", background = "background-b.img", createdAt = 1710000000000L)
        store.saveWardrobe(first); store.saveWardrobe(second); store.selectWardrobe(second.id)
        val reopened = databases.store(context)
        assertEquals(first, reopened.state.wardrobes.first { it.id == first.id })
        assertEquals(second.copy(order = 1), reopened.state.wardrobes.first { it.id == second.id })
        assertEquals(second.id, reopened.state.selectedWardrobeId)
        reopened.saveWardrobe(first.copy(name = "我的汉服", createdAt = 1800000000000L, background = null))
        val after = databases.store(context)
        val edited = after.state.wardrobes.first { it.id == first.id }
        assertEquals(first.createdAt, edited.createdAt); assertEquals("cover.img", edited.cover); assertNull(edited.background)
        assertEquals(second.id, after.state.selectedWardrobeId)
        after.deleteWardrobe(second.id, moveTo = first.id)
        assertEquals(first.id, databases.store(context).state.selectedWardrobeId)
    }

    @Test fun legacyWardrobeMetadataDoesNotChangeExistingItemCreationTime() {
        val context = isolatedContext()
        val store = WardrobeStore(context, null)
        val wardrobe = Wardrobe(name = "旧衣柜", background = "old.img", createdAt = 1700000000000L)
        store.saveWardrobe(wardrobe); store.selectWardrobe(wardrobe.id)
        val item = WardrobeItem(wardrobeId = wardrobe.id, name = "旧物品", createdAt = 1600000000000L)
        store.saveItem(item)
        val file = File(context.filesDir, WardrobeStore.FILE_NAME)
        val json = org.json.JSONObject(file.readText())
        json.put("version", 1); json.remove("selectedWardrobeId")
        val old = json.getJSONArray("wardrobes").getJSONObject(0)
        old.remove("background"); old.remove("createdAt")
        file.writeText(json.toString())
        val reopened = databases.store(context)
        val restored = reopened.state.wardrobes.single()
        assertNull(restored.createdAt); assertNull(restored.background); assertNull(reopened.state.selectedWardrobeId)
        assertEquals(item.createdAt, reopened.state.items.single().createdAt)
        reopened.saveWardrobe(restored.copy(description = "补充说明"))
        val after = databases.store(context)
        assertNull(after.state.wardrobes.single().createdAt); assertEquals(item.createdAt, after.state.items.single().createdAt)
    }

    @Test fun splitSizingOffSurvivesSaveAndKeepsHiddenSizesAndDrafts() {
        val context = isolatedContext()
        val store = databases.store(context)
        val wardrobe = Wardrobe(name = "分码")
        store.saveWardrobe(wardrobe)
        val original = WardrobeItem(wardrobeId = wardrobe.id, name = "套装", isSet = true, size = "M",
            splitSizing = true, priceCents = 30000, shippingMode = "包邮",
            parts = listOf(ItemPart(name = "上衣"), ItemPart(name = "裙子", sizeOverride = "L", attributes = mapOf("摆围" to "6"))))
        store.saveItem(original.copy(splitSizing = false))
        store.saveDraft(original.copy(id = "draft-split", splitSizing = false))
        val reopened = databases.store(context)
        val closed = reopened.state.items.single()
        assertFalse(closed.splitSizing); assertEquals(original.parts, closed.parts)
        assertEquals("M", closed.effectivePartSize(closed.parts[1]))
        assertFalse(reopened.state.drafts.single().splitSizing)
        assertEquals(original.parts, reopened.state.drafts.single().parts)
        reopened.saveItem(closed.copy(splitSizing = true))
        val restored = databases.store(context).state.items.single()
        assertTrue(restored.splitSizing); assertEquals("L", restored.effectivePartSize(restored.parts[1]))
    }
    @Test fun legacyMissingSplitFlagIsInferredWithoutRewritingData() {
        listOf<Pair<String?, Boolean>>(null to false, "" to true, "L" to true).forEach { (override, enabled) ->
            val context = isolatedContext()
            val store = WardrobeStore(context, null)
            val wardrobe = Wardrobe(name = "旧衣柜")
            store.saveWardrobe(wardrobe)
            val item = WardrobeItem(wardrobeId = wardrobe.id, name = "旧套装", size = "M", isSet = true,
                parts = listOf(ItemPart(name = "裙子", sizeOverride = override)))
            store.saveItem(item)
            val file = File(context.filesDir, WardrobeStore.FILE_NAME)
            val json = org.json.JSONObject(file.readText())
            json.getJSONArray("items").getJSONObject(0).remove("splitSizing")
            val oldText = json.toString(); file.writeText(oldText)
            val restored = databases.store(context).state.items.single()
            assertEquals(enabled, restored.splitSizing)
            assertEquals(item.parts, restored.parts); assertEquals(oldText, file.readText())
        }
    }
    @Test fun legacyComponentPricingSurvivesSplitFlagRoundTrip() {
        val context = isolatedContext()
        val store = databases.store(context)
        val wardrobe = Wardrobe(name = "旧套装")
        store.saveWardrobe(wardrobe)
        val item = WardrobeItem(wardrobeId = wardrobe.id, name = "原部件价", isSet = true, size = "M",
            splitSizing = true, pricingMode = "按部件计价", priceCents = 999999, shippingMode = "包邮",
            parts = listOf(ItemPart(name = "上衣", priceCents = 10000), ItemPart(name = "裙子", sizeOverride = "L", priceCents = 20000)))
        val before = com.example.wardrobe.domain.PaymentCalculator.calculate(item)
        store.saveItem(item.copy(splitSizing = false))
        val restored = databases.store(context).state.items.single()
        assertFalse(restored.splitSizing); assertEquals("按部件计价", restored.pricingMode)
        assertEquals(item.priceCents, restored.priceCents); assertEquals(item.parts, restored.parts)
        assertEquals(before, com.example.wardrobe.domain.PaymentCalculator.calculate(restored))
    }


    @Test fun independentPricingAndSizingSwitchesSurviveRoundTrip() {
        val context = isolatedContext()
        val store = databases.store(context)
        val wardrobe = Wardrobe(name = "开关组合")
        store.saveWardrobe(wardrobe)
        val originals = mutableListOf<WardrobeItem>()
        for (mode in listOf("整套计价", "按部件计价")) for (split in listOf(false, true)) {
            val item = WardrobeItem(wardrobeId = wardrobe.id, name = "组合 " + originals.size,
                isSet = true, size = "M", priceCents = 50000L, pricingMode = mode, splitSizing = split,
                shippingMode = "包邮", parts = listOf(ItemPart(name = "上衣", priceCents = 10000L),
                    ItemPart(name = "裙子", sizeOverride = "L", priceCents = 20000L)))
            originals.add(item); store.saveItem(item)
        }
        val restored = databases.store(context).state
        assertEquals(4, restored.items.size)
        originals.forEach { expected ->
            val actual = restored.items.single { it.id == expected.id }
            assertEquals(expected.pricingMode, actual.pricingMode)
            assertEquals(expected.splitSizing, actual.splitSizing)
            assertEquals(expected.priceCents, actual.priceCents)
            assertEquals(expected.size, actual.size)
            assertEquals(expected.parts, actual.parts)
            val goods = if (expected.pricingMode == "按部件计价") 30000L else 50000L
            assertEquals(goods, com.example.wardrobe.domain.PaymentCalculator.goodsPrice(actual) ?: -1L)
            assertEquals(if (expected.splitSizing) "L" else "M", actual.effectivePartSize(actual.parts[1]))
        }
    }

    @Test fun customFeeNamesAndMinuteDatesSurviveDraftAndItemRoundTrips() {
        val context = isolatedContext(); val store = databases.store(context)
        val wardrobe = Wardrobe(name = "日期和费用"); store.saveWardrobe(wardrobe)
        val item = WardrobeItem(wardrobeId = wardrobe.id, name = "自定义费用", status = "待补尾款",
            priceCents = 60000L, shippingMode = "包邮", payments = listOf(
                PaymentEntry(type = "定金", amountCents = 10000L, date = "2026-11-16 09:05", dueDate = "2026-11"),
                PaymentEntry(type = "尾款", amountCents = 50000L, dueDate = "2026-12-01 15:30"),
                PaymentEntry(type = "其他费用", amountCents = 500L, label = "改衣费", note = "原备注")))
        store.saveDraft(item)
        val reopened = databases.store(context)
        assertEquals(item.payments, reopened.state.drafts.single().payments)
        reopened.saveItem(reopened.state.drafts.single())
        val saved = databases.store(context).state.items.single()
        assertEquals(item.payments, saved.payments); assertTrue(saved.payments.none { it.paid })
        assertEquals("改衣费", saved.payments.last().displayName)
    }
    @Test fun missingPaymentLabelDefaultsWithoutRewritingLegacyFile() {
        val context = isolatedContext(); val store = WardrobeStore(context, null)
        val wardrobe = Wardrobe(name = "旧费用"); store.saveWardrobe(wardrobe)
        val item = WardrobeItem(wardrobeId = wardrobe.id, name = "历史记录", status = "旧记录",
            payments = listOf(PaymentEntry(type = "其他费用", amountCents = 500L, paid = true, note = "保留备注")))
        store.saveItem(item)
        val file = File(context.filesDir, WardrobeStore.FILE_NAME)
        val json = org.json.JSONObject(file.readText())
        json.getJSONArray("items").getJSONObject(0).getJSONArray("payments").getJSONObject(0).remove("label")
        val original = json.toString(); file.writeText(original)
        val restored = databases.store(context).state.items.single().payments.single()
        assertEquals("", restored.label); assertEquals("其他费用", restored.displayName)
        assertTrue(restored.paid); assertEquals("保留备注", restored.note)
        assertEquals(original, file.readText())
    }

    @Test fun wardrobeCategorySurvivesCreateEditAndUnrelatedUpdates() {
        val context = isolatedContext(); val store = databases.store(context)
        val original = Wardrobe(name = "春日", category = "自定义收藏", description = "备注",
            cover = "cover.img", background = "background.img", createdAt = 123456L)
        store.saveWardrobe(original)
        val reopened = databases.store(context)
        assertEquals(original, reopened.state.wardrobes.single())
        reopened.saveWardrobe(reopened.state.wardrobes.single().copy(name = "春日衣柜", category = "汉服"))
        reopened.updatePreferences(hideAmounts = true)
        val edited = databases.store(context).state.wardrobes.single()
        assertEquals("汉服", edited.category); assertEquals("春日衣柜", edited.name)
        assertEquals(original.cover, edited.cover); assertEquals(original.background, edited.background)
        assertEquals(original.createdAt, edited.createdAt); assertEquals(original.description, edited.description)
        assertEquals(original.order, edited.order)
    }

    @Test fun typedWardrobesAffectOnlyExplicitlySavedItemsAndDrafts() {
        val context = isolatedContext(); val store = databases.store(context)
        val wardrobe = Wardrobe(name = "按柜类型", category = "汉服")
        store.saveWardrobe(wardrobe)
        val first = WardrobeItem(wardrobeId = wardrobe.id, name = "第一件", category = "")
        val untouched = WardrobeItem(wardrobeId = wardrobe.id, name = "保留历史", category = "其他")
        store.saveItem(first); store.saveItem(untouched)
        assertTrue(store.state.items.all { it.category == "汉服" })
        store.saveWardrobe(wardrobe.copy(category = "Lolita"))
        store.updatePreferences(hideAmounts = true)
        val beforeSave = databases.store(context)
        assertTrue(beforeSave.state.items.all { it.category == "汉服" })
        beforeSave.saveItem(beforeSave.state.items.first { it.id == first.id }.copy(name = "已编辑", category = "娃娃"))
        val draft = WardrobeItem(wardrobeId = wardrobe.id, name = "草稿", category = "汉服",
            attributes = mapOf("上架日期" to "2026-11"))
        beforeSave.saveDraft(draft)
        val saved = databases.store(context).state
        assertEquals("Lolita", saved.items.first { it.id == first.id }.category)
        assertEquals("汉服", saved.items.first { it.id == untouched.id }.category)
        assertEquals("Lolita", saved.drafts.single().category)
        assertEquals(draft.attributes, saved.drafts.single().attributes)
    }

    @Test fun legacyWardrobeTypesDoNotTriggerReclassificationOnReadOrSameCabinetSave() {
        listOf("", "混装", "旧自定义").forEach { legacyType ->
            val context = isolatedContext(); val store = WardrobeStore(context, null)
            val wardrobe = Wardrobe(name = "旧衣柜", category = legacyType)
            store.saveWardrobe(wardrobe)
            val item = WardrobeItem(wardrobeId = wardrobe.id, name = "旧物品", category = "历史类型",
                attributes = mapOf("上架日期" to "2026-11-01", "旧属性" to "保留"))
            store.saveItem(item)
            val file = File(context.filesDir, WardrobeStore.FILE_NAME)
            val original = file.readText()
            val reloaded = databases.store(context)
            assertEquals(original, file.readText())
            assertEquals(item, reloaded.state.items.single())
            reloaded.saveItem(item.copy(notes = "仅编辑备注"))
            assertEquals("历史类型", databases.store(context).state.items.single().category)
            assertEquals(item.attributes, databases.store(context).state.items.single().attributes)
        }
    }

    @Test fun movingIntoAnUnclassifiedWardrobeLeavesItemsDraftsAndFileUntouched() {
        listOf("", "混装", "旧自定义").forEach { invalidType ->
            val context = isolatedContext(); val store = WardrobeStore(context, null)
            val source = Wardrobe(name = "来源", category = "汉服")
            val target = Wardrobe(name = "未分类目标", category = invalidType)
            store.saveWardrobe(source); store.saveWardrobe(target)
            val item = WardrobeItem(wardrobeId = source.id, name = "物品")
            val draft = WardrobeItem(wardrobeId = source.id, name = "草稿")
            store.saveItem(item); store.saveDraft(draft)
            val before = store.state
            val file = File(context.filesDir, WardrobeStore.FILE_NAME)
            val original = file.readText()
            fun rejects(action: () -> Unit) {
                try { action(); fail("未设置有效衣柜类型应拒绝迁移") }
                catch (error: IllegalArgumentException) { assertTrue(error.message.orEmpty().contains("类型")) }
                assertEquals(before, store.state); assertEquals(original, file.readText())
            }
            rejects { store.saveItem(item.copy(wardrobeId = target.id)) }
            rejects { store.saveItem(draft.copy(wardrobeId = target.id)) }
            rejects { store.deleteWardrobe(source.id, moveTo = target.id) }
        }
    }

    @Test fun deletingWardrobeMigratesOnlyItsRecordsAndPreservesAllOtherFields() {
        val context = isolatedContext(); val store = databases.store(context)
        val source = Wardrobe(name = "来源", category = "汉服")
        val target = Wardrobe(name = "目标", category = "Lolita")
        val unrelatedWardrobe = Wardrobe(name = "另一柜", category = "汉服")
        listOf(source, target, unrelatedWardrobe).forEach(store::saveWardrobe)
        val existing = WardrobeItem(wardrobeId = target.id, name = "已有")
        val moved = WardrobeItem(wardrobeId = source.id, name = "移动套装", category = "汉服", isSet = true,
            size = "M", splitSizing = true, pricingMode = "按部件计价", shippingMode = "包邮",
            attributes = mapOf("上架日期" to "2026-11-16 09:30", "朝代参考" to "宋制"),
            photos = listOf("front.img", "back.img"), notes = "保留备注", createdAt = 1234L,
            parts = listOf(ItemPart(name = "上衣", priceCents = 10000L, sizeOverride = "M"),
                ItemPart(name = "裙子", priceCents = 20000L, sizeOverride = "L")),
            payments = listOf(PaymentEntry(type = "定金", amountCents = 5000L, dueDate = "2026-11")))
        val draft = moved.copy(id = UUID.randomUUID().toString(), name = "迁移草稿")
        val unrelated = WardrobeItem(wardrobeId = unrelatedWardrobe.id, name = "不涉及")
        store.saveItem(existing); store.saveItem(moved); store.saveDraft(draft); store.saveItem(unrelated)
        store.saveWardrobe(unrelatedWardrobe.copy(category = "娃娃"))
        val untouched = store.state.items.single { it.id == unrelated.id }
        store.deleteWardrobe(source.id, moveTo = target.id)
        val reloaded = databases.store(context).state
        assertEquals(moved.copy(wardrobeId = target.id, category = "Lolita", order = 1),
            reloaded.items.single { it.id == moved.id })
        assertEquals(draft.copy(wardrobeId = target.id, category = "Lolita"), reloaded.drafts.single())
        assertEquals(untouched, reloaded.items.single { it.id == unrelated.id })
    }

    @Test fun releaseDatePrecisionSurvivesDraftMovePreferenceChangesAndCanBeCleared() {
        listOf("", "2026-11", "2026-11-16", "2026-11-16 13:45").forEach { release ->
            val context = isolatedContext(); val store = databases.store(context)
            val source = Wardrobe(name = "上架日期", category = "汉服")
            val target = Wardrobe(name = "移入", category = "Lolita")
            store.saveWardrobe(source); store.saveWardrobe(target)
            val attributes = mapOf("材质" to "棉") +
                if (release.isEmpty()) emptyMap() else mapOf("上架日期" to release)
            val original = WardrobeItem(wardrobeId = source.id, name = "日期记录", attributes = attributes,
                createdAt = 5678L, photos = listOf("cover.img"), notes = "日期只是选填")
            store.saveDraft(original)
            val restored = databases.store(context)
            assertEquals(attributes, restored.state.drafts.single().attributes)
            restored.saveItem(restored.state.drafts.single())
            val recorded = restored.state.items.single()
            restored.saveItem(recorded.copy(wardrobeId = target.id))
            restored.updatePreferences(hideAmounts = true)
            val moved = databases.store(context).state.items.single()
            assertEquals("Lolita", moved.category); assertEquals(attributes, moved.attributes)
            assertEquals(original.createdAt, moved.createdAt); assertEquals(original.photos, moved.photos)
            assertEquals(original.notes, moved.notes)
            restored.saveItem(moved.copy(attributes = moved.attributes - "上架日期"))
            val cleared = databases.store(context).state.items.single()
            assertFalse(cleared.attributes.containsKey("上架日期"))
            assertEquals("棉", cleared.attributes["材质"])
        }
    }

    @Test fun legacyMissingWardrobeCategoryRemainsEmptyWithoutRewritingFile() {
        val context = isolatedContext(); val store = WardrobeStore(context, null)
        val wardrobe = Wardrobe(name = "名字不能推断分类", category = "汉服")
        store.saveWardrobe(wardrobe)
        store.updatePreferences(columns = 3)
        val file = File(context.filesDir, WardrobeStore.FILE_NAME)
        val json = org.json.JSONObject(file.readText())
        json.getJSONArray("wardrobes").getJSONObject(0).remove("category")
        val previous = json.toString(); file.writeText(previous)
        val reopened = databases.store(context)
        assertEquals("", reopened.state.wardrobes.single().category)
        assertEquals(3, reopened.state.columns)
        assertEquals(previous, file.readText())
    }
}
