package com.example.wardrobe.data

import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.WardrobeState

/** Used only on the serial storage queue. Publish the new revision after commit succeeds. */
internal class RoomWardrobeStorage(
    private val dao: WardrobeDao,
    private val transaction: (() -> Unit) -> Unit
) {
    constructor(database: WardrobeDatabase) : this(database.wardrobeDao(),
        { work -> database.runInTransaction(Runnable { work() }) })

    private var revision = 0L

    fun open(readLegacy: () -> WardrobeState, validate: (WardrobeState) -> Unit): WardrobeState {
        lateinit var result: WardrobeState
        var openedRevision = 0L
        transaction {
            val saved = dao.preferences()
            if (saved == null) {
                check(dao.wardrobes().isEmpty() && dao.entries(false).isEmpty() && dao.entries(true).isEmpty()) {
                    "数据库缺少偏好记录，已停止导入以保护现有数据"
                }
                val legacy = readLegacy()
                validate(legacy)
                writeChanges(WardrobeState(), legacy)
                dao.savePreferences(legacy.preferences(1))
                result = load(checkNotNull(dao.preferences()))
                check(result == legacy) { "迁移校验失败，已保留原有文件" }
                openedRevision = 1
            } else {
                result = load(saved)
                validate(result)
                openedRevision = saved.revision
            }
        }
        revision = openedRevision
        return result
    }

    private fun load(saved: PreferencesRow) = WardrobeState(
        wardrobes = dao.wardrobes().map { it.wardrobe },
        items = dao.entries(false).map { it.item },
        drafts = dao.entries(true).map { it.item },
        hideAmounts = saved.hideAmounts, columns = saved.columns, nickname = saved.nickname,
        selectedWardrobeId = saved.selectedWardrobeId
    )

    fun commit(before: WardrobeState, after: WardrobeState) {
        val next = revision + 1
        transaction {
            check(revision > 0 && dao.preferences()?.revision == revision) { "衣柜数据已更新，请重新打开后再保存" }
            writeChanges(before, after)
            dao.savePreferences(after.preferences(next))
        }
        revision = next
    }

    private fun writeChanges(before: WardrobeState, after: WardrobeState) {
        sync(before.wardrobes, after.wardrobes, { it.id }, ::WardrobeRow, dao::saveWardrobes, dao::deleteWardrobes)
        fun entries(old: List<WardrobeItem>, new: List<WardrobeItem>, draft: Boolean) {
            sync(old, new, { it.id }, { item, index -> EntryRow(item, draft, index) }, dao::saveEntries, dao::deleteEntries)
        }
        entries(before.items, after.items, false)
        entries(before.drafts, after.drafts, true)
    }

    private fun <T, R : Any> sync(old: List<T>, new: List<T>, id: (T) -> String, row: (T, Int) -> R,
        save: (List<R>) -> Unit, delete: (List<R>) -> Unit) {
        if (old == new) return
        val remaining = old.indices.associateByTo(mutableMapOf()) { id(old[it]) }
        val changed = new.mapIndexedNotNull { index, value ->
            val previous = remaining.remove(id(value))
            if (previous == index && old[index] == value) null else row(value, index)
        }
        if (remaining.isNotEmpty()) delete(remaining.values.map { row(old[it], it) })
        if (changed.isNotEmpty()) save(changed)
    }
}
