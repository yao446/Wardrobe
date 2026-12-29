package com.example.wardrobe

import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.wardrobe.data.WardrobeDatabase
import com.example.wardrobe.data.WardrobeStore
import com.example.wardrobe.model.ItemPart
import com.example.wardrobe.model.PaymentEntry
import com.example.wardrobe.model.PurchaseGroup
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.WardrobeState
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

// A filesDir override alone cannot isolate a Room database. Tests explicitly inject their own.
internal class TestWardrobeDatabases {
    private val active = mutableMapOf<Context, WardrobeDatabase>()

    @Synchronized fun open(context: Context): WardrobeDatabase {
        check(Looper.myLooper() != Looper.getMainLooper())
        active.remove(context)?.close()
        return Room.inMemoryDatabaseBuilder(context, WardrobeDatabase::class.java).build().also { active[context] = it }
    }

    @Synchronized fun store(context: Context) = WardrobeStore(context, active[context] ?: open(context))

    @Synchronized fun close() {
        active.values.forEach { it.close() }
        active.clear()
    }
}

@RunWith(AndroidJUnit4::class)
class WardrobeMigrationTest {
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val token = "wardrobe-migration-${UUID.randomUUID()}"
    private val folder = File(base.cacheDir, token).apply { check(mkdirs()) }
    private val context = object : ContextWrapper(base) {
        override fun getFilesDir() = folder
        override fun getApplicationContext(): Context = this
    }
    private val json = File(folder, WardrobeStore.FILE_NAME)

    private fun withDatabase(block: (WardrobeDatabase) -> Unit) {
        val db = WardrobeDatabase.open(context, "$token.db")
        try { block(db) } finally { db.close() }
    }

    @Test fun importsV1WithoutRewritingTheLegacyFile() = importOldVersion(1)
    @Test fun importsV2WithoutRewritingTheLegacyFile() = importOldVersion(2)

    private fun importOldVersion(version: Int) {
        val old = WardrobeStore(context, null)
        val wardrobe = Wardrobe(name = "旧衣柜", cover = "cover.img")
        old.saveWardrobe(wardrobe)
        val item = WardrobeItem(wardrobeId = wardrobe.id, name = "旧物品", photos = listOf("a.img", "b.img"),
            payments = listOf(PaymentEntry(type = "尾款", date = "2026-12")))
        old.saveItem(item)
        old.saveDraft(item.copy(name = "同 ID 的草稿"))
        val root = JSONObject(json.readText()).put("version", version)
        for (key in listOf("items", "drafts")) {
            val row = root.getJSONArray(key).getJSONObject(0)
            row.remove("purchaseGroups")
            if (version == 1) row.getJSONArray("payments").getJSONObject(0).remove("dueDate")
        }
        val source = root.toString()
        json.writeText(source)
        val expected = WardrobeStore(context, null).state
        withDatabase { db ->
            val store = WardrobeStore(context, db)
            assertEquals(expected, store.state)
            assertEquals(if (version == 1) "2026-12" else "", store.state.items.single().payments.single().dueDate)
            store.updatePreferences(nickname = "迁移后修改")
        }
        withDatabase { db ->
            assertEquals(expected.copy(nickname = "迁移后修改"), WardrobeStore(context, db).state)
        }
        assertEquals(source, json.readText())
    }

    @Test fun v3PreservesGroupsPhotosDraftIdentityAndIndependentOrdersAcrossReopen() {
        val legacy = WardrobeStore(context, null)
        val first = Wardrobe(name = "一", background = "background.img")
        val second = Wardrobe(name = "二")
        legacy.saveWardrobe(first); legacy.saveWardrobe(second)
        legacy.reorderWardrobes(listOf(second.id, first.id))
        val part = ItemPart(name = "上衣", sizeOverride = "M")
        val group = PurchaseGroup(partIds = listOf(part.id), priceCents = 6000,
            payments = listOf(PaymentEntry(type = "定金", amountCents = 1000),
                PaymentEntry(type = "尾款", amountCents = 5000, dueDate = "2027-02")))
        val item = WardrobeItem(wardrobeId = first.id, name = "分组物品", photos = listOf("front.img", "back.img"),
            parts = listOf(part), purchaseGroups = listOf(group))
        val other = WardrobeItem(wardrobeId = first.id, name = "其他")
        legacy.saveItem(item); legacy.saveItem(other)
        legacy.reorderItems(first.id, listOf(other.id, item.id))
        legacy.saveDraft(item.copy(name = "尚未完成"))
        legacy.saveDraft(WardrobeItem(name = "未选衣柜的草稿"))
        legacy.selectWardrobe(second.id)
        legacy.updatePreferences(hideAmounts = true, columns = 2, nickname = "旧昵称")
        val source = json.readBytes()
        assertEquals(3, JSONObject(json.readText()).getInt("version"))
        withDatabase { db ->
            val store = WardrobeStore(context, db)
            assertEquals(legacy.state, store.state)
            store.deleteDraft(item.id)
        }
        withDatabase { db ->
            val expected = legacy.state.copy(drafts = legacy.state.drafts.drop(1))
            assertEquals(expected, WardrobeStore(context, db).state)
        }
        assertArrayEquals(source, json.readBytes())
    }

    @Test fun interruptedImportRollsBackRowsAndMarkerAndRetriesOnNextOpen() {
        val old = WardrobeStore(context, null)
        val wardrobe = Wardrobe(name = "回滚验证")
        old.saveWardrobe(wardrobe)
        old.saveItem(WardrobeItem(wardrobeId = wardrobe.id, name = "需要保留的物品"))
        val source = json.readBytes()
        withDatabase { db ->
            val sql = db.openHelper.writableDatabase
            // Only this test connection is affected. Closing it releases the temporary trigger.
            sql.execSQL("CREATE TEMP TRIGGER stop_import BEFORE INSERT ON preferences " +
                "BEGIN SELECT RAISE(ABORT, 'test interruption'); END")
            assertTrue(runCatching { WardrobeStore(context, db) }.isFailure)
            val dao = db.wardrobeDao()
            assertNull(dao.preferences())
            assertTrue(dao.wardrobes().isEmpty())
            assertTrue(dao.entries(false).isEmpty())
            assertTrue(dao.entries(true).isEmpty())
        }
        assertArrayEquals(source, json.readBytes())
        withDatabase { db -> assertEquals(old.state, WardrobeStore(context, db).state) }
    }

    @Test fun deletingTheLastWardrobeDoesNotReimportOldJsonOnReopen() {
        val old = WardrobeStore(context, null)
        val wardrobe = Wardrobe(name = "唯一衣柜")
        old.saveWardrobe(wardrobe)
        val source = json.readBytes()
        withDatabase { db -> WardrobeStore(context, db).deleteWardrobe(wardrobe.id) }
        withDatabase { db -> assertEquals(WardrobeState(), WardrobeStore(context, db).state) }
        assertArrayEquals(source, json.readBytes())
    }
}
