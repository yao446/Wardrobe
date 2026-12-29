package com.example.wardrobe.data

import android.content.Context
import android.util.AtomicFile
import androidx.room.TypeConverter
import com.example.wardrobe.domain.PaymentCalculator
import com.example.wardrobe.model.ItemPart
import com.example.wardrobe.model.PaymentEntry
import com.example.wardrobe.model.PurchaseGroup
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.WardrobeState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class WardrobeStore internal constructor(context: Context, database: WardrobeDatabase?) {
    constructor(context: Context) : this(context, WardrobeDatabase.open(context))

    // Only legacy format fixtures pass null. A failed Room open never falls back to writing JSON.
    private val room = database?.let(::RoomWardrobeStorage)
    private val json = WardrobeJson()
    private val dataFile = File(context.filesDir, FILE_NAME)
    private val atomicFile = AtomicFile(dataFile)
    @Volatile private var current: WardrobeState = room?.open(::readState, ::validateState) ?: readState()
    val state: WardrobeState get() = synchronized(this) { snapshot(current) }

    @Synchronized fun saveWardrobe(wardrobe: Wardrobe) {
        require(wardrobe.id.isNotBlank()) { "衣柜标识不能为空" }
        require(wardrobe.name.isNotBlank()) { "请填写衣柜名称" }
        val old = current.wardrobes.firstOrNull { it.id == wardrobe.id }
        val saved = wardrobe.copy(name = wardrobe.name.trim(), order = old?.order ?: current.wardrobes.size,
            createdAt = if (old != null) old.createdAt else wardrobe.createdAt)
        commit(current.copy(wardrobes = normalizeWardrobes(current.wardrobes.filterNot { it.id == wardrobe.id } + saved)))
    }
    @Synchronized fun deleteWardrobe(id: String, moveTo: String? = null, deleteContents: Boolean = false) {
        require(current.wardrobes.any { it.id == id }) { "衣柜不存在" }
        require(moveTo == null || !deleteContents) { "移动物品与删除物品不能同时选择" }
        if (moveTo != null) require(moveTo != id && current.wardrobes.any { it.id == moveTo }) { "请选择其他有效衣柜" }
        val hasContents = current.items.any { it.wardrobeId == id } || current.drafts.any { it.wardrobeId == id }
        require(!hasContents || moveTo != null || deleteContents) { "请先选择物品的移动或删除方式" }
        var items = current.items
        var drafts = current.drafts
        if (moveTo != null) {
            val target = current.wardrobes.first { it.id == moveTo }
            require(CategoryCatalog.isWardrobeType(target.category)) { "请先编辑目标衣柜，选择有效类型后再移动" }
            val targetCount = items.count { it.wardrobeId == moveTo }
            val moved = items.filter { it.wardrobeId == id }.sortedBy { it.order }
                .mapIndexed { index, item -> item.copy(wardrobeId = moveTo, category = target.category, order = targetCount + index) }
            items = items.filterNot { it.wardrobeId == id } + moved
            drafts = drafts.map { if (it.wardrobeId == id) it.copy(wardrobeId = moveTo, category = target.category) else it }
        } else if (deleteContents) {
            items = items.filterNot { it.wardrobeId == id }
            drafts = drafts.filterNot { it.wardrobeId == id }
        }
        commit(current.copy(wardrobes = normalizeWardrobes(current.wardrobes.filterNot { it.id == id }), items = normalizeItems(items), drafts = drafts,
            selectedWardrobeId = if (current.selectedWardrobeId == id) moveTo else current.selectedWardrobeId))
    }
    @Synchronized fun saveItem(item: WardrobeItem) = persistItem(item, promoteDraft = true)

    // A detail change or an edit of the published record must not consume its separate draft.
    @Synchronized internal fun updateItem(item: WardrobeItem) = persistItem(item, promoteDraft = false)

    private fun persistItem(item: WardrobeItem, promoteDraft: Boolean) {
        require(item.id.isNotBlank()) { "物品标识不能为空" }
        require(item.name.isNotBlank()) { "请填写物品名称" }
        val wardrobe = current.wardrobes.firstOrNull { it.id == item.wardrobeId }
        require(wardrobe != null) { "请选择有效衣柜" }
        val category = wardrobe.category.takeIf(CategoryCatalog::isWardrobeType) ?: item.category
        require(category.isNotBlank() && item.status.isNotBlank()) { "请选择品类与收纳进度" }
        PaymentCalculator.calculate(item)
        val old = current.items.firstOrNull { it.id == item.id }
        val draft = current.drafts.firstOrNull { it.id == item.id }
        val sourceWardrobeId = old?.wardrobeId ?: draft?.wardrobeId
        require(sourceWardrobeId == null || sourceWardrobeId == item.wardrobeId ||
            CategoryCatalog.isWardrobeType(wardrobe.category)) { "请先编辑目标衣柜，选择有效类型后再移动" }
        val order = if (old?.wardrobeId == item.wardrobeId) old.order else current.items.count { it.wardrobeId == item.wardrobeId }
        val saved = item.copy(name = item.name.trim(), order = order,
            category = category,
            createdAt = old?.createdAt ?: draft?.createdAt ?: item.createdAt)
        val drafts = if (promoteDraft) current.drafts.filterNot { it.id == item.id } else {
            require(old != null) { "这件收藏已不存在，未覆盖草稿" }
            current.drafts.map { if (it.id == item.id) it.followChanges(old, saved) else it }
        }
        commit(current.copy(items = normalizeItems(current.items.filterNot { it.id == item.id } + saved), drafts = drafts))
    }

    // Propagate moves and status changes only where the draft still follows the original.
    private fun WardrobeItem.followChanges(before: WardrobeItem, after: WardrobeItem): WardrobeItem {
        val followsWardrobe = wardrobeId == before.wardrobeId
        val oldGroups = before.purchaseGroups.associateBy { it.id }
        val newGroups = after.purchaseGroups.associateBy { it.id }
        return copy(
            wardrobeId = if (followsWardrobe) after.wardrobeId else wardrobeId,
            category = if (followsWardrobe && (before.wardrobeId != after.wardrobeId || category == before.category))
                after.category else category,
            status = if (status == before.status) after.status else status,
            purchaseGroups = purchaseGroups.map { group ->
                val next = newGroups[group.id]
                if (next != null && oldGroups[group.id]?.status == group.status) group.copy(status = next.status)
                else group
            }
        )
    }

    @Synchronized fun deleteItem(id: String) {
        commit(current.copy(items = normalizeItems(current.items.filterNot { it.id == id })))
    }
    @Synchronized fun saveDraft(item: WardrobeItem) {
        require(item.id.isNotBlank()) { "草稿标识不能为空" }
        val category = current.wardrobes.firstOrNull { it.id == item.wardrobeId }?.category
            ?.takeIf(CategoryCatalog::isWardrobeType) ?: item.category
        commit(current.copy(drafts = current.drafts.filterNot { it.id == item.id } + item.copy(category = category)))
    }
    @Synchronized fun deleteDraft(id: String) { commit(current.copy(drafts = current.drafts.filterNot { it.id == id })) }
    @Synchronized internal fun deleteDraft(expected: WardrobeItem) {
        require(current.drafts.firstOrNull { it.id == expected.id } == expected) { "草稿已变化，请重新确认" }
        deleteDraft(expected.id)
    }
    @Synchronized fun reorderWardrobes(ids: List<String>) {
        requirePermutation(ids, current.wardrobes.map { it.id })
        val byId = current.wardrobes.associateBy { it.id }
        commit(current.copy(wardrobes = ids.mapIndexed { index, id -> byId.getValue(id).copy(order = index) }))
    }
    @Synchronized fun reorderItems(wardrobeId: String, ids: List<String>) {
        require(current.wardrobes.any { it.id == wardrobeId }) { "衣柜不存在" }
        requirePermutation(ids, current.items.filter { it.wardrobeId == wardrobeId }.map { it.id })
        val positions = ids.withIndex().associate { it.value to it.index }
        commit(current.copy(items = current.items.map { item ->
            if (item.wardrobeId == wardrobeId) item.copy(order = positions.getValue(item.id)) else item
        }))
    }
    @Synchronized fun updatePreferences(hideAmounts: Boolean = current.hideAmounts, columns: Int = current.columns, nickname: String = current.nickname) {
        require(columns == 2 || columns == 3) { "请选择两列或三列" }
        commit(current.copy(hideAmounts = hideAmounts, columns = columns, nickname = nickname))
    }
    @Synchronized fun selectWardrobe(id: String) {
        require(current.wardrobes.any { it.id == id }) { "衣柜不存在" }
        if (current.selectedWardrobeId != id) commit(current.copy(selectedWardrobeId = id))
    }
    private fun requirePermutation(ids: List<String>, expected: List<String>) {
        require(ids.size == expected.size && ids.toSet().size == ids.size && ids.toSet() == expected.toSet()) { "排序必须包含当前列表的全部物品，且不能重复" }
    }
    private fun normalizeWardrobes(values: List<Wardrobe>) = values.sortedBy { it.order }.mapIndexed { index, value -> value.copy(order = index) }
    private fun normalizeItems(values: List<WardrobeItem>) = values.groupBy { it.wardrobeId }.values.flatMap { group ->
        group.sortedBy { it.order }.mapIndexed { index, value -> value.copy(order = index) }
    }
    private fun snapshot(value: WardrobeState) = value.copy(
        wardrobes = value.wardrobes.map { it.copy() }, items = value.items.map(::snapshotItem), drafts = value.drafts.map(::snapshotItem)
    )
    private fun snapshotItem(value: WardrobeItem) = value.copy(
        attributes = value.attributes.toMap(), photos = value.photos.toList(),
        parts = value.parts.map { it.copy(attributes = it.attributes.toMap()) }, payments = value.payments.map { it.copy() },
        purchaseGroups = value.purchaseGroups.map { group ->
            group.copy(partIds = group.partIds.toList(), payments = group.payments.map { it.copy() })
        }
    )
    private fun validateState(value: WardrobeState) {
        fun validIds(ids: List<String>) {
            require(ids.all { it.isNotBlank() } && ids.toSet().size == ids.size) { "数据中存在重复或无效标识" }
        }
        validIds(value.wardrobes.map { it.id }); validIds(value.items.map { it.id }); validIds(value.drafts.map { it.id })
        require(value.wardrobes.all { it.name.isNotBlank() }) { "衣柜名称缺失" }
        require(value.columns == 2 || value.columns == 3) { "网格列数无效" }
        val wardrobeIds = value.wardrobes.map { it.id }.toSet()
        value.items.forEach {
            require(it.wardrobeId in wardrobeIds && it.name.isNotBlank()) { "物品所属衣柜或名称缺失" }
            PaymentCalculator.calculate(it)
        }
    }
    private fun readState(): WardrobeState {
        val backup = File(dataFile.path + ".bak")
        val staging = File(dataFile.path + ".new")
        if (!dataFile.exists() && !backup.exists() && !staging.exists()) return WardrobeState()
        return try {
            val text = atomicFile.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
            val loaded = json.decode(text)
            validateState(loaded)
            snapshot(loaded)
        } catch (error: Exception) { throw IOException("本地衣柜数据读取失败，原文件已保留，请勿覆盖", error) }
    }
    private fun commit(value: WardrobeState) {
        val candidate = snapshot(value)
        validateState(candidate)
        if (room != null) room.commit(current, candidate) else writeLegacy(candidate)
        current = candidate
    }

    private fun writeLegacy(candidate: WardrobeState) {
        val bytes = json.encode(candidate)
        var output: FileOutputStream? = null
        try {
            output = atomicFile.startWrite(); output.write(bytes); output.fd.sync(); atomicFile.finishWrite(output)
        } catch (error: Exception) {
            if (output != null) atomicFile.failWrite(output)
            throw IOException("本地保存失败，内存中的原记录未改变", error)
        }
    }
    companion object { const val FILE_NAME = "wardrobe_state.json" }
}

// Reuse the legacy field codecs for nested lists. Scalar fields live in Room columns.
internal class WardrobeJson {
    fun decode(text: String): WardrobeState {
        val root = JSONObject(text)
        require(root.getInt("version") in 1..3) { "不支持的数据版本" }
        return WardrobeState(
            wardrobes = readObjects(root.getJSONArray("wardrobes"), ::wardrobeFromJson),
            items = readObjects(root.getJSONArray("items"), ::itemFromJson),
            drafts = readObjects(root.getJSONArray("drafts"), ::itemFromJson),
            hideAmounts = root.optBoolean("hideAmounts", false),
            columns = root.optInt("columns", 3), nickname = root.optString("nickname", "我的衣橱"),
            selectedWardrobeId = nullableString(root, "selectedWardrobeId")
        )
    }

    fun encode(candidate: WardrobeState): ByteArray {
        val root = JSONObject().apply {
            val hasPurchaseGroups = (candidate.items + candidate.drafts).any { it.purchaseGroups.isNotEmpty() }
            put("version", if (hasPurchaseGroups) 3 else 2)
            put("wardrobes", writeObjects(candidate.wardrobes, ::wardrobeToJson))
            put("items", writeObjects(candidate.items, ::itemToJson)); put("drafts", writeObjects(candidate.drafts, ::itemToJson))
            put("hideAmounts", candidate.hideAmounts); put("columns", candidate.columns); put("nickname", candidate.nickname)
            put("selectedWardrobeId", candidate.selectedWardrobeId ?: JSONObject.NULL)
        }
        return root.toString().toByteArray(Charsets.UTF_8)
    }

    @TypeConverter fun encodeAttributes(value: Map<String, String>): String = JSONObject(value).toString()
    @TypeConverter fun decodeAttributes(text: String): Map<String, String> = readMap(JSONObject(text))
    @TypeConverter fun encodePhotos(value: List<String>): String = JSONArray(value).toString()
    @TypeConverter fun decodePhotos(text: String): List<String> = readStrings(JSONArray(text))
    @TypeConverter fun encodeParts(value: List<ItemPart>): String = writeObjects(value, ::partToJson).toString()
    @TypeConverter fun decodeParts(text: String): List<ItemPart> = readObjects(JSONArray(text), ::partFromJson)
    @TypeConverter fun encodePayments(value: List<PaymentEntry>): String = writeObjects(value, ::paymentToJson).toString()
    @TypeConverter fun decodePayments(text: String): List<PaymentEntry> = readObjects(JSONArray(text), ::paymentFromJson)
    @TypeConverter fun encodeGroups(value: List<PurchaseGroup>): String = writeObjects(value, ::purchaseGroupToJson).toString()
    @TypeConverter fun decodeGroups(text: String): List<PurchaseGroup> = readObjects(JSONArray(text), ::purchaseGroupFromJson)

    private fun wardrobeToJson(value: Wardrobe) = JSONObject().apply {
        put("id", value.id); put("name", value.name); put("description", value.description); put("category", value.category)
        put("cover", value.cover ?: JSONObject.NULL); put("order", value.order)
        put("background", value.background ?: JSONObject.NULL); put("createdAt", value.createdAt ?: JSONObject.NULL)
    }
    private fun wardrobeFromJson(value: JSONObject) = Wardrobe(
        id = value.getString("id"), name = value.getString("name"),
        description = value.optString("description", ""), cover = nullableString(value, "cover"), order = value.optInt("order", 0),
        background = nullableString(value, "background"), createdAt = nullableLong(value, "createdAt"), category = value.optString("category", "")
    )
    private fun itemToJson(value: WardrobeItem) = JSONObject().apply {
        put("id", value.id); put("wardrobeId", value.wardrobeId); put("name", value.name)
        put("category", value.category); put("isSet", value.isSet); put("size", value.size); put("status", value.status)
        put("priceCents", value.priceCents ?: JSONObject.NULL); put("pricingMode", value.pricingMode)
        put("shippingMode", value.shippingMode); put("shippingCents", value.shippingCents ?: JSONObject.NULL)
        put("shop", value.shop); put("brand", value.brand); put("platform", value.platform); put("link", value.link)
        put("color", value.color); put("notes", value.notes); put("tags", value.tags)
        put("attributes", JSONObject(value.attributes)); put("photos", JSONArray(value.photos))
        put("parts", writeObjects(value.parts, ::partToJson)); put("payments", writeObjects(value.payments, ::paymentToJson))
        put("purchaseGroups", writeObjects(value.purchaseGroups, ::purchaseGroupToJson))
        put("createdAt", value.createdAt); put("order", value.order); put("splitSizing", value.splitSizing)
    }
    private fun itemFromJson(value: JSONObject) = WardrobeItem(
        id = value.getString("id"), wardrobeId = value.optString("wardrobeId", ""), name = value.optString("name", ""),
        category = value.optString("category", "汉服"), isSet = value.optBoolean("isSet", false), size = value.optString("size", ""),
        status = value.optString("status", "待入定"), priceCents = nullableLong(value, "priceCents"),
        pricingMode = value.optString("pricingMode", "整套计价"), shippingMode = value.optString("shippingMode", "待确认"),
        shippingCents = nullableLong(value, "shippingCents"), shop = value.optString("shop", ""), brand = value.optString("brand", ""),
        platform = value.optString("platform", ""), link = value.optString("link", ""), color = value.optString("color", ""),
        notes = value.optString("notes", ""), tags = value.optString("tags", ""), attributes = readMap(value.getJSONObject("attributes")),
        photos = readStrings(value.getJSONArray("photos")), parts = readObjects(value.getJSONArray("parts"), ::partFromJson),
        payments = readObjects(value.getJSONArray("payments"), ::paymentFromJson), createdAt = value.getLong("createdAt"), order = value.optInt("order", 0),
        splitSizing = if (value.has("splitSizing")) value.getBoolean("splitSizing")
            else readObjects(value.getJSONArray("parts"), ::partFromJson).any { it.sizeOverride != null },
        purchaseGroups = if (value.has("purchaseGroups")) readObjects(value.getJSONArray("purchaseGroups"), ::purchaseGroupFromJson)
            else emptyList()
    )
    private fun purchaseGroupToJson(value: PurchaseGroup) = JSONObject().apply {
        put("id", value.id); put("name", value.name); put("partIds", JSONArray(value.partIds)); put("status", value.status)
        put("priceCents", value.priceCents ?: JSONObject.NULL); put("shippingMode", value.shippingMode)
        put("shippingCents", value.shippingCents ?: JSONObject.NULL)
        put("payments", writeObjects(value.payments, ::paymentToJson))
    }
    private fun purchaseGroupFromJson(value: JSONObject) = PurchaseGroup(
        id = value.getString("id"), name = value.optString("name", ""), partIds = readStrings(value.getJSONArray("partIds")),
        status = value.optString("status", "待入定"), priceCents = nullableLong(value, "priceCents"),
        shippingMode = value.optString("shippingMode", "包邮"), shippingCents = nullableLong(value, "shippingCents"),
        payments = readObjects(value.getJSONArray("payments"), ::paymentFromJson)
    )
    private fun partToJson(value: ItemPart) = JSONObject().apply {
        put("id", value.id); put("name", value.name); put("sizeOverride", value.sizeOverride ?: JSONObject.NULL)
        put("attributes", JSONObject(value.attributes)); put("priceCents", value.priceCents ?: JSONObject.NULL)
    }
    private fun partFromJson(value: JSONObject) = ItemPart(
        id = value.getString("id"), name = value.optString("name", ""), sizeOverride = nullableString(value, "sizeOverride"),
        attributes = readMap(value.getJSONObject("attributes")), priceCents = nullableLong(value, "priceCents")
    )
    private fun paymentToJson(value: PaymentEntry) = JSONObject().apply {
        put("id", value.id); put("type", value.type); put("amountCents", value.amountCents ?: JSONObject.NULL)
        put("paid", value.paid); put("creditToGoods", value.creditToGoods); put("date", value.date); put("note", value.note); put("dueDate", value.dueDate); put("label", value.label)
    }
    private fun paymentFromJson(value: JSONObject) = PaymentEntry(
        id = value.getString("id"), type = value.optString("type", "尾款"), amountCents = nullableLong(value, "amountCents"),
        paid = value.optBoolean("paid", false), creditToGoods = value.optBoolean("creditToGoods", true), date = value.optString("date", ""),
        note = value.optString("note", ""), label = value.optString("label", ""),
        dueDate = if (value.has("dueDate")) value.optString("dueDate", "")
            else if (!value.optBoolean("paid", false)) value.optString("date", "") else ""
    )
    private fun nullableLong(value: JSONObject, key: String): Long? = if (!value.has(key) || value.isNull(key)) null else value.getLong(key)
    private fun nullableString(value: JSONObject, key: String): String? = if (!value.has(key) || value.isNull(key)) null else value.getString(key)
    private fun readMap(value: JSONObject): Map<String, String> = buildMap {
        val keys = value.keys()
        while (keys.hasNext()) { val key = keys.next(); put(key, value.getString(key)) }
    }
    private fun readStrings(value: JSONArray): List<String> = (0 until value.length()).map { value.getString(it) }
    private fun <T> readObjects(value: JSONArray, decode: (JSONObject) -> T): List<T> = (0 until value.length()).map { decode(value.getJSONObject(it)) }
    private fun <T> writeObjects(values: List<T>, encode: (T) -> JSONObject): JSONArray = JSONArray().apply { values.forEach { put(encode(it)) } }
}
