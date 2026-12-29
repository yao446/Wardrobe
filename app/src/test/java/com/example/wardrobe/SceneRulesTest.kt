package com.example.wardrobe

import com.example.wardrobe.domain.SceneRules
import com.example.wardrobe.domain.SceneRules.Zone
import com.example.wardrobe.model.ItemPart
import com.example.wardrobe.model.PurchaseGroup
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.WardrobeState
import com.example.wardrobe.ui.SceneMatte
import org.junit.Assert.*
import org.junit.Test

class SceneRulesTest {
    private val first = Wardrobe(id = "A", name = "主柜", order = 1)
    private val second = Wardrobe(id = "B", name = "副柜", order = 2)
    private val other = Wardrobe(id = "C", name = "小物柜", order = 3)
    private val state = WardrobeState(wardrobes = listOf(other, second, first), selectedWardrobeId = "B")

    private fun item(id: String, category: String, wardrobe: String = "B", form: String = "") =
        WardrobeItem(id = id, wardrobeId = wardrobe, category = category, name = id,
            attributes = if (form.isBlank()) emptyMap() else mapOf("款式" to form))

    private fun SceneRules.Page.ids(zone: Zone) = rows.getValue(zone).map { it.id }

    @Test fun noWardrobesOrEmptyWardrobeHasSixEmptyZones() {
        val missing = SceneRules.build(WardrobeState(items = listOf(item("1", "汉服"))), "B", mapOf(Zone.HAIR to "A"))
        assertNull(missing.mainId)
        assertTrue(missing.sources.isEmpty())
        assertEquals(Zone.entries.toSet(), missing.rows.keys)
        assertTrue(missing.rows.values.all { it.isEmpty() })
        val empty = SceneRules.build(state.copy(items = listOf(item("1", "汉服", "A"))))
        assertEquals("B", empty.mainId)
        assertEquals(listOf(first, second, other), empty.wardrobes)
        assertEquals(Zone.entries.associateWith { "B" }, empty.sources)
        assertTrue(empty.rows.values.all { it.isEmpty() })
    }

    @Test fun categoriesAreDisjointAndUnknownItemsRemainVisible() {
        val items = listOf(item("衫", "汉服"), item("裙", "汉元素"), item("洋装", "Lolita"), item("内", "内搭"),
            item("鞋", "绣花鞋"), item("鞋2", "Lo鞋"), item("娃", "娃娃"), item("包", "玩偶包"),
            item("头", "小物", form = "发饰"), item("袜", "小物", form = "长筒袜"),
            item("饰", "小物", form = "胸针"), item("未知", "自定义"))
        val page = SceneRules.build(state.copy(items = items))
        assertEquals(listOf("衫", "裙", "洋装", "内"), page.ids(Zone.RAIL))
        assertEquals(listOf("鞋", "鞋2"), page.ids(Zone.SHOES))
        assertEquals(listOf("娃", "包"), page.ids(Zone.DOLLS))
        assertEquals(listOf("头"), page.ids(Zone.HAIR))
        assertEquals(listOf("袜"), page.ids(Zone.SOCKS))
        assertEquals(listOf("饰", "未知"), page.ids(Zone.ACCESSORIES))
        assertEquals(items.size, page.rows.values.sumOf { it.size })
    }

    @Test fun specificFormsSeparateAccessoriesButASetHangsOnlyOnce() {
        val page = SceneRules.build(state.copy(items = listOf(
            item("套装", "Lolita").copy(isSet = true, parts = listOf(ItemPart(name = "KC"),
                ItemPart(name = "JSK"), ItemPart(name = "袜子"))),
            item("头饰", "Lolita").copy(attributes = mapOf("类型" to "kc")),
            item("帽", "小物").copy(attributes = mapOf("小物类型" to "BNT")),
            item("袜", "Lolita").copy(parts = listOf(ItemPart(name = "袜子"))),
            item("娃衣", "娃用配件", form = "娃衣"), item("娃鞋", "娃用配件", form = "娃鞋"),
            item("假发", "娃用配件", form = "假发"), item("眼", "娃用配件", form = "眼珠"))))
        assertEquals(listOf("套装", "娃衣"), page.ids(Zone.RAIL))
        assertEquals(listOf("头饰", "帽", "假发"), page.ids(Zone.HAIR))
        assertEquals(listOf("袜"), page.ids(Zone.SOCKS))
        assertEquals(listOf("娃鞋"), page.ids(Zone.SHOES))
        assertEquals(listOf("眼"), page.ids(Zone.ACCESSORIES))
        assertEquals(8, page.rows.values.sumOf { it.size })
    }

    @Test fun onlyDedicatedImportedTypeLinesServeAsFallback() {
        val page = SceneRules.build(state.copy(items = listOf(
            item("a", "Lolita").copy(notes = "随便写写\n 微店类型：Lolita-BNT \r\n微店明细（已按单价计入）：定金：50"),
            item("b", "汉服").copy(notes = "微店类型：袜子"),
            item("c", "汉服").copy(notes = "搭配发饰，备注含微店类型：KC"),
            item("d", "Lolita", form = "OP").copy(notes = "微店类型：KC"))))
        assertEquals(listOf("a"), page.ids(Zone.HAIR))
        assertEquals(listOf("b"), page.ids(Zone.SOCKS))
        assertEquals(listOf("c", "d"), page.ids(Zone.RAIL))
        assertFalse(page.rows.getValue(Zone.HAIR).single().detail.contains("定金"))
    }

    @Test fun selectedSourcesNeverLeakOtherZonesAndSurviveMainChanges() {
        val source = state.copy(items = listOf(
            item("a", "汉服", "A"), item("b", "汉服"), item("鞋A", "绣花鞋", "A"),
            item("鞋B", "Lo鞋"), item("鞋C", "Lo鞋", "C"), item("夹", "小物", "C", "边夹"),
            item("袜", "小物", "C", "袜子")))
        val pinned = mapOf(Zone.RAIL to "C", Zone.HAIR to "C", Zone.SHOES to "A")
        val firstPage = SceneRules.build(source, "A", pinned)
        assertEquals(listOf("a"), firstPage.ids(Zone.RAIL))
        assertEquals(listOf("鞋A"), firstPage.ids(Zone.SHOES))
        assertEquals(listOf("夹"), firstPage.ids(Zone.HAIR))
        assertTrue(firstPage.ids(Zone.SOCKS).isEmpty())
        val next = SceneRules.build(source, "B", pinned)
        assertEquals(listOf("b"), next.ids(Zone.RAIL))
        assertEquals(listOf("鞋A"), next.ids(Zone.SHOES))
        assertEquals(listOf("夹"), next.ids(Zone.HAIR))
        assertTrue(next.ids(Zone.SOCKS).isEmpty())
        val follow = SceneRules.build(source, "B", pinned - Zone.SHOES)
        assertEquals(listOf("鞋B"), follow.ids(Zone.SHOES))
        assertEquals("B", source.selectedWardrobeId)
    }

    @Test fun missingSelectionsFallBackWithoutBorrowingItemsFromAnotherWardrobe() {
        val page = SceneRules.build(state, "gone", mapOf(Zone.DOLLS to "gone", Zone.SOCKS to "A"))
        assertEquals("B", page.mainId)
        assertEquals("B", page.sources[Zone.DOLLS])
        assertEquals("A", page.sources[Zone.SOCKS])
        val fallback = SceneRules.build(state.copy(selectedWardrobeId = "gone"))
        assertEquals("A", fallback.mainId)
        assertEquals(Zone.entries.associateWith { "A" }, fallback.sources)
    }

    @Test fun draftsAndCancellationsAreExcludedWhileAllOtherStatusesFollowManualOrder() {
        val base = item("衫", "汉服")
        val page = SceneRules.build(state.copy(items = listOf(
            base.copy(id = "f", status = "已拥有", order = 5),
            base.copy(id = "b", status = "待补尾款", order = 2),
            base.copy(id = "c", status = "待发货", order = 3),
            base.copy(id = "a", status = "待入定", order = 1),
            base.copy(id = "d", status = "待收货", order = 3),
            base.copy(id = "x", status = "已取消"), base.copy(id = "y", status = "取消")),
            drafts = listOf(base, base.copy(id = "a", name = "编辑中的草稿"))))
        assertEquals(listOf("a", "b", "c", "d", "f"), page.ids(Zone.RAIL))
        assertEquals("衫", page.rows.getValue(Zone.RAIL).first().name)
    }

    @Test fun photosSizesAndGoodsPricesUseSavedDataAndRespectAmountPrivacy() {
        val plain = item("未填", "内搭")
        val grouped = item("一套", "汉服").copy(photos = listOf("", "cover", "second"), splitSizing = true,
            isSet = true, size = "M", parts = listOf(ItemPart(id = "p", name = "上衣"),
                ItemPart(id = "q", name = "裙", sizeOverride = "L")),
            purchaseGroups = listOf(PurchaseGroup(partIds = listOf("p"), priceCents = 100),
                PurchaseGroup(partIds = listOf("q"), priceCents = 250)))
        val source = state.copy(items = listOf(plain, grouped))
        val rows = SceneRules.build(source).rows.getValue(Zone.RAIL)
        assertEquals("价格未记录", rows[0].price)
        assertNull(rows[0].photo)
        assertEquals("cover", rows[1].photo)
        assertTrue(rows[1].detail.contains("M / L"))
        assertEquals("¥3.50", rows[1].price)
        val hidden = SceneRules.build(source.copy(hideAmounts = true)).rows.getValue(Zone.RAIL)
        assertTrue(hidden.all { it.price == "金额已隐藏" })
        assertFalse(hidden.toString().contains("3.50"))
    }

    @Test fun snapRoundsTheNearestSlotAndClampsBothFlingDirections() {
        assertEquals(0, SceneRules.snap(3f, 10f, 0))
        assertEquals(0, SceneRules.snap(3f, 10f, 1))
        assertEquals(0, SceneRules.snap(-2f, 0f, 9))
        assertEquals(8, SceneRules.snap(18f, 0f, 9))
        assertEquals(2, SceneRules.snap(2.49f, 0f, 8))
        assertEquals(3, SceneRules.snap(2.5f, 0f, 8))
        assertEquals(15, SceneRules.snap(10f, 500f, 30))
        assertEquals(5, SceneRules.snap(10f, -500f, 30))
        assertEquals(0, SceneRules.snap(1f, -80f, 30))
        assertEquals(29, SceneRules.snap(28f, 80f, 30))
        assertEquals(0, SceneRules.snap(Float.NaN, 0f, 2))
    }

    private fun blockOnWhite(color: Int) = IntArray(12 * 12) { index ->
        if (index % 12 in 3..8 && index / 12 in 3..8) color else 0xffffffff.toInt()
    }

    @Test fun matteClearsOnlyConnectedBackgroundAndPreservesAnEnclosedWhitePatch() {
        val pixels = blockOnWhite(0xff932052.toInt())
        pixels[5 * 12 + 6] = 0xffffffff.toInt()
        val expected = pixels.copyOf()
        assertTrue(SceneMatte.remove(pixels, 12, 12))
        pixels.indices.forEach { i ->
            if (i % 12 in 3..8 && i / 12 in 3..8) assertEquals(expected[i], pixels[i])
            else assertEquals(0, pixels[i])
        }
    }

    @Test fun matteRejectsAComplexBorderWithoutTouchingTheOriginal() {
        val pixels = blockOnWhite(0xff932052.toInt())
        for (x in 0 until 12) pixels[x] = 0xff123456.toInt()
        val before = pixels.copyOf()
        assertFalse(SceneMatte.remove(pixels, 12, 12))
        assertArrayEquals(before, pixels)
    }

    @Test fun matteRefusesTransparentInputAndWhiteClothingWithLowContrast() {
        val transparent = blockOnWhite(0xff932052.toInt()).apply { this[0] = 0 }
        for (pixels in listOf(transparent, blockOnWhite(0xfff3f3f3.toInt()))) {
            val before = pixels.copyOf()
            assertFalse(SceneMatte.remove(pixels, 12, 12))
            assertArrayEquals(before, pixels)
        }
    }
}
