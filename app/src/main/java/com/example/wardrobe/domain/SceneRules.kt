package com.example.wardrobe.domain

import com.example.wardrobe.data.CategoryCatalog
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.WardrobeState
import kotlin.math.roundToInt

internal object SceneRules {
    enum class Zone { RAIL, SHOES, DOLLS, HAIR, ACCESSORIES, SOCKS }
    data class Piece(val id: String, val name: String, val photo: String?, val detail: String, val price: String)
    data class Page(val wardrobes: List<Wardrobe>, val mainId: String?, val sources: Map<Zone, String>,
        val rows: Map<Zone, List<Piece>>)

    private val accessories = CategoryCatalog.accessoryTypes.toSet() +
        setOf("披帛", "腰带", "云肩", "霞帔", "眼珠", "配饰", "饰品", "小物", "娃用配件")
    private val clothingCategories = setOf("汉服", "汉元素", "LOLITA", "内搭")
    private val clothing = (CategoryCatalog.hanfuForms + CategoryCatalog.partsFor("Lolita") +
        CategoryCatalog.partsFor("内搭") + clothingCategories + "娃衣").toSet() - accessories
    private val hair = listOf("发饰", "头饰", "发夹", "发带", "发箍", "发簪", "发冠", "发圈", "边夹", "假发", "头纱", "帽子")
    private val dolls = setOf("娃娃", "玩偶包", "玩偶", "娃头", "娃体", "BJD", "MJD")
    private val formsSeparator = Regex("""[+＋、，,/／|·:：（）()\s-]+""")

    fun build(snapshot: WardrobeState, mainId: String? = null, overrides: Map<Zone, String> = emptyMap()): Page {
        val wardrobes = snapshot.wardrobes.sortedBy { it.order }
        val ids = wardrobes.mapTo(hashSetOf()) { it.id }
        val main = mainId?.takeIf { it in ids } ?: snapshot.selectedWardrobeId?.takeIf { it in ids }
            ?: wardrobes.firstOrNull()?.id
        val rows = Zone.entries.associateWith { mutableListOf<Piece>() }
        if (main == null) return Page(wardrobes, null, emptyMap(), rows)
        val sources = Zone.entries.associateWith { zone ->
            overrides[zone]?.takeIf { zone != Zone.RAIL && it in ids } ?: main
        }
        val selected = sources.values.toSet()
        val items = snapshot.items.filter { it.wardrobeId in selected }
        WardrobeQuery.sort(items, WardrobeQuery.DEFAULT).forEach { item ->
            val status = PurchaseGroups.effectiveStatus(item)
            if (status == "取消" || status == "已取消") return@forEach
            val forms = WardrobeQuery.formValues(item, "").map { it.trim() }.filter { it != "其他" }
            val zone = classify(item, forms)
            if (sources[zone] == item.wardrobeId) {
                rows.getValue(zone).add(piece(item, forms.firstOrNull(), snapshot.hideAmounts))
            }
        }
        return Page(wardrobes, main, sources, rows)
    }

    private fun kind(value: String): Zone? {
        val type = value.trim().uppercase()
        return when {
            type in clothing || type.endsWith("裙") || type.endsWith("衫") -> Zone.RAIL
            type.contains("袜") -> Zone.SOCKS
            type.contains("鞋") || type.contains("靴") -> Zone.SHOES
            type == "KC" || type == "BNT" || hair.any { type.contains(it) } -> Zone.HAIR
            type in dolls -> Zone.DOLLS
            type in accessories && type != "其他" -> Zone.ACCESSORIES
            else -> null
        }
    }

    private fun classify(item: WardrobeItem, forms: List<String>): Zone {
        val category = kind(item.category)
        if (category == Zone.SHOES || category == Zone.DOLLS) return category
        // Only the importer's own type line is metadata. Never scan ordinary notes or payment text.
        fun zonesFor(values: List<String>) = values.flatMap { it.split(formsSeparator) }
            .filterNot { it.uppercase() in clothingCategories }.mapNotNull(::kind)
        val zones = zonesFor(forms).ifEmpty {
            val imported = item.notes.lineSequence().map { it.trim() }.filter { it.startsWith("微店类型：") }
                .map { it.removePrefix("微店类型：") }.toList()
            zonesFor(imported)
        }
        // A set with clothing and matching accessories is still one hanging piece.
        if (Zone.RAIL in zones) return Zone.RAIL
        return zones.firstOrNull { it != Zone.ACCESSORIES } ?: zones.firstOrNull() ?: category ?: Zone.ACCESSORIES
    }

    private fun piece(item: WardrobeItem, form: String?, hidden: Boolean): Piece {
        val size = if (item.splitSizing && item.parts.isNotEmpty()) {
            item.parts.mapNotNull { part ->
                item.effectivePartSize(part).trim().takeIf { it.isNotEmpty() }
            }.distinct().joinToString(" / ", limit = 2, truncated = "…")
        } else item.size.trim().ifBlank { item.attributes["鞋码"].orEmpty().trim() }
        val detail = listOfNotNull(item.category, form, size).filter { it.isNotBlank() }.distinct().joinToString(" · ")
        val price = if (hidden) "金额已隐藏" else try {
            PaymentCalculator.goodsPrice(item)?.let { PaymentCalculator.format(it) } ?: "价格未记录"
        } catch (_: IllegalArgumentException) { "金额超出范围" }
        return Piece(item.id, item.name.ifBlank { "未命名收藏" }, item.photos.firstOrNull { it.isNotBlank() }, detail, price)
    }

    // A short fling projects 180 ms of travel, capped at five slots in either direction.
    fun snap(position: Float, velocity: Float, count: Int): Int {
        if (count <= 1 || position.isNaN()) return 0
        val last = count - 1
        val carry = if (velocity.isFinite()) (velocity * 0.18f).coerceIn(-5f, 5f) else 0f
        return (position.coerceIn(0f, last.toFloat()) + carry).roundToInt().coerceIn(0, last)
    }
}
