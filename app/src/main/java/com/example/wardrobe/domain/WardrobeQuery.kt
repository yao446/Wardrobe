package com.example.wardrobe.domain

import com.example.wardrobe.model.WardrobeItem
import java.time.LocalDateTime

/** 衣柜列表的展示排序与属性匹配；不修改收藏及原始日期。 */
object WardrobeQuery {
    const val DEFAULT = "自定义"
    const val ADDED_NEWEST = "最近添加"
    const val ADDED_OLDEST = "最早添加"
    const val PRICE_LOW = "价格从低到高"
    const val PRICE_HIGH = "价格从高到低"
    const val LISTED_NEWEST = "上架时间新到旧"
    const val LISTED_OLDEST = "上架时间旧到新"

    fun sort(items: List<WardrobeItem>, mode: String): List<WardrobeItem> {
        val ordered = items.sortedBy { it.order }
        return when (mode) {
            ADDED_NEWEST -> ordered.sortedByDescending { it.createdAt }
            ADDED_OLDEST -> ordered.sortedBy { it.createdAt }
            PRICE_LOW -> knownFirst(ordered, false, PaymentCalculator::goodsPrice)
            PRICE_HIGH -> knownFirst(ordered, true, PaymentCalculator::goodsPrice)
            LISTED_NEWEST -> knownFirst(ordered, true, ::releaseMoment)
            LISTED_OLDEST -> knownFirst(ordered, false, ::releaseMoment)
            else -> ordered
        }
    }

    private fun <T : Comparable<T>> knownFirst(
        items: List<WardrobeItem>, descending: Boolean, value: (WardrobeItem) -> T?
    ): List<WardrobeItem> = items.sortedWith { left, right ->
        val a = value(left)
        val b = value(right)
        when {
            a == null && b == null -> 0
            a == null -> 1
            b == null -> -1
            descending -> b.compareTo(a)
            else -> a.compareTo(b)
        }
    }

    fun releaseMoment(item: WardrobeItem): LocalDateTime? =
        ReleaseDate.sortMoment(item.attributes[ReleaseDate.ATTRIBUTE_KEY].orEmpty())

    private fun attributes(item: WardrobeItem, keys: List<String>): List<String> =
        (keys.mapNotNull { item.attributes[it] } +
            item.parts.flatMap { part -> keys.mapNotNull { part.attributes[it] } })
            .filter { it.isNotBlank() }.distinct()

    fun dynastyValues(item: WardrobeItem): List<String> = attributes(item, listOf("朝代参考", "朝代"))

    fun formValues(item: WardrobeItem, wardrobeType: String): List<String> {
        val keys = when (wardrobeType) {
            "汉服", "汉元素" -> listOf("单品形制", "形制")
            "Lolita" -> listOf("类型", "款式")
            "小物" -> listOf("小物类型", "款式")
            "" -> listOf("单品形制", "形制", "类型", "小物类型", "款式")
            else -> listOf("款式", "单品形制", "形制")
        }
        return (attributes(item, keys) + item.parts.map { it.name }).filter { it.isNotBlank() }.distinct()
    }

    fun matchesDynasty(item: WardrobeItem, selected: String): Boolean =
        selected.isBlank() || dynastyValues(item).any { it == selected }

    fun matchesForm(item: WardrobeItem, wardrobeType: String, selected: String): Boolean =
        selected.isBlank() || formValues(item, wardrobeType).any { it.equals(selected, true) }
}
