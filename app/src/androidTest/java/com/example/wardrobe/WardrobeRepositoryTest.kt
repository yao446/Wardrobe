package com.example.wardrobe

import android.content.ContextWrapper
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.wardrobe.data.LatestTask
import com.example.wardrobe.data.WardrobeRepository
import com.example.wardrobe.data.WardrobeStore
import com.example.wardrobe.domain.WardrobeQuery
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.WardrobeState
import com.example.wardrobe.viewmodel.WardrobeFilters
import com.example.wardrobe.viewmodel.selectDefaultIfMissing
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class WardrobeRepositoryTest {
    private val databases = TestWardrobeDatabases()
    @After fun closeDatabases() = databases.close()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private class IsolatedContext : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
        private val folder = File(cacheDir, "repository-" + UUID.randomUUID()).apply { mkdirs() }
        @Volatile var openedOnMain = false
        override fun getFilesDir(): File {
            if (Looper.myLooper() == Looper.getMainLooper()) openedOnMain = true
            return folder
        }
    }

    @Test fun storageIsSerialAndSnapshotsPrecedeMainCallbacks() {
        val context = IsolatedContext()
        val done = CountDownLatch(2)
        val wardrobe = Wardrobe(name = "汉服")
        val observed = mutableListOf<String>()
        lateinit var repository: WardrobeRepository
        instrumentation.runOnMainSync {
            repository = WardrobeRepository(context, databaseFactory = databases::open)
            repository.write({
                check(Looper.myLooper() != Looper.getMainLooper())
                saveWardrobe(wardrobe)
            }) {
                if (it.isSuccess && Looper.myLooper() == Looper.getMainLooper())
                    observed.add(repository.updates.value!!.wardrobes.single().name)
                done.countDown()
            }
            repository.write({
                saveWardrobe(state.wardrobes.single().copy(name = "春日"))
            }) {
                if (it.isSuccess) observed.add(repository.updates.value!!.wardrobes.single().name)
                done.countDown()
            }
        }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertFalse(context.openedOnMain)
        assertEquals(listOf("汉服", "春日"), observed)
        assertEquals("春日", databases.store(context).state.wardrobes.single().name)
    }

    @Test fun rejectedWriteDoesNotPublishOrReplaceTheLastSnapshot() {
        val context = IsolatedContext()
        val repository = WardrobeRepository(context, databaseFactory = databases::open)
        val done = CountDownLatch(1)
        var saved: WardrobeState? = null
        var failed = false
        repository.write({ updatePreferences(nickname = "保留我") }) {
            saved = repository.updates.value
        }
        repository.write({ updatePreferences(columns = 0) }) {
            failed = it.isFailure
            done.countDown()
        }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertTrue(failed)
        assertSame(saved, repository.updates.value)
        assertEquals("保留我", databases.store(context).state.nickname)
    }

    @Test fun queuedDeletionCannotDiscardANewerDraftWithTheSameId() {
        val context = IsolatedContext()
        val repository = WardrobeRepository(context, databaseFactory = databases::open)
        val draft = WardrobeItem(name = "草稿", notes = "先前显示的内容")
        val edited = draft.copy(notes = "刚刚修改的内容")
        val done = CountDownLatch(1)
        var failure: Throwable? = null
        repository.write({ saveDraft(draft) }) {}
        repository.write({ saveDraft(edited) }) {}
        repository.write({ deleteDraft(draft) }) {
            failure = it.exceptionOrNull()
            done.countDown()
        }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertTrue(failure is IllegalArgumentException)
        assertEquals(edited, repository.updates.value!!.drafts.single())
        val reopened = databases.store(context)
        assertEquals(edited, reopened.state.drafts.single())
        reopened.deleteDraft(edited)
        assertTrue(databases.store(context).state.drafts.isEmpty())
    }

    @Test fun databaseWriteFailureDoesNotPublishOrReplaceTheLastSnapshot() {
        val context = IsolatedContext()
        val wardrobe = Wardrobe(name = "已提交")
        val repository = WardrobeRepository(context, databaseFactory = {
            databases.open(it).also { db ->
                db.openHelper.writableDatabase.execSQL("CREATE TEMP TRIGGER reject_item BEFORE INSERT ON entries " +
                    "BEGIN SELECT RAISE(ABORT, 'test write failure'); END")
            }
        })
        val done = CountDownLatch(1)
        var saved: WardrobeState? = null
        var failed = false
        repository.write({ saveWardrobe(wardrobe) }) { result ->
            if (result.isSuccess) saved = repository.updates.value
        }
        repository.write({ saveItem(WardrobeItem(name = "不可保存", wardrobeId = wardrobe.id)) }) {
            failed = it.isFailure
            done.countDown()
        }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertNotNull(saved)
        assertTrue(failed)
        assertSame(saved, repository.updates.value)
        assertEquals(saved, databases.store(context).state)
    }

    @Test fun corruptInputNeverBecomesAnEmptyWritableCloset() {
        val context = IsolatedContext()
        val data = File(context.filesDir, WardrobeStore.FILE_NAME)
        data.writeText("corrupt")
        val repository = WardrobeRepository(context, databaseFactory = databases::open)
        val done = CountDownLatch(1)
        var rejected = false
        repository.write({ saveWardrobe(Wardrobe(name = "不应落盘")) }) {
            rejected = it.isFailure
            done.countDown()
        }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertTrue(rejected)
        assertNotNull(repository.loadError.value)
        assertNull(repository.updates.value)
        assertEquals("corrupt", data.readText())
    }

    @Test fun openingAgainAfterTransientFailureUsesTheExistingRecords() {
        val context = IsolatedContext()
        val data = File(context.filesDir, WardrobeStore.FILE_NAME)
        WardrobeStore(context, null).saveWardrobe(Wardrobe(name = "保留旧数据"))
        val good = data.readBytes()
        data.writeText("corrupt")
        val repository = WardrobeRepository(context, databaseFactory = databases::open)
        val failed = CountDownLatch(1)
        repository.write({ updatePreferences(nickname = "失败") }) { failed.countDown() }
        assertTrue(failed.await(10, TimeUnit.SECONDS))
        assertNotNull(repository.loadError.value)
        data.writeBytes(good)
        val done = CountDownLatch(1)
        instrumentation.runOnMainSync {
            repository.retryFailedOpen(context)
            repository.write({ updatePreferences(nickname = "重试") }) { done.countDown() }
        }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertNull(repository.loadError.value)
        assertEquals("保留旧数据", repository.updates.value!!.wardrobes.single().name)
        assertEquals("重试", repository.updates.value!!.nickname)
    }

    @Test fun cancelledCalculationsCannotReplaceTheNewerResult() {
        val started = CountDownLatch(1)
        val oldFinished = CountDownLatch(1)
        val release = CountDownLatch(1)
        val received = CountDownLatch(1)
        val results = mutableListOf<Int>()
        val task = LatestTask<Int>()
        instrumentation.runOnMainSync {
            task.submit({
                started.countDown()
                try { release.await(5, TimeUnit.SECONDS) } catch (_: InterruptedException) { }
                oldFinished.countDown()
                1
            }) { results.add(it) }
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        instrumentation.runOnMainSync {
            task.submit({ 2 }) { results.add(it); received.countDown() }
        }
        release.countDown()
        assertTrue(received.await(5, TimeUnit.SECONDS))
        assertTrue(oldFinished.await(5, TimeUnit.SECONDS))
        instrumentation.waitForIdleSync()
        assertEquals(listOf(2), results)
    }

    @Test fun lateDefaultSelectionCannotReplaceACommittedChoice() {
        val store = databases.store(IsolatedContext())
        val first = Wardrobe(name = "甲")
        val second = Wardrobe(name = "乙")
        store.saveWardrobe(first)
        store.saveWardrobe(second)
        store.selectDefaultIfMissing()
        assertEquals(first.id, store.state.selectedWardrobeId)
        store.selectWardrobe(second.id)
        store.selectDefaultIfMissing()
        assertEquals(second.id, store.state.selectedWardrobeId)
    }

    @Test fun backgroundProjectionPreservesSearchScopeHiddenAmountsAndCoverOrder() {
        val first = Wardrobe(name = "甲", category = "汉服")
        val second = Wardrobe(name = "乙")
        val rows = listOf(
            WardrobeItem(name = "长衫", wardrobeId = first.id, photos = listOf("b"), order = 2),
            WardrobeItem(name = "马面裙", wardrobeId = first.id, photos = listOf("a"), priceCents = 500L),
            WardrobeItem(name = "长衫", wardrobeId = second.id, priceCents = 200L)
        )
        val snapshot = WardrobeState(wardrobes = listOf(first, second), items = rows, hideAmounts = true)
        val filters = WardrobeFilters(first.id, false, "长衫", "全部状态", "", "", "", "", "", "", "", WardrobeQuery.PRICE_LOW)
        val local = filters.build(snapshot)
        assertEquals("a", local.firstPhoto)
        assertEquals(2, local.count)
        assertEquals(listOf(rows[0]), local.rows)
        assertEquals("金额已隐藏", local.labels.single().price)
        assertEquals(listOf(rows[2], rows[0]), filters.copy(allItems = true).build(snapshot).rows)
    }
}
