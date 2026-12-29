package com.example.wardrobe.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.example.wardrobe.data.AppExecutors
import com.example.wardrobe.data.CategoryCatalog
import com.example.wardrobe.data.DataViewModel
import com.example.wardrobe.data.Event
import com.example.wardrobe.data.ImageStore
import com.example.wardrobe.data.LatestTask
import com.example.wardrobe.domain.PaymentCalculator
import com.example.wardrobe.domain.PurchaseGroups
import com.example.wardrobe.model.ItemPart
import com.example.wardrobe.model.PaymentEntry
import com.example.wardrobe.model.PurchaseGroup
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.WardrobeState

internal sealed class EditorChange {
    object Enable : EditorChange()
    object Disable : EditorChange()
    object Add : EditorChange()
    object Delete : EditorChange()
    data class Select(val id: String) : EditorChange()
    data class Assign(val partIds: Set<String>) : EditorChange()
    data class Image(val photo: String?, val replaces: String?, val name: String?, val color: String?,
        val status: String?, val attributes: Map<String, String>) : EditorChange() {
        fun merge(item: WardrobeItem, source: WardrobeState): WardrobeItem {
            val category = source.wardrobes.firstOrNull { it.id == item.wardrobeId }?.category
                ?.takeIf(CategoryCatalog::isWardrobeType) ?: item.category
            val allowed = CategoryCatalog.attributeNames(category)
            val photos = if (photo.isNullOrBlank()) item.photos else {
                val index = item.photos.indexOf(replaces)
                when {
                    index >= 0 -> item.photos.toMutableList().apply { set(index, photo) }
                    photo !in item.photos -> listOf(photo) + item.photos
                    else -> item.photos
                }
            }
            return item.copy(name = name?.takeIf { it.isNotBlank() } ?: item.name, category = category,
                color = color?.takeIf { it.isNotBlank() } ?: item.color, status = status?.takeIf { it.isNotBlank() } ?: item.status,
                attributes = item.attributes + attributes.filterKeys { it in allowed }, photos = photos)
        }
    }
}

/** A single form capture, never a reference to the editor's widgets or mutable lists. */
internal class EditorSnapshot(
    private val previous: WardrobeItem,
    private val input: WardrobeItem,
    private val activeId: String?,
    private val linked: Map<String, Boolean>,
    val original: WardrobeItem? = null,
    val originalDraft: WardrobeItem? = null
) : java.io.Serializable {
    private fun price(saved: Long?, payments: List<PaymentEntry>): Long? {
        if (input.pricingMode == "按部件计价" || payments.any { it.type == "全款" } ||
            payments.none { it.type == "意向金" || it.type == "定金" || it.type == "尾款" }) return saved
        return PaymentCalculator.stagedGoodsPrice(payments)
    }

    private fun applyLinks(item: WardrobeItem): List<PaymentEntry> = item.payments.map { payment ->
        if (payment.type == "全款" && !payment.paid && linked[payment.id] == true)
            payment.copy(amountCents = PaymentCalculator.goodsPrice(item))
        else payment
    }

    fun resolve(): WardrobeItem {
        if (input.purchaseGroups.isEmpty()) {
            val item = input.copy(priceCents = price(input.priceCents, input.payments))
            return item.copy(payments = applyLinks(item))
        }
        val groups = input.purchaseGroups.map { group ->
            val updated = group.copy(priceCents = price(group.priceCents, group.payments))
            if (group.id != activeId) updated
            else updated.copy(payments = applyLinks(PurchaseGroups.asItem(input, updated)))
        }
        val item = input.copy(purchaseGroups = groups, status = PurchaseGroups.effectiveStatus(input))
        return PurchaseGroups.refreshLinkedFullPayments(previous, item, linked)
    }

    // The user may rotate before finishing an amount. Preserve the raw form even on overflow.
    fun restore(): WardrobeItem = try { resolve() }
        catch (_: ArithmeticException) { input }
        catch (_: IllegalArgumentException) { input }

    fun change(action: EditorChange, source: WardrobeState): EditorResult.Changed {
        val before = if (action is EditorChange.Image) restore() else resolve()
        val groups = before.purchaseGroups
        val (item, selected) = when (action) {
            EditorChange.Enable -> {
                require(groups.isEmpty())
                val group = PurchaseGroup(name = "第1笔", partIds = before.parts.map { it.id },
                    status = before.status, priceCents = before.priceCents, shippingMode = before.shippingMode,
                    shippingCents = before.shippingCents, payments = before.payments)
                before.copy(purchaseGroups = listOf(group)) to group.id
            }
            EditorChange.Disable -> {
                require(groups.size == 1) { "请先将部件归到一笔，并删除其他空分组，再关闭分开购买" }
                PurchaseGroups.asItem(before, groups.single()).copy(parts = before.parts) to null
            }
            EditorChange.Add -> {
                val group = PurchaseGroup(name = "第${groups.size + 1}笔", payments = listOf(PaymentEntry(type = "全款")))
                before.copy(purchaseGroups = groups + group) to group.id
            }
            EditorChange.Delete -> {
                require(groups.size > 1 && groups.any { it.id == activeId && it.partIds.isEmpty() }) {
                    "请先在其他购买分组中接收本笔的部件，再删除这笔"
                }
                val remaining = groups.filterNot { it.id == activeId }
                before.copy(purchaseGroups = remaining) to remaining.first().id
            }
            is EditorChange.Select -> {
                require(groups.any { it.id == action.id }) { "未找到这笔购买" }
                before to action.id
            }
            is EditorChange.Assign -> {
                require(groups.any { it.id == activeId }) { "未找到这笔购买" }
                val assigned = before.parts.filter { it.id in action.partIds }.map { it.id }
                val updated = groups.map { group ->
                    group.copy(partIds = if (group.id == activeId) assigned else group.partIds.filterNot { it in action.partIds })
                }
                before.copy(purchaseGroups = updated) to activeId
            }
            is EditorChange.Image -> return EditorResult.Changed(action.merge(before, source), activeId)
        }
        return EditorResult.Changed(PurchaseGroups.refreshLinkedFullPayments(before, item, linked), selected)
    }

    private fun withAmounts(changes: Map<String, String>): EditorSnapshot {
        fun amount(key: String, saved: Long?): Long? {
            val raw = changes[key] ?: return saved
            return try { PaymentCalculator.parseCents(raw) } catch (_: IllegalArgumentException) { null }
        }
        fun payments(rows: List<PaymentEntry>) = rows.map {
            it.copy(amountCents = amount("payment:" + it.id, it.amountCents))
        }
        val parts = input.parts.map { it.copy(priceCents = amount("part:" + it.id, it.priceCents)) }
        val next = if (input.purchaseGroups.isEmpty()) input.copy(
            parts = parts, payments = payments(input.payments), priceCents = amount("price", input.priceCents),
            shippingCents = amount("shipping", input.shippingCents)
        ) else input.copy(parts = parts, purchaseGroups = input.purchaseGroups.map { group ->
            if (group.id != activeId) group else group.copy(payments = payments(group.payments),
                priceCents = amount("price", group.priceCents), shippingCents = amount("shipping", group.shippingCents))
        })
        return EditorSnapshot(previous, next, activeId, linked, original, originalDraft)
    }

    // Only the worker reads the changed text and rebuilds amounts. No Views are retained.
    fun totals(changes: Map<String, String> = emptyMap()): EditorTotals {
        val item = if (changes.isEmpty()) resolve() else withAmounts(changes).resolve()
        val group = item.purchaseGroups.firstOrNull { it.id == activeId }
        val current = if (group == null) item else PurchaseGroups.asItem(item, group)
        return EditorTotals(PaymentCalculator.goodsPrice(current), PaymentCalculator.totalPrice(current),
            if (group == null) null else PaymentCalculator.totalPrice(item), group != null)
    }
}

internal data class EditorTotals(val goods: Long?, val current: Long?, val total: Long?, val grouped: Boolean)

internal object EditorRules {
    fun initial(source: WardrobeState, draftId: String?, itemId: String?, copyId: String?, wardrobeId: String?) =
        draftId?.let { id -> source.drafts.firstOrNull { it.id == id } }
            ?: itemId?.let { id -> source.items.firstOrNull { it.id == id } }
            ?: copyId?.let { id -> source.items.firstOrNull { it.id == id }?.let { item ->
                PurchaseGroups.copyForNew(item).copy(order = source.items.size)
            } }
            ?: WardrobeItem(isSet = true, shippingMode = "包邮",
                wardrobeId = wardrobeId ?: source.wardrobes.firstOrNull()?.id.orEmpty(), order = source.items.size)

    // Compare inside the serialized write, using the record as it was when editing started.
    fun checkOriginal(original: WardrobeItem?, state: WardrobeState) {
        if (original == null) return
        val current = state.items.firstOrNull { it.id == original.id }
        require(current != null) { "这件收藏已删除，填写内容仍在当前页面" }
        require(current == original || current.copy(order = original.order) == original) {
            "这件收藏已发生变化，请查看最新记录，当前填写内容仍在"
        }
    }

    fun checkSave(input: EditorSnapshot, itemId: String, state: WardrobeState, draft: Boolean) {
        checkOriginal(input.original, state)
        if (input.original == null) {
            require(state.items.none { it.id == itemId }) { "该草稿已转为收藏，请查看最新记录" }
        }
        val opened = input.originalDraft
        if (opened != null) {
            require(opened.id == itemId && state.drafts.firstOrNull { it.id == itemId } == opened) {
                "草稿已更新或删除，请查看最新记录，当前填写内容仍在"
            }
        } else if (draft || input.original == null) {
            require(state.drafts.none { it.id == itemId }) { "已有编辑草稿，请到草稿箱继续编辑，原草稿已保留" }
        }
    }

    fun replaceParts(parts: List<ItemPart>, groups: List<PurchaseGroup>, activeId: String?): EditorResult.Parts {
        val valid = parts.mapTo(linkedSetOf()) { it.id }
        val added = valid - groups.flatMapTo(hashSetOf()) { it.partIds }
        val updated = groups.map { group ->
            group.copy(partIds = group.partIds.filter { it in valid } +
                if (group.id == activeId) added.toList() else emptyList())
        }
        return EditorResult.Parts(parts, updated, activeId)
    }

    fun paymentMode(current: List<PaymentEntry>, wanted: List<String>, transfer: Boolean): EditorResult.Mode {
        val price = if (transfer) PaymentCalculator.stagedGoodsPrice(current) else null
        val entries = wanted.map { type -> current.firstOrNull { it.type == type } ?: PaymentEntry(type = type) } +
            current.filter { it.type !in stages }
        return EditorResult.Mode(entries, transfer, price)
    }

    val stages = setOf("全款", "意向金", "定金", "尾款")

    fun validate(item: WardrobeItem) {
        require(item.name.isNotBlank()) { "请给这件宝贝填写名称" }
        require(item.category.isNotBlank()) { "请选择品类" }
        require(item.status.isNotBlank()) { "请选择收纳进度" }
        require(!item.splitSizing || item.parts.isNotEmpty()) { "分码时请至少添加一个部件" }
        require(item.pricingMode != "按部件计价" || item.parts.isNotEmpty()) { "分价格时请至少添加一个部件" }
        (if (item.purchaseGroups.isEmpty()) item.payments else item.purchaseGroups.flatMap { it.payments })
            .forEach { require(!it.paid || it.amountCents != null) { "${it.type}已标记完成，请填写这笔金额" } }
    }

    fun choices(source: WardrobeState, category: String, extra: List<String>, query: String): List<CategoryCatalog.PartGroup> {
        val names = (source.items.asSequence() + source.drafts.asSequence()).filter { it.category == category }
            .flatMap { it.parts.asSequence() }.map { it.name }.filter { it.isNotBlank() }.distinct().toList()
        return CategoryCatalog.partGroupsFor(category, names + extra).mapNotNull { group ->
            val matches = group.names.filter { query.isBlank() || it.contains(query, ignoreCase = true) }
            if (matches.isEmpty()) null else group.copy(names = matches)
        }
    }
}

internal sealed class EditorResult {
    class Parts(val rows: List<ItemPart>, val groups: List<PurchaseGroup>, activeId: String?) : EditorResult() {
        val active = groups.firstOrNull { it.id == activeId } ?: groups.firstOrNull()
        val activeIds = active?.partIds.orEmpty().toSet()
        val owners = buildMap<String, PurchaseGroup> { groups.forEach { group -> group.partIds.forEach { put(it, group) } } }
        val labels: Map<String, String>
        val summary: String
        val composition = rows.joinToString("、") { it.name }

        init {
            val counts = rows.groupingBy { it.name }.eachCount()
            val seen = mutableMapOf<String, Int>()
            labels = rows.associate { part ->
                val number = (seen[part.name] ?: 0) + 1
                seen[part.name] = number
                part.id to if (counts.getValue(part.name) > 1) "${part.name} · $number" else part.name
            }
            summary = rows.filter { it.id in activeIds }.joinToString("、") { labels.getValue(it.id) }
        }
    }
    data class Changed(val item: WardrobeItem, val activeId: String?) : EditorResult() {
        val parts = Parts(item.parts, item.purchaseGroups, activeId)
        val financial = parts.active?.let { PurchaseGroups.asItem(item, it) } ?: item
        // Unfinished drafts can overflow. Preview and save report the error without losing input.
        val goods = runCatching { PaymentCalculator.goodsPrice(financial) }.getOrNull()
    }
    data class Mode(val entries: List<PaymentEntry>, val transfer: Boolean, val price: Long?) : EditorResult()
    data class Imported(val names: List<String>, val failed: Int) : EditorResult()
    data class Saved(val item: WardrobeItem, val draft: Boolean, val leave: Boolean) : EditorResult()
    data class Failed(val message: String, val leaving: Boolean = false) : EditorResult()
}

class ItemEditorViewModel(application: Application) : DataViewModel(application) {
    private val changeTask = LatestTask<EditorResult>()
    private data class Opened(val form: EditorResult.Changed, val original: WardrobeItem?, val draft: WardrobeItem?)
    private val initialTask = LatestTask<Opened>()
    private var previewBase: EditorSnapshot? = null
    private var amountChanges = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val previewTask = LatestTask<Result<EditorTotals>>()
    private val orderTask = LatestTask<List<Wardrobe>>()
    private val sorted = MutableLiveData<Event<List<Wardrobe>>>()
    internal val wardrobeChoices: LiveData<Event<List<Wardrobe>>> = sorted
    private val choicesTask = LatestTask<List<CategoryCatalog.PartGroup>>()
    private var first = MutableLiveData<EditorResult.Changed>()
    private val preview = MutableLiveData<Result<EditorTotals>>()
    private val choices = MutableLiveData<List<CategoryCatalog.PartGroup>>()
    private val completion = MutableLiveData<Event<EditorResult>>()
    private val busy = MutableLiveData(false)
    private var opened = false
    private var cleared = false
    internal val initial: LiveData<EditorResult.Changed> get() = first
    internal var original: WardrobeItem? = null
        private set
    internal var originalDraft: WardrobeItem? = null
        private set
    internal var pendingCapture: String? = null
        private set
    internal val totals: LiveData<Result<EditorTotals>> = preview
    internal val partChoices: LiveData<List<CategoryCatalog.PartGroup>> = choices
    internal val results: LiveData<Event<EditorResult>> = completion
    internal val working: LiveData<Boolean> = busy
    internal var pendingUris: List<String> = emptyList()
        private set
    internal var importing = false
        private set
    internal val saving get() = busy.value == true && !importing

    internal fun open(captured: EditorSnapshot?, restored: WardrobeItem?, draftId: String?,
        itemId: String?, copyId: String?, wardrobeId: String?, image: EditorChange.Image?, activeId: String?) {
        if (opened && captured == null) return
        opened = true
        if (captured != null) first = MutableLiveData()
        val source = state
        initialTask.submit({
            val item = captured?.restore() ?: restored ?: run {
                val initial = EditorRules.initial(source, draftId, itemId, copyId, wardrobeId)
                image?.merge(initial, source) ?: initial
            }
            val form = EditorResult.Changed(item, activeId)
            if (captured != null) Opened(form, captured.original, captured.originalDraft)
            else Opened(form, source.items.firstOrNull { it.id == item.id },
                source.drafts.firstOrNull { it.id == item.id && it.id == draftId })
        }, { result ->
            original = result.original
            originalDraft = result.draft
            first.value = result.form
        })
    }

    internal fun change(input: EditorSnapshot, action: EditorChange) {
        val source = state
        submitChange { input.change(action, source) }
    }

    internal fun replaceParts(parts: List<ItemPart>, groups: List<PurchaseGroup>, activeId: String?) =
        submitChange { EditorRules.replaceParts(parts, groups, activeId) }

    internal fun switchMode(current: List<PaymentEntry>, wanted: List<String>, transfer: Boolean) =
        submitChange { EditorRules.paymentMode(current, wanted, transfer) }

    private fun submitChange(work: () -> EditorResult) {
        if (busy.value == true) return
        busy.value = true
        changeTask.submit({
            try { work() }
            catch (error: Exception) { EditorResult.Failed(error.message ?: "请先检查当前这笔的填写内容") }
        }, { completion.value = Event(it) })
    }

    internal fun preview(input: EditorSnapshot) {
        previewBase = input
        amountChanges = java.util.concurrent.ConcurrentHashMap()
        calculatePreview(input, amountChanges)
    }

    internal fun editAmount(key: String, raw: String) {
        val base = previewBase ?: return
        amountChanges[key] = raw
        calculatePreview(base, amountChanges)
    }

    private fun calculatePreview(input: EditorSnapshot, changes: Map<String, String>) {
        previewTask.submit({ runCatching { input.totals(changes.toMap()) } }, { preview.value = it })
    }

    internal fun orderWardrobes() {
        val source = state.wardrobes
        orderTask.submit({ source.sortedBy { it.order } }, { sorted.value = Event(it) })
    }

    internal fun searchParts(category: String, extra: List<String>, query: String) {
        val source = state
        choicesTask.submit({ EditorRules.choices(source, category, extra, query) }, { choices.value = it })
    }

    internal fun closeParts() { choicesTask.cancel(); choices.value = emptyList() }

    internal fun save(input: EditorSnapshot, draft: Boolean, leave: Boolean) {
        if (busy.value == true) return
        busy.value = true
        write({
            val item = input.resolve()
            val latest = this.state
            require(latest.wardrobes.any { it.id == item.wardrobeId }) { "请先选择或新建一个衣柜" }
            EditorRules.checkSave(input, item.id, latest, draft)
            if (draft) {
                saveDraft(item)
                state.drafts.first { it.id == item.id }
            } else {
                EditorRules.validate(item)
                if (input.original != null && input.originalDraft == null) updateItem(item) else saveItem(item)
                item
            }
        }, { result ->
            completion.value = Event(result.fold(
                { EditorResult.Saved(it, draft, leave) },
                { EditorResult.Failed(it.message ?: if (draft) "草稿暂时未能保存，填写内容还在这里" else "暂时未能保存，请稍后重试", leaving = leave) }
            ))
        })
    }

    internal fun importPhotos(uris: List<Uri>, capture: Bitmap? = null, resumeCapture: String? = null) {
        if (busy.value == true || (uris.isEmpty() && capture == null && resumeCapture == null)) {
            capture?.recycle(); return
        }
        val name = resumeCapture ?: capture?.let { "${java.util.UUID.randomUUID()}.img" }
        pendingCapture = name
        pendingUris = uris.map { it.toString() }
        importing = true
        busy.value = true
        val app = getApplication<Application>()
        val sources = uris.toList()
        AppExecutors.images.execute {
            val result = try {
                val store = ImageStore(app)
                if (name != null) {
                    if (capture != null) store.importCapture(capture, name)
                    if (store.file(name) != null) EditorResult.Imported(listOf(name), 0)
                    else EditorResult.Failed("拍照保存中断，请重新拍照")
                } else {
                    val imported = sources.mapNotNull { uri ->
                        try { store.importImage(uri) } catch (_: Exception) { null }
                    }
                    EditorResult.Imported(imported, sources.size - imported.size)
                }
            } catch (_: Exception) {
                EditorResult.Failed("照片保存失败，请重新拍照或从相册选择")
            } finally { capture?.recycle() }
            AppExecutors.main.execute { if (!cleared) completion.value = Event(result) }
        }
    }

    internal fun takeResult(): EditorResult? {
        val result = completion.value?.take() ?: return null
        if (result is EditorResult.Saved && result.draft) originalDraft = result.item
        pendingUris = emptyList()
        pendingCapture = null
        importing = false
        busy.value = false
        return result
    }

    override fun onCleared() {
        cleared = true
        initialTask.cancel(); previewTask.cancel(); choicesTask.cancel(); orderTask.cancel(); changeTask.cancel()
        super.onCleared()
    }
}
