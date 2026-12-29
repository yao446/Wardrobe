package com.example.wardrobe.domain

import com.example.wardrobe.model.PurchaseGroup
import com.example.wardrobe.model.WardrobeItem
import java.util.UUID

/** A purchase group references parts; it never becomes a second collection. */
object PurchaseGroups {
    private val stages = listOf("待入定", "待补尾款", "待发货", "待收货", "已拥有")

    fun asItem(item: WardrobeItem, group: PurchaseGroup): WardrobeItem = item.copy(
        status = group.status, priceCents = group.priceCents,
        shippingMode = group.shippingMode, shippingCents = group.shippingCents,
        parts = item.parts.filter { it.id in group.partIds }, payments = group.payments,
        purchaseGroups = emptyList()
    )

    fun effectiveStatus(item: WardrobeItem): String {
        if (item.purchaseGroups.isEmpty()) return item.status
        val statuses = item.purchaseGroups.map { it.status }
        return statuses.minByOrNull { stages.indexOf(it) } ?: item.status
    }

    fun matchesStatus(item: WardrobeItem, status: String): Boolean =
        status.isBlank() || status == "全部状态" ||
            if (item.purchaseGroups.isEmpty()) item.status == status
            else item.purchaseGroups.any { it.status == status }

    fun validate(item: WardrobeItem) {
        if (item.purchaseGroups.isEmpty()) return
        val groups = item.purchaseGroups
        require(groups.all { it.id.isNotBlank() } && groups.map { it.id }.distinct().size == groups.size) {
            "购买分组标识不能重复或为空"
        }
        val parts = item.parts.map { it.id }
        require(parts.all { it.isNotBlank() } && parts.distinct().size == parts.size) { "部件标识不能重复或为空" }
        require(groups.all { it.partIds.isNotEmpty() }) { "每笔购买请至少选择一个部件" }
        require(groups.all { it.status.isNotBlank() }) { "请选择每笔购买的拥有状态" }
        val assigned = groups.flatMap { it.partIds }
        require(assigned.distinct().size == assigned.size) { "同一个部件只能属于一笔购买" }
        require(assigned.toSet() == parts.toSet()) { "请将每个部件分配到一笔购买，且不要引用已移除的部件" }
        val payments = groups.flatMap { it.payments }.map { it.id }
        require(payments.all { it.isNotBlank() } && payments.distinct().size == payments.size) {
            "付款记录标识不能重复或为空"
        }
    }


    /** Update only full payments that were linked before parts or prices changed. */
    fun refreshLinkedFullPayments(before: WardrobeItem, after: WardrobeItem,
        linkedPayments: Map<String, Boolean> = emptyMap()): WardrobeItem {
        if (after.purchaseGroups.isEmpty()) return after
        val previousGroups = before.purchaseGroups.associateBy { it.id }
        return after.copy(purchaseGroups = after.purchaseGroups.map { group ->
            val previous = previousGroups[group.id] ?: return@map group
            val previousPayments = previous.payments.associateBy { it.id }
            val previousPrice by lazy { PaymentCalculator.goodsPrice(asItem(before, previous)) }
            val currentPrice by lazy { PaymentCalculator.goodsPrice(asItem(after, group)) }
            group.copy(payments = group.payments.map payment@ { payment ->
                if (payment.type != "全款" || payment.paid) return@payment payment
                val original = previousPayments[payment.id] ?: return@payment payment
                if (original.type != "全款") return@payment payment
                val linked = linkedPayments[payment.id] ?:
                    (original.amountCents == null || original.amountCents == previousPrice)
                if (linked) payment.copy(amountCents = currentPrice) else payment
            })
        })
    }

    fun copyForNew(item: WardrobeItem): WardrobeItem {
        val parts = item.parts.map { it.copy(id = UUID.randomUUID().toString()) }
        val ids = item.parts.zip(parts).associate { (old, copied) -> old.id to copied.id }
        return item.copy(
            id = UUID.randomUUID().toString(), name = item.name + "（副本）", status = "待入定",
            parts = parts, payments = emptyList(), createdAt = System.currentTimeMillis(),
            purchaseGroups = item.purchaseGroups.map { group ->
                group.copy(id = UUID.randomUUID().toString(), status = "待入定",
                    partIds = group.partIds.mapNotNull(ids::get), payments = emptyList())
            }
        )
    }
}
