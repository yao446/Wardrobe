package com.example.wardrobe

import com.example.wardrobe.model.ItemPart
import com.example.wardrobe.model.PurchaseGroup
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.WardrobeState
import com.example.wardrobe.viewmodel.MyViewModel
import org.junit.Assert.*
import org.junit.Test

class MyViewModelTest {
    private val wardrobe = Wardrobe(name = "汉服")
    private val item = WardrobeItem(wardrobeId = wardrobe.id, name = "长衫", shop = "春水", size = "M")

    private fun overview(state: WardrobeState) = MyViewModel.overview(state, 17)

    @Test fun profileDefaultsKeepTheOriginalWardrobeMotto() {
        assertEquals("我的衣橱", MyViewModel.nicknameText("　 "))
        assertEquals("每一件喜欢，都值得被好好记住。", MyViewModel.signatureText(" \n "))
    }

    @Test fun profileTextPreservesEmojiAndInternalSpacing() {
        assertEquals("桃桃 🎀", MyViewModel.nicknameText(" 桃桃 🎀  "))
        assertEquals("一件裙子  一个故事", MyViewModel.signatureText(" 一件裙子  一个故事 "))
    }

    @Test fun emptyPageKeepsAllFourActionsAndNoPreviews() {
        val page = overview(WardrobeState())
        assertEquals(listOf("待入定", "待发货", "待收货", "待补尾款"), page.todos.keys.toList())
        assertEquals(page.todos.mapValues { 0 }, page.statuses)
        assertTrue(page.shops.isEmpty())
        assertTrue(page.gallery.isEmpty())
        assertFalse(page.canShuffle)
    }

    @Test fun purchaseGroupsCountOncePerMatchingActionAcrossWardrobes() {
        val second = Wardrobe(name = "裙子")
        val grouped = item.copy(photos = listOf("a"), purchaseGroups = listOf(
            PurchaseGroup(status = "待发货"), PurchaseGroup(status = "待收货"),
            PurchaseGroup(status = "待发货"), PurchaseGroup(status = "已拥有")))
        val other = item.copy(id = "b", wardrobeId = second.id, status = "待发货")
        val page = overview(WardrobeState(wardrobes = listOf(wardrobe, second),
            items = listOf(grouped, other, item.copy(id = "c", status = "待补尾款"))))
        assertEquals(3, page.itemCount)
        assertEquals(0, page.owned)
        assertTrue(page.gallery.isEmpty())
        assertEquals(listOf(grouped.id, other.id), page.todos.getValue("待发货").map { it.id })
        assertEquals(listOf(grouped.id), page.todos.getValue("待收货").map { it.id })
        assertEquals(listOf(0, 2, 1, 1), page.statuses.values.toList())
        assertEquals(page.todos.mapValues { it.value.size }, page.statuses)
    }

    @Test fun pendingGroupRemainsVisibleAlongsideLegacyCancelledGroup() {
        for (cancelled in listOf("已取消", "取消")) {
            val mixed = item.copy(purchaseGroups = listOf(
                PurchaseGroup(status = cancelled), PurchaseGroup(status = "待收货")))
            val page = overview(WardrobeState(items = listOf(mixed)))
            assertEquals(1, page.statuses.getValue("待收货"))
            assertEquals(mixed.id, page.todos.getValue("待收货").single().id)
            assertEquals(0, page.itemCount)
            assertTrue(page.shops.isEmpty())
        }
    }

    @Test fun shopsUseTrimmedNamesAndKeepDraftAndCancelledRecordsOut() {
        val draft = item.copy(id = "d", status = "已拥有", photos = listOf("draft"))
        val page = overview(WardrobeState(wardrobes = listOf(wardrobe), items = listOf(
            item.copy(id = "a", shop = "云间"), item, item.copy(id = "b", shop = " 春水 "),
            item.copy(id = "c", shop = " ", brand = "品牌"), item.copy(id = "e", status = "已取消"),
            item.copy(id = "f", status = "取消")), drafts = listOf(draft)))
        assertEquals(listOf("春水", "云间"), page.shops.keys.toList())
        assertEquals(listOf(item.id, "b"), page.shops.getValue("春水").map { it.id })
        assertEquals(4, page.itemCount)
        assertEquals(4, page.statuses.getValue("待入定"))
        assertSame(draft, page.drafts.single().original)
        assertTrue(page.gallery.isEmpty())
    }

    @Test fun sizesRespectInheritedOverridesAndExplicitBlanks() {
        val split = item.copy(id = "s", splitSizing = true, isSet = true, parts = listOf(
            ItemPart(name = "上衣"), ItemPart(name = "裙子", sizeOverride = "L"),
            ItemPart(name = "配件", sizeOverride = "")))
        val page = overview(WardrobeState(wardrobes = listOf(wardrobe), items = listOf(
            item, split, item.copy(id = "blank", size = " "), split.copy(id = "uniform", splitSizing = false))))
        assertEquals(listOf("汉服 · M", "汉服 · 上衣 M · 裙子 L", "汉服", "汉服 · M"),
            page.shops.getValue("春水").map { it.detail })
    }

    @Test fun previewsRequireFullyOwnedItemsWithPhotos() {
        val owned = item.copy(status = "已拥有")
        val grouped = item.copy(id = "g", photos = listOf("", "cover", "second"),
            purchaseGroups = listOf(PurchaseGroup(status = "已拥有"), PurchaseGroup(status = "已拥有")))
        val page = overview(WardrobeState(items = listOf(owned, grouped,
            owned.copy(id = "blank", photos = listOf(" ")), item.copy(id = "pending", photos = listOf("p")))))
        assertEquals(3, page.owned)
        assertEquals("cover", page.gallery.single().photo)
        assertEquals(grouped.id, page.gallery.single().id)
        assertFalse(page.canShuffle)
    }

    @Test fun previewsCycleWithMinimumOverlapAndSurvivePreferenceChanges() {
        for (count in 3..8) {
            val state = WardrobeState(items = List(count) { index ->
                item.copy(id = "$index", photos = listOf("photo$index"), status = "已拥有")
            })
            val page = overview(state)
            assertEquals(count > 3, page.canShuffle)
            assertEquals(3, page.gallery.distinctBy { it.id }.size)
            val next = page.copy(start = page.nextStart(page.start))
            assertEquals(minOf(6, count), (page.gallery + next.gallery).distinctBy { it.id }.size)
            val changed = overview(state.copy(nickname = "秋", hideAmounts = true)).copy(start = next.start)
            assertTrue(changed.hidden)
            assertEquals("秋", changed.nickname)
            assertEquals(next.gallery, changed.gallery)
        }
    }
}
