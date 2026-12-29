package com.example.wardrobe.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.example.wardrobe.data.AppExecutors
import com.example.wardrobe.data.CategoryCatalog
import com.example.wardrobe.data.DataViewModel
import com.example.wardrobe.data.Event
import com.example.wardrobe.data.ImageStore
import com.example.wardrobe.data.LatestTask
import com.example.wardrobe.data.WardrobeStore
import com.example.wardrobe.domain.PaymentCalculator
import com.example.wardrobe.domain.PurchaseGroups
import com.example.wardrobe.domain.WardrobeQuery
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.WardrobeState
import java.math.BigDecimal
import java.math.BigInteger

data class WardrobeFilters(
    val selectedId: String?, val allItems: Boolean, val query: String, val statusFilter: String,
    val dynastyFilter: String, val formFilter: String, val sizeFilter: String, val styleFilter: String,
    val partFilter: String, val minPrice: String, val maxPrice: String, val sortMode: String
) {
    fun build(snapshot: WardrobeState): WardrobePage {
        val wardrobes = snapshot.wardrobes.sortedBy { it.order }
        val closet = wardrobes.find { it.id == (selectedId ?: snapshot.selectedWardrobeId) } ?: wardrobes.firstOrNull()
        val type = if (allItems) "" else closet?.category.orEmpty()
        val supportsDynasty = type.isBlank() || type == "汉服" || type == "汉元素"
        val effectiveDynasty = if (supportsDynasty) dynastyFilter else ""
        val baseItems = snapshot.items.filter { allItems || it.wardrobeId == closet?.id }
        val prices = baseItems.associate { it.id to PaymentCalculator.goodsPrice(it) }
        val minimum = runCatching { PaymentCalculator.parseCents(minPrice) }.getOrNull()
        val maximum = runCatching { PaymentCalculator.parseCents(maxPrice) }.getOrNull()
        val parts = partFilter.split(Regex("[,，、\\s]+")).filter { it.isNotBlank() }
        val filtered = baseItems.filter { row ->
            val searchable = if (query.isBlank()) "" else listOf(row.name, row.category, row.shop, row.brand, row.notes, row.tags, row.color, if (row.splitSizing) "" else row.size,
                row.attributes.values.joinToString(" "), row.parts.joinToString(" ") { it.name + " " + row.effectivePartSize(it) + " " + it.attributes.values.joinToString(" ") }).joinToString(" ")
            val price = prices[row.id]
            (query.isBlank() || searchable.contains(query, true)) &&
                (PurchaseGroups.matchesStatus(row, statusFilter) || row.purchaseGroups.isEmpty() &&
                    statusFilter == "待补尾款" && PaymentCalculator.calculate(row).paymentStatus == statusFilter) &&
                WardrobeQuery.matchesDynasty(row, effectiveDynasty) &&
                WardrobeQuery.matchesForm(row, type, formFilter) &&
                (sizeFilter.isBlank() || !row.splitSizing && row.size.equals(sizeFilter.trim(), true) || row.parts.any { row.effectivePartSize(it).equals(sizeFilter.trim(), true) }) &&
                (styleFilter.isBlank() || (row.attributes.values + row.parts.flatMap { it.attributes.values }).any { it.contains(styleFilter.trim(), true) }) &&
                parts.all { word -> row.parts.any { it.name.contains(word, true) } } &&
                (minimum == null || price != null && price >= minimum) && (maximum == null || price != null && price <= maximum)
        }
        val rows = WardrobeQuery.sort(filtered, sortMode)
        val labels = rows.map { row ->
            val price = if (snapshot.hideAmounts) "金额已隐藏"
                else prices[row.id]?.let { PaymentCalculator.format(it) } ?: "价格未记录"
            CardLabel(price, PurchaseGroups.effectiveStatus(row))
        }
        val builtIn = when (type) {
            "Lolita" -> CategoryCatalog.lolitaTypes + CategoryCatalog.partsFor(type)
            "小物" -> CategoryCatalog.accessoryTypes
            "" -> CategoryCatalog.parts + CategoryCatalog.accessoryTypes
            else -> CategoryCatalog.partsFor(type)
        }
        val forms = (builtIn + baseItems.flatMap { WardrobeQuery.formValues(it, type) }).distinct()
        val dynasties = (CategoryCatalog.dynasties + baseItems.flatMap(WardrobeQuery::dynastyValues)).distinct()
        val firstPhoto = baseItems.asSequence().filter { it.wardrobeId == closet?.id && it.photos.isNotEmpty() }
            .minByOrNull { it.order }?.photos?.firstOrNull()
        return WardrobePage(snapshot, this, wardrobes, closet, type, supportsDynasty, forms, dynasties,
            baseItems.size, totalLabel(prices.values, snapshot.hideAmounts), firstPhoto,
            snapshot.drafts.count { it.wardrobeId == closet?.id }, rows, labels,
            if (allItems) wardrobes.associate { it.id to it.name } else emptyMap(), snapshot.hideAmounts)
    }

    private fun totalLabel(prices: Collection<Long?>, hidden: Boolean): String {
        val unknown = prices.count { it == null }
        val cents = prices.fold(BigInteger.ZERO) { acc, p -> if (p == null) acc else acc.add(BigInteger.valueOf(p)) }
        val value = if (hidden) "••••" else "¥" + BigDecimal(cents, 2).toPlainString()
        return value + if (unknown > 0) "（另有 $unknown 条价格待确认）" else ""
    }

}

data class CardLabel(val price: String, val status: String)

class WardrobePage(
    val source: WardrobeState, val filters: WardrobeFilters, val wardrobes: List<Wardrobe>, val closet: Wardrobe?,
    val type: String, val supportsDynasty: Boolean, val forms: List<String>, val dynasties: List<String>,
    val count: Int, val total: String, val firstPhoto: String?, val draftCount: Int,
    val rows: List<WardrobeItem>, val labels: List<CardLabel>, val wardrobeNames: Map<String, String>,
    val hideAmounts: Boolean
) {
    internal fun canAct(latest: WardrobeState?, selectedId: String?, selecting: Boolean): Boolean =
        !selecting && source === latest && closet?.id == selectedId

    fun canDelete(id: String, latest: WardrobeState): Boolean =
        !filters.allItems && closet?.id == id && latest.wardrobes.find { it.id == id } == closet &&
            latest.items.filter { it.wardrobeId == id } == source.items.filter { it.wardrobeId == id } &&
            latest.drafts.filter { it.wardrobeId == id } == source.drafts.filter { it.wardrobeId == id }
}

internal fun WardrobeState.reorderedIds(wardrobeId: String?, dragged: String, target: String): List<String> {
    val ids = if (wardrobeId == null) wardrobes.sortedBy { it.order }.map { it.id }.toMutableList()
        else items.filter { it.wardrobeId == wardrobeId }.sortedBy { it.order }.map { it.id }.toMutableList()
    val from = ids.indexOf(dragged)
    val to = ids.indexOf(target)
    require(from >= 0 && to >= 0) { "列表内容已变化，请重新排序" }
    ids.add(to, ids.removeAt(from))
    return ids
}

internal fun WardrobeStore.selectDefaultIfMissing() {
    // A different screen may already have committed its selection on this queue.
    val latest = state
    if (latest.wardrobes.none { it.id == latest.selectedWardrobeId }) {
        latest.wardrobes.minByOrNull { it.order }?.let { selectWardrobe(it.id) }
    }
}

class WardrobeViewModel(application: Application) : DataViewModel(application) {
    private val computation = LatestTask<Result<WardrobePage>>()
    private val pages = MutableLiveData<WardrobePage>()
    val page: LiveData<WardrobePage> = pages
    private val messages = MutableLiveData<Event<String>>()
    val errors: LiveData<Event<String>> = messages
    private val choices = MutableLiveData<Event<String>>()
    val selection: LiveData<Event<String>> = choices
    private var selectionVersion = 0L
    var selecting = false
        private set
    private val imports = mutableMapOf<Pair<String, Boolean>, Long>()
    private var sequence = 0L

    fun refresh(filters: WardrobeFilters) {
        val snapshot = updates.value ?: return
        computation.submit({ runCatching { filters.build(snapshot) } }) { result ->
            if (updates.value === snapshot) result.onSuccess { page ->
                pages.value = page
                if (!selecting && page.closet != null && filters.selectedId == snapshot.selectedWardrobeId &&
                    page.closet.id != snapshot.selectedWardrobeId) change { selectDefaultIfMissing() }
            }.onFailure(::report)
        }
    }

    fun select(id: String, reset: Boolean = true) {
        val version = ++selectionVersion
        selecting = true
        write({ selectWardrobe(id) }) { result ->
            if (selectionVersion == version) {
                selecting = false
                result.onSuccess { if (reset) choices.value = Event(id) }.onFailure(::report)
            }
        }
    }

    private fun report(error: Throwable) {
        messages.value = Event(error.message ?: "保存失败，原有数据已保留")
    }

    private fun change(block: WardrobeStore.() -> Unit) {
        write(block) { it.onFailure(::report) }
    }

    fun reorder(wardrobeId: String?, dragged: String, target: String) {
        if (dragged == target) return
        change {
            val ids = state.reorderedIds(wardrobeId, dragged, target)
            if (wardrobeId == null) reorderWardrobes(ids) else reorderItems(wardrobeId, ids)
        }
    }

    fun delete(page: WardrobePage, id: String, target: String? = null) {
        write({
            require(page.canDelete(id, state)) { "衣柜内容已变化，请重新确认" }
            deleteWardrobe(id, moveTo = target, deleteContents = target == null)
        }) { result ->
            result.onSuccess { choices.value = Event(state.selectedWardrobeId.orEmpty()) }.onFailure(::report)
        }
    }

    fun changeImage(id: String, background: Boolean, uri: Uri?) {
        val key = id to background
        val token = ++sequence
        imports[key] = token
        if (uri == null) {
            imports.remove(key)
            saveImage(id, background, null)
            return
        }
        val app = getApplication<Application>()
        AppExecutors.images.execute {
            val result = runCatching { ImageStore(app).importImage(uri) }
            AppExecutors.main.execute {
                if (imports[key] == token) {
                    imports.remove(key)
                    result.onSuccess { saveImage(id, background, it) }.onFailure(::report)
                }
            }
        }
    }

    private fun saveImage(id: String, background: Boolean, name: String?) = change {
        val wardrobe = requireNotNull(state.wardrobes.find { it.id == id }) { "衣柜已不存在" }
        saveWardrobe(if (background) wardrobe.copy(background = name) else wardrobe.copy(cover = name))
    }

    override fun onCleared() {
        computation.cancel()
        imports.clear()
        super.onCleared()
    }
}
