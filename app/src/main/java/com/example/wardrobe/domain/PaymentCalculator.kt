package com.example.wardrobe.domain

import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.PaymentEntry
import java.math.BigDecimal

data class PaymentSummary(
    val goodsCents: Long?, val totalCents: Long?, val paidCents: Long,
    val refundedCents: Long, val netPaidCents: Long, val pendingCents: Long?,
    val hasUnknown: Boolean, val paymentStatus: String
)

object PaymentCalculator {
    private val types = setOf("全款", "意向金", "定金", "尾款", "邮费", "其他费用", "退款")
    private val singleTypes = setOf("全款", "意向金", "定金", "尾款", "邮费")
    private val decimalPattern = Regex("(?:[0-9]+(?:\\.[0-9]{1,2})?|\\.[0-9]{1,2})")
    fun isSettled(item: WardrobeItem): Boolean = if (item.purchaseGroups.isEmpty())
        item.status in setOf("待发货", "待收货", "已拥有")
    else item.purchaseGroups.all { isSettled(PurchaseGroups.asItem(item, it)) }

    /** Ownership status controls progress; recorded timestamps and refunds remain unchanged. */
    fun isPaid(item: WardrobeItem, entry: PaymentEntry): Boolean {
        if (item.purchaseGroups.isNotEmpty()) {
            val group = item.purchaseGroups.firstOrNull { group -> group.payments.any { it.id == entry.id } }
                ?: return false
            return isPaid(PurchaseGroups.asItem(item, group), entry)
        }
        if (entry.type !in setOf("全款", "意向金", "定金", "尾款", "邮费", "其他费用")) return entry.paid
        return when (item.status) {
            "待入定" -> entry.type == "意向金"
            "待补尾款" -> entry.type == "意向金" || entry.type == "定金"
            "待发货", "待收货", "已拥有" -> true
            else -> entry.paid
        }
    }

    fun parseCents(text: String): Long? {
        val value = text.trim()
        if (value.isEmpty()) return null
        require(decimalPattern.matches(value)) { "金额应为非负数字，最多两位小数" }
        return try { BigDecimal(value).movePointRight(2).longValueExact() }
        catch (error: ArithmeticException) { throw IllegalArgumentException("金额超出支持范围", error) }
    }
    fun format(cents: Long?): String = if (cents == null) "待确认" else "¥" + BigDecimal.valueOf(cents, 2).toPlainString()
    /** Entry-time inference only; saved legacy goods prices remain authoritative. */
    fun stagedGoodsPrice(payments: List<PaymentEntry>): Long? {
        if (payments.any { it.type == "全款" }) return null
        val stages = payments.filter {
            it.type == "定金" || it.type == "尾款" || (it.type == "意向金" && it.creditToGoods)
        }
        val required = listOf("定金", "尾款") +
            if (stages.any { it.type == "意向金" }) listOf("意向金") else emptyList()
        if (required.any { type -> stages.count { it.type == type } != 1 }) return null
        require(stages.all { it.amountCents == null || it.amountCents >= 0 }) { "付款金额不能为负数" }
        return knownSum(stages.map { it.amountCents })
    }

    /** Includes shipping and extra fees once; unfinished group assignments can be previewed. */
    fun totalPrice(item: WardrobeItem): Long? {
        if (item.purchaseGroups.isNotEmpty())
            return knownSum(item.purchaseGroups.map { totalPrice(PurchaseGroups.asItem(item, it)) })
        val goods = goodsPrice(item)
        val shipping = shippingPrice(item)
        val extras = item.payments.filter { it.type == "其他费用" || (it.type == "意向金" && !it.creditToGoods) }
        val extraTotal = sum(extras.mapNotNull { it.amountCents })
        return if (goods == null || shipping == null || extras.any { it.amountCents == null }) null
            else add(add(goods, shipping), extraTotal)
    }

    fun goodsPrice(item: WardrobeItem): Long? {
        if (item.purchaseGroups.isNotEmpty())
            return knownSum(item.purchaseGroups.map { goodsPrice(PurchaseGroups.asItem(item, it)) })
        if (item.pricingMode != "按部件计价") return item.priceCents
        if (item.parts.isEmpty() || item.parts.any { it.priceCents == null }) return null
        return sum(item.parts.map { it.priceCents!! })
    }
    fun validate(item: WardrobeItem) {
        if (item.purchaseGroups.isNotEmpty()) {
            PurchaseGroups.validate(item)
            item.purchaseGroups.forEach { validate(PurchaseGroups.asItem(item, it)) }
            return
        }
        require(item.priceCents == null || item.priceCents >= 0) { "商品金额不能为负数" }
        require(item.shippingCents == null || item.shippingCents >= 0) { "邮费不能为负数" }
        require(item.parts.map { it.id }.distinct().size == item.parts.size) { "同一部件不能重复添加" }
        require(item.payments.map { it.id }.distinct().size == item.payments.size) { "付款记录不能重复" }
        item.parts.forEach { require(it.priceCents == null || it.priceCents >= 0) { "部件金额不能为负数" } }
        item.payments.forEach {
            require(it.type in types) { "不支持的付款类型：" + it.type }
            require(it.amountCents == null || it.amountCents >= 0) { "付款金额不能为负数" }
            require(!it.paid || it.amountCents != null) { "已付款或已退款记录必须填写金额" }
        }
        singleTypes.forEach { type -> require(item.payments.count { it.type == type } <= 1) { type + "只能填写一次" } }
        val hasFull = item.payments.any { it.type == "全款" }
        val hasStage = item.payments.any { it.type == "定金" || it.type == "尾款" || (it.type == "意向金" && it.creditToGoods) }
        require(!hasFull || !hasStage) { "全款不能与抵货款的意向金、定金、尾款同时填写" }
        val shipping = shippingPrice(item)
        val shippingEntry = item.payments.firstOrNull { it.type == "邮费" }?.amountCents
        require(shipping == null || shippingEntry == null || shipping == shippingEntry) { "邮费付款金额应与商品邮费一致" }
    }
    fun calculate(item: WardrobeItem): PaymentSummary {
        validate(item)
        if (item.purchaseGroups.isNotEmpty()) {
            val groups = item.purchaseGroups.map { calculate(PurchaseGroups.asItem(item, it)) }
            val goods = knownSum(groups.map { it.goodsCents })
            val total = knownSum(groups.map { it.totalCents })
            val paid = sum(groups.map { it.paidCents })
            val refunded = sum(groups.map { it.refundedCents })
            val pending = knownSum(groups.map { it.pendingCents })
            val status = when {
                groups.all { it.paymentStatus == "已取消" } -> "已取消"
                refunded > 0 && refunded >= paid -> "已退款"
                refunded > 0 -> "部分退款"
                groups.any { it.paymentStatus == "待补尾款" } -> "待补尾款"
                pending == 0L && total != null -> "已付清"
                groups.all { it.paymentStatus == "未记录" } -> "未记录"
                paid > 0 -> "部分已付"
                else -> "未付款"
            }
            return PaymentSummary(goods, total, paid, refunded, paid - refunded, pending,
                groups.any { it.hasUnknown }, status)
        }
        val goods = goodsPrice(item)
        val shipping = shippingPrice(item)
        val extras = item.payments.filter { it.type == "其他费用" || (it.type == "意向金" && !it.creditToGoods) }
        val extraUnknown = extras.any { it.amountCents == null }
        val total = totalPrice(item)
        val paidEntries = item.payments.filter { isPaid(item, it) && it.type != "退款" }
        val refunds = item.payments.filter { it.paid && it.type == "退款" }
        var paid = sum(paidEntries.mapNotNull { it.amountCents })
        val refunded = sum(refunds.mapNotNull { it.amountCents })
        val goodsPaid = sum(paidEntries.filter {
            it.type == "全款" || it.type == "定金" || it.type == "尾款" || (it.type == "意向金" && it.creditToGoods)
        }.mapNotNull { it.amountCents })
        if (isSettled(item)) {
            // Infer settlement from known prices without inventing payment rows or dates.
            goods?.let { paid = add(paid, (it - goodsPaid).coerceAtLeast(0L)) }
            val shippingPaid = sum(paidEntries.filter { it.type == "邮费" }.mapNotNull { it.amountCents })
            shipping?.let { paid = add(paid, (it - shippingPaid).coerceAtLeast(0L)) }
        }
        val cancelled = item.status == "已取消" || item.status == "取消"
        // Refunds reduce expenditure; they do not recreate an unpaid balance.
        val pending = when { cancelled -> 0L; total == null -> null; else -> (total - paid).coerceAtLeast(0L) }
        val hasUnknown = goods == null || shipping == null || extraUnknown || item.payments.any { it.amountCents == null }
        val unpaidTail = item.payments.any { it.type == "尾款" && !isPaid(item, it) }
        val depositNeedsBalance = !isSettled(item) && paidEntries.any { it.type == "定金" } && (goods == null || goodsPaid < goods)
        val status = when {
            cancelled -> "已取消"
            refunded > 0 && refunded >= paid -> "已退款"
            refunded > 0 -> "部分退款"
            unpaidTail || depositNeedsBalance -> "待补尾款"
            pending == 0L && total != null -> "已付清"
            item.payments.isEmpty() -> "未记录"
            paidEntries.isNotEmpty() -> "部分已付"
            else -> "未付款"
        }
        return PaymentSummary(goods, total, paid, refunded, paid - refunded, pending, hasUnknown, status)
    }
    private fun shippingPrice(item: WardrobeItem): Long? = when (item.shippingMode) {
        "包邮" -> 0L; "待确认" -> null; else -> item.shippingCents
    }
    private fun knownSum(values: List<Long?>): Long? = if (values.any { it == null }) null else sum(values.filterNotNull())
    private fun sum(values: Iterable<Long>): Long = values.fold(0L, ::add)
    private fun add(left: Long, right: Long): Long = try { Math.addExact(left, right) }
        catch (error: ArithmeticException) { throw IllegalArgumentException("金额合计超出支持范围", error) }
}
