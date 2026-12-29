package com.example.wardrobe

import com.example.wardrobe.data.EntryRow
import com.example.wardrobe.data.PreferencesRow
import com.example.wardrobe.data.RoomWardrobeStorage
import com.example.wardrobe.data.WardrobeDao
import com.example.wardrobe.data.WardrobeRow
import com.example.wardrobe.model.ItemPart
import com.example.wardrobe.model.PaymentEntry
import com.example.wardrobe.model.PurchaseGroup
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.WardrobeState
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class WardrobeStorageTest {
    // Model only DAO keys, row order and transaction boundaries. Android tests exercise real SQL.
    private class MemoryDao : WardrobeDao {
        private var closets = emptyMap<String, WardrobeRow>()
        private var records = emptyMap<Pair<String, Boolean>, EntryRow>()
        var metadata: PreferencesRow? = null
        var rowChanges = 0
        var skipEntries = false
        var failCommit = false

        fun transaction(block: () -> Unit) {
            val previous = metadata
            val oldClosets = closets
            val oldRecords = records
            try {
                block()
                if (failCommit) throw IOException("事务提交失败")
            } catch (error: Throwable) {
                metadata = previous
                closets = oldClosets
                records = oldRecords
                throw error
            }
        }

        override fun preferences() = metadata
        override fun wardrobes() = closets.values.sortedBy { it.position }
        override fun entries(draft: Boolean) = records.values.filter { it.draft == draft }.sortedBy { it.position }
        override fun savePreferences(row: PreferencesRow) { metadata = row }

        override fun saveWardrobes(rows: List<WardrobeRow>) {
            rowChanges += rows.size
            closets = closets + rows.associateBy { it.wardrobe.id }
        }

        override fun saveEntries(rows: List<EntryRow>) {
            rowChanges += rows.size
            if (!skipEntries) records = records + rows.associateBy { it.item.id to it.draft }
        }

        override fun deleteWardrobes(rows: List<WardrobeRow>) {
            rowChanges += rows.size
            closets = closets - rows.map { it.wardrobe.id }.toSet()
        }

        override fun deleteEntries(rows: List<EntryRow>) {
            rowChanges += rows.size
            records = records - rows.map { it.item.id to it.draft }.toSet()
        }
    }

    private val dao = MemoryDao()
    private fun storage() = RoomWardrobeStorage(dao, dao::transaction)
    private val first = Wardrobe(name = "春", order = 7)
    private val second = Wardrobe(name = "冬", order = 1)
    private val part = ItemPart(name = "上衣", priceCents = 3500)
    private val group = PurchaseGroup(partIds = listOf(part.id), payments = listOf(PaymentEntry(amountCents = 2000)))
    private val item = WardrobeItem(name = "套装", wardrobeId = first.id, order = 6, photos = listOf("a.img", "b.img"),
        parts = listOf(part), purchaseGroups = listOf(group))
    private val another = WardrobeItem(name = "外套", wardrobeId = first.id, order = 0)
    private val legacy = WardrobeState(wardrobes = listOf(first, second), items = listOf(item, another),
        drafts = listOf(item.copy(name = "改名草稿")), hideAmounts = true, columns = 2,
        nickname = "旧衣橱", selectedWardrobeId = second.id)

    private fun reopen() = storage().open({ error("已迁移的数据库不应再读取旧文件") }, {})

    @Test fun importAndReopenKeepSameIdDraftSeparateFromThePublishedItem() {
        val writer = storage()
        assertEquals(legacy, writer.open({ legacy }, {}))
        assertEquals(1L, dao.preferences()!!.revision)
        assertEquals(legacy, reopen())
        val promoted = legacy.copy(items = listOf(legacy.drafts.single(), another), drafts = emptyList())
        writer.commit(legacy, promoted)
        assertEquals(promoted, reopen())
        assertTrue(dao.entries(true).isEmpty())
    }

    @Test fun preferenceChangesAndSingleEditsDoNotRewriteTheWholeCollection() {
        val writer = storage()
        writer.open({ legacy }, {})
        dao.rowChanges = 0
        val selected = legacy.copy(selectedWardrobeId = first.id)
        writer.commit(legacy, selected)
        assertEquals(0, dao.rowChanges)
        val edited = selected.copy(items = listOf(item.copy(notes = "只改备注"), another))
        writer.commit(selected, edited)
        assertEquals(1, dao.rowChanges)
        assertEquals(edited, reopen())
    }

    @Test fun reorderingListsPersistsTheirPositionsIndependentlyOfBusinessOrder() {
        val writer = storage()
        writer.open({ legacy }, {})
        val reversed = legacy.copy(wardrobes = legacy.wardrobes.reversed(), items = legacy.items.reversed())
        writer.commit(legacy, reversed)
        assertEquals(reversed, reopen())
    }

    @Test fun emptyDatabaseRemainsMigratedAfterRemovingAllRecords() {
        val writer = storage()
        writer.open({ legacy }, {})
        writer.commit(legacy, WardrobeState())
        assertEquals(WardrobeState(), reopen())
        assertEquals(2L, dao.preferences()!!.revision)
    }

    @Test fun invalidSourceDoesNotMarkTheDatabaseAsMigrated() {
        val writer = storage()
        assertThrows(IllegalArgumentException::class.java) {
            writer.open({ legacy }) { throw IllegalArgumentException("旧数据无效") }
        }
        assertNull(dao.preferences())
        assertEquals(0, dao.rowChanges)
        assertEquals(legacy, writer.open({ legacy }, {}))
    }

    @Test fun incompleteMigrationRollsBackAndCanBeRetried() {
        dao.skipEntries = true
        assertThrows(IllegalStateException::class.java) { storage().open({ legacy }, {}) }
        assertTrue(dao.wardrobes().isEmpty())
        assertNull(dao.preferences())
        dao.skipEntries = false
        assertEquals(legacy, storage().open({ legacy }, {}))
        assertEquals(1L, dao.preferences()!!.revision)
    }

    @Test fun existingRowsWithoutPreferencesMustNotBeReplacedByTheLegacyFile() {
        storage().open({ legacy }, {})
        dao.metadata = null
        assertThrows(IllegalStateException::class.java) { storage().open({ WardrobeState() }, {}) }
        assertEquals(legacy.items, dao.entries(false).map { it.item })
        assertNull(dao.preferences())
    }

    @Test fun failedCommitDoesNotAdvanceTheRevisionAndTheSameWriterCanRetry() {
        val writer = storage()
        writer.open({ legacy }, {})
        val after = legacy.copy(items = listOf(another), drafts = emptyList())
        dao.failCommit = true
        assertThrows(IOException::class.java) { writer.commit(legacy, after) }
        dao.failCommit = false
        assertEquals(legacy, reopen())
        assertEquals(1L, dao.preferences()!!.revision)
        writer.commit(legacy, after)
        assertEquals(after, reopen())
        assertEquals(2L, dao.preferences()!!.revision)
    }

    @Test fun staleWriterCannotOverwriteANewerRevision() {
        val writer = storage()
        val stale = storage()
        writer.open({ legacy }, {})
        stale.open({ legacy }, {})
        val moved = legacy.copy(items = listOf(item.copy(wardrobeId = second.id), another))
        writer.commit(legacy, moved)
        val edited = legacy.copy(items = listOf(item.copy(notes = "旧表单"), another))
        assertThrows(IllegalStateException::class.java) { stale.commit(legacy, edited) }
        assertEquals(moved, reopen())
        assertEquals(2L, dao.preferences()!!.revision)
    }
}
