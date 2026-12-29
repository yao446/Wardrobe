package com.example.wardrobe.model

import java.io.Serializable
import java.util.UUID

data class Wardrobe(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val description: String = "",
    val cover: String? = null,
    val order: Int = 0,
    val background: String? = null,
    val createdAt: Long? = System.currentTimeMillis(),
    val category: String = ""
) : Serializable

data class ItemPart(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val sizeOverride: String? = null,
    val attributes: Map<String, String> = emptyMap(),
    val priceCents: Long? = null
) : Serializable {
    fun effectiveSize(uniformSize: String): String = sizeOverride ?: uniformSize
}

data class PaymentEntry(
    val id: String = UUID.randomUUID().toString(),
    val type: String = "尾款",
    val amountCents: Long? = null,
    val paid: Boolean = false,
    val creditToGoods: Boolean = true,
    val date: String = "",
    val note: String = "",
    val dueDate: String = "",
    val label: String = ""
) : Serializable {
    val displayName: String get() = if (type == "其他费用") label.trim().ifBlank { type } else type
}

data class PurchaseGroup(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val partIds: List<String> = emptyList(),
    val status: String = "待入定",
    val priceCents: Long? = null,
    val shippingMode: String = "包邮",
    val shippingCents: Long? = null,
    val payments: List<PaymentEntry> = emptyList()
) : Serializable

data class WardrobeItem(
    val id: String = UUID.randomUUID().toString(),
    val wardrobeId: String = "",
    val name: String = "",
    val category: String = "汉服",
    val isSet: Boolean = false,
    val size: String = "",
    val status: String = "待入定",
    val priceCents: Long? = null,
    val pricingMode: String = "整套计价",
    val shippingMode: String = "待确认",
    val shippingCents: Long? = null,
    val shop: String = "",
    val brand: String = "",
    val platform: String = "",
    val link: String = "",
    val color: String = "",
    val notes: String = "",
    val tags: String = "",
    val attributes: Map<String, String> = emptyMap(),
    val photos: List<String> = emptyList(),
    val parts: List<ItemPart> = emptyList(),
    val payments: List<PaymentEntry> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val order: Int = 0,
    val splitSizing: Boolean = false,
    val purchaseGroups: List<PurchaseGroup> = emptyList()
) : Serializable {
    fun effectivePartSize(part: ItemPart): String = if (splitSizing) part.effectiveSize(size) else size
}

data class WardrobeState(
    val wardrobes: List<Wardrobe> = emptyList(),
    val items: List<WardrobeItem> = emptyList(),
    val drafts: List<WardrobeItem> = emptyList(),
    val hideAmounts: Boolean = false,
    val columns: Int = 3,
    val nickname: String = "我的衣橱",
    val selectedWardrobeId: String? = null
) : Serializable
