package com.example.wardrobe.viewmodel

import android.app.Application
import androidx.lifecycle.LiveData
import androidx.lifecycle.MediatorLiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.SavedStateHandle
import com.example.wardrobe.data.CategoryCatalog
import com.example.wardrobe.data.DataViewModel
import com.example.wardrobe.data.Event
import com.example.wardrobe.data.LatestTask
import com.example.wardrobe.data.WardrobeStore
import com.example.wardrobe.domain.PaymentCalculator
import com.example.wardrobe.domain.PurchaseGroups
import com.example.wardrobe.domain.ReleaseDate
import com.example.wardrobe.domain.TailPlanCalculator
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.PaymentEntry
import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.WardrobeState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ItemDetailViewModel(application: Application, saved: SavedStateHandle) : DataViewModel(application) {
    data class Purchase(val id: String?, val name: String, val status: String, val mode: String,
        val prices: List<Pair<String, String>>, val remaining: String)
    data class Part(val name: String, val purchase: String?, val size: String, val price: String?)
    data class Payment(val entry: PaymentEntry, val amount: String, val paid: Boolean)
    data class Detail(val item: WardrobeItem, val wardrobe: String, val choices: List<Wardrobe>,
        val choiceNames: Array<String>, val payments: List<Payment>,
        val overallStatus: String, val price: String, val purchases: List<Purchase>, val parts: List<Part>,
        val release: String, val created: String, val attributes: Map<String, String>,
        val partAttributes: List<Pair<String, Map<String, String>>>)
    data class Page(val source: WardrobeState, val detail: Detail?)
    data class Notice(val message: String? = null, val deletedFrom: String? = null, val failed: Boolean = false)

    private val id = saved.get<String>(ITEM_ID)
    private val task = LatestTask<Page>()
    private val mutablePage = MediatorLiveData<Page>()
    val page: LiveData<Page> = mutablePage
    private val mutableNotices = MutableLiveData<Event<Notice>>()
    val notices: LiveData<Event<Notice>> = mutableNotices
    private var saving = false

    init {
        mutablePage.addSource(updates) { snapshot ->
            task.submit({ Page(snapshot, detail(snapshot)) }) {
                if (updates.value === snapshot) mutablePage.value = it
            }
        }
    }

    internal fun canAct(detail: Detail): Boolean {
        val current = page.value ?: return false
        return !saving && current.source === updates.value && current.detail === detail
    }

    private fun detail(snapshot: WardrobeState): Detail? {
        val item = snapshot.items.firstOrNull { it.id == id } ?: return null
        val wardrobe = snapshot.wardrobes.firstOrNull { it.id == item.wardrobeId }?.name ?: "衣柜不存在"
        val choices = snapshot.wardrobes.filter { it.id != item.wardrobeId }.sortedBy { it.order }
        val hidden = snapshot.hideAmounts
        val groupsByPart = mutableMapOf<String, String>()
        val purchases = if (item.purchaseGroups.isEmpty()) listOf(purchase(item, null, "", hidden))
            else item.purchaseGroups.mapIndexed { index, group ->
                val name = group.name.ifBlank { "第 ${index + 1} 笔" }
                group.partIds.forEach { groupsByPart[it] = name }
                purchase(PurchaseGroups.asItem(item, group), group.id, name, hidden)
            }
        val counts = item.parts.groupingBy { it.name }.eachCount()
        val seen = mutableMapOf<String, Int>()
        val parts = item.parts.map { part ->
            val number = (seen[part.name] ?: 0) + 1
            seen[part.name] = number
            Part(if (counts.getValue(part.name) > 1) "${part.name}（$number）" else part.name,
                if (item.purchaseGroups.isEmpty()) null else groupsByPart[part.id] ?: "未分配",
                item.effectivePartSize(part).ifBlank { "未填写" },
                if (item.pricingMode == "按部件计价") money(part.priceCents, hidden) else null)
        }
        val payments = item.payments.map { Payment(it, money(it.amountCents, hidden), PaymentCalculator.isPaid(item, it)) }
        return Detail(item, wardrobe, choices, choices.map { it.name }.toTypedArray(), payments, PurchaseGroups.effectiveStatus(item),
            money(PaymentCalculator.goodsPrice(item), hidden), purchases, parts,
            ReleaseDate.label(item.attributes[ReleaseDate.ATTRIBUTE_KEY].orEmpty()),
            SimpleDateFormat("yyyy年M月d日", Locale.CHINA).format(Date(item.createdAt)),
            item.attributes.filter { (key, value) -> key != ReleaseDate.ATTRIBUTE_KEY && value.isNotBlank() },
            item.parts.mapNotNull { part ->
                part.attributes.filterValues { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { part.name to it }
            })
    }

    private fun purchase(item: WardrobeItem, groupId: String?, name: String, hidden: Boolean): Purchase {
        val payments = item.payments.associateBy { it.type }
        val stages = when {
            "意向金" in payments -> listOf("意向金", "定金", "尾款")
            "定金" in payments || "尾款" in payments -> listOf("定金", "尾款")
            else -> emptyList()
        }
        val mode = if (stages.isEmpty()) "全款" else stages.joinToString("＋")
        val shipping = when (item.shippingMode) {
            "包邮" -> 0L
            "金额" -> item.shippingCents
            else -> payments["邮费"]?.amountCents
        }
        val prices = buildList {
            if (groupId != null) add("总价" to money(PaymentCalculator.goodsPrice(item), hidden))
            if ("全款" !in payments) stages.forEach { add(it to money(payments[it]?.amountCents, hidden)) }
            add("邮费" to money(shipping ?: 0L, hidden))
        }
        val remaining = when {
            hidden -> "••••"
            PaymentCalculator.isSettled(item) -> money(0L, false)
            else -> {
                val data = TailPlanCalculator.build(listOf(item))
                val total = TailPlanCalculator.total(data.plans + data.incomplete)
                if (total.count == 0 || total.unknownCount > 0) "待确认"
                else TailPlanCalculator.format(total.knownCents).replace("¥", "￥")
            }
        }
        return Purchase(groupId, name, item.status, mode, prices, remaining)
    }

    private fun money(cents: Long?, hidden: Boolean) =
        if (hidden) "••••" else PaymentCalculator.format(cents).replace("¥", "￥")

    fun setStatus(groupId: String?, status: String) = change("保存失败") { _, item ->
        val updated = if (groupId == null) {
            require(item.purchaseGroups.isEmpty()) { "购买分组已改变，请重新选择" }
            item.copy(status = status)
        } else {
            require(item.purchaseGroups.any { it.id == groupId }) { "这笔购买已不存在" }
            item.copy(purchaseGroups = item.purchaseGroups.map { if (it.id == groupId) it.copy(status = status) else it })
        }
        updateItem(updated)
        Notice()
    }

    fun move(targetId: String) = change("移动失败") { snapshot, item ->
        val target = snapshot.wardrobes.firstOrNull { it.id == targetId } ?: error("目标衣柜已不存在")
        require(CategoryCatalog.isWardrobeType(target.category)) { "请先在衣柜页设置“${target.name}”的类型，再移动商品" }
        updateItem(item.copy(wardrobeId = target.id, category = target.category))
        Notice("已移入${target.name}")
    }

    fun delete() = change("删除失败") { _, item ->
        deleteItem(item.id)
        Notice("记录已删除", deletedFrom = item.wardrobeId)
    }

    private fun change(failure: String, action: WardrobeStore.(WardrobeState, WardrobeItem) -> Notice) {
        if (saving) return
        saving = true
        write({
            val snapshot = this.state
            val item = snapshot.items.firstOrNull { it.id == id } ?: error("这件收藏已不存在")
            action(snapshot, item)
        }) { result ->
            saving = false
            mutableNotices.value = Event(result.getOrElse { Notice("$failure：${it.message ?: "请重试"}", failed = true) })
        }
    }

    override fun onCleared() { task.cancel(); super.onCleared() }

    companion object { const val ITEM_ID = "item_id" }
}
