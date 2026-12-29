package com.example.wardrobe

import com.example.wardrobe.domain.WardrobeQuery
import com.example.wardrobe.model.ItemPart
import com.example.wardrobe.model.WardrobeItem
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class WardrobeQueryTest {
    private fun item(id: String, order: Int, price: Long? = null, added: Long = 1L, listed: String = "") =
        WardrobeItem(id = id, order = order, priceCents = price, createdAt = added,
            attributes = mapOf("上架日期" to listed))

    private fun ids(rows: List<WardrobeItem>, mode: String) = WardrobeQuery.sort(rows, mode).map { it.id }

    @Test fun defaultRetainsManualOrderAndStableTies() {
        val rows = listOf(item("b", 2), item("a", 0), item("c", 2))
        assertEquals(listOf("a", "b", "c"), ids(rows, WardrobeQuery.DEFAULT))
        assertEquals(listOf("a", "b", "c"), ids(rows, "旧排序名称"))
    }

    @Test fun addedTimeSupportsBothDirectionsAndManualOrderForTies() {
        val rows = listOf(item("b", 2, added = 20), item("a", 1, added = 20), item("old", 0, added = 10))
        assertEquals(listOf("a", "b", "old"), ids(rows, WardrobeQuery.ADDED_NEWEST))
        assertEquals(listOf("old", "a", "b"), ids(rows, WardrobeQuery.ADDED_OLDEST))
    }

    @Test fun pricePutsUnknownLastInBothDirectionsAndUsesPartsPrice() {
        val parts = item("parts", 1).copy(pricingMode = "按部件计价",
            parts = listOf(ItemPart(name = "上衣", priceCents = 100), ItemPart(name = "裙", priceCents = 200)))
        val rows = listOf(item("unknown", 0), parts, item("free", 2, 0), item("high", 3, 500))
        assertEquals(listOf("free", "parts", "high", "unknown"), ids(rows, WardrobeQuery.PRICE_LOW))
        assertEquals(listOf("high", "parts", "free", "unknown"), ids(rows, WardrobeQuery.PRICE_HIGH))
    }

    @Test fun listedTimeSupportsMonthDayMinuteAndUnknownLast() {
        val rows = listOf(item("invalid", 0, listed = "2026-13"), item("unknown", 1),
            item("month", 2, listed = "2026-05"), item("day", 3, listed = "2026-05-02"),
            item("minute", 4, listed = "2026-05-02 12:30"))
        assertEquals(listOf("month", "day", "minute", "invalid", "unknown"), ids(rows, WardrobeQuery.LISTED_OLDEST))
        assertEquals(listOf("minute", "day", "month", "invalid", "unknown"), ids(rows, WardrobeQuery.LISTED_NEWEST))
        assertEquals("2026-13", rows.first().attributes["上架日期"])
        assertEquals(LocalDateTime.of(2026, 5, 1, 0, 0), WardrobeQuery.releaseMoment(rows[2]))
    }

    @Test fun equalListedMomentsKeepManualOrderForBothDirections() {
        val rows = listOf(item("day", 2, listed = "2026-05-01"),
            item("month", 0, listed = "2026-05"), item("minute", 1, listed = "2026-05-01 00:00"))
        assertEquals(listOf("month", "minute", "day"), ids(rows, WardrobeQuery.LISTED_NEWEST))
        assertEquals(listOf("month", "minute", "day"), ids(rows, WardrobeQuery.LISTED_OLDEST))
    }

    @Test fun listedTimeMixesYearsSeasonsAndCalendarDatesWithoutRewritingAttributes() {
        val rows = listOf(item("unknown", 0), item("invalid", 1, listed = "2022春夏"),
            item("autumn2020", 2, listed = "2020秋季"), item("year2020", 3, listed = "2020"),
            item("year2022", 4, listed = "2022年"), item("january", 5, listed = "2022-01-15"),
            item("spring", 6, listed = "2022年春季"), item("may", 7, listed = "2022-05"),
            item("summer", 8, listed = "2022夏季"), item("autumn", 9, listed = "2022秋季"),
            item("winter", 10, listed = "2022冬季"), item("minute", 11, listed = "2022-12-01 10:00"))
        val original = rows.map { it.attributes.toMap() }
        assertEquals(listOf("year2020", "autumn2020", "year2022", "january", "spring", "may",
            "summer", "autumn", "winter", "minute", "unknown", "invalid"), ids(rows, WardrobeQuery.LISTED_OLDEST))
        assertEquals(listOf("minute", "winter", "autumn", "summer", "may", "spring", "january",
            "year2022", "autumn2020", "year2020", "unknown", "invalid"), ids(rows, WardrobeQuery.LISTED_NEWEST))
        assertEquals(original, rows.map { it.attributes })
    }

    @Test fun coarseAndExactDatesWithEqualAnchorsRetainManualOrder() {
        val spring = listOf(item("day", 3, listed = "2022-03-01"),
            item("season", 0, listed = "2022春季"), item("month", 2, listed = "2022-03"),
            item("minute", 1, listed = "2022-03-01 00:00"))
        val year = listOf(item("year", 1, listed = "2022"), item("january", 0, listed = "2022-01"))
        listOf(WardrobeQuery.LISTED_NEWEST, WardrobeQuery.LISTED_OLDEST).forEach { mode ->
            assertEquals(listOf("season", "minute", "month", "day"), ids(spring, mode))
            assertEquals(listOf("january", "year"), ids(year, mode))
        }
    }

    @Test fun restoredLegacySortModeNamesStillSortReleaseYears() {
        val rows = listOf(item("new", 0, listed = "2022"), item("old", 1, listed = "2020"))
        assertEquals(listOf("old", "new"), ids(rows, "上架时间旧到新"))
        assertEquals(listOf("new", "old"), ids(rows, "上架时间新到旧"))
    }

    @Test fun dynastyReadsCurrentAndLegacyAttributesFromItemAndParts() {
        val row = WardrobeItem(attributes = mapOf("朝代" to "唐制"),
            parts = listOf(ItemPart(attributes = mapOf("朝代参考" to "宋制"))))
        assertTrue(WardrobeQuery.matchesDynasty(row, "唐制"))
        assertTrue(WardrobeQuery.matchesDynasty(row, "宋制"))
        assertFalse(WardrobeQuery.matchesDynasty(row, "明制"))
        assertTrue(WardrobeQuery.matchesDynasty(row, ""))
    }

    @Test fun formMatchesCompositionRegardlessOfHistoricItemCategory() {
        val row = WardrobeItem(category = "其他", attributes = mapOf("形制" to "长衫"),
            parts = listOf(ItemPart(name = "马面裙"), ItemPart(attributes = mapOf("单品形制" to "短袄"))))
        assertTrue(WardrobeQuery.matchesForm(row, "汉服", "马面裙"))
        assertTrue(WardrobeQuery.matchesForm(row, "汉服", "长衫"))
        assertTrue(WardrobeQuery.matchesForm(row, "汉服", "短袄"))
        assertFalse(WardrobeQuery.matchesForm(row, "汉服", "JSK"))
    }

    @Test fun stylesUseWardrobeSpecificFieldsAndSupportCaseInsensitiveMatches() {
        val row = WardrobeItem(attributes = mapOf("类型" to "JSK", "小物类型" to "KC", "款式" to "自定义"),
            parts = listOf(ItemPart(name = "衬衫")))
        assertTrue(WardrobeQuery.matchesForm(row, "Lolita", "jsk"))
        assertTrue(WardrobeQuery.matchesForm(row, "小物", "kc"))
        assertTrue(WardrobeQuery.matchesForm(row, "Lolita", "衬衫"))
        assertFalse(WardrobeQuery.matchesForm(row, "汉服", "JSK"))
        assertTrue(WardrobeQuery.matchesForm(row, "", "JSK"))
        assertTrue(WardrobeQuery.matchesForm(row, "其他", ""))
    }
}
