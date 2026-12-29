package com.example.wardrobe

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Looper
import android.widget.ImageView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.wardrobe.data.AppExecutors
import com.example.wardrobe.data.ImageStore
import com.example.wardrobe.data.ProfileStore
import com.example.wardrobe.domain.ImageCropGeometry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ImageStoreTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val base = instrumentation.targetContext
    private val root = File(base.cacheDir, "wardrobe-test-${UUID.randomUUID()}").apply { check(mkdirs()) }
    private val thumbnails = File(root, "cache/wardrobe_thumbnails_v1")
    @Volatile private var accessedOnMain = false

    private fun isolatedContext() = object : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir() = directory("files")
        override fun getCacheDir() = directory("cache")
        private fun directory(name: String): File {
            if (Looper.myLooper() == Looper.getMainLooper()) accessedOnMain = true
            return File(root, name)
        }
    }

    private class Probe(context: Context) : ImageView(context) {
        var ready = CountDownLatch(1)
        var bitmap: Bitmap? = null
        var placeholders = 0
        var errors = 0
        var deliveries = 0

        override fun setImageBitmap(bm: Bitmap?) {
            super.setImageBitmap(bm)
            bitmap = bm
            deliveries++
            ready.countDown()
        }

        override fun setImageResource(resId: Int) {
            super.setImageResource(resId)
            if (resId == android.R.drawable.ic_menu_gallery) placeholders++
            if (resId == android.R.drawable.stat_notify_error) {
                errors++
                ready.countDown()
            }
        }

        fun awaitResult() = assertTrue("图片请求未结束", ready.await(10, TimeUnit.SECONDS))
    }

    private fun <T> onMain(block: () -> T): T {
        val task = FutureTask<T> { block() }
        instrumentation.runOnMainSync(task)
        return task.get()
    }

    private fun capture(store: ImageStore, width: Int = 768): String {
        val input = Bitmap.createBitmap(width, 384, Bitmap.Config.ARGB_8888)
        return try {
            input.eraseColor(Color.RED)
            store.importCapture(input).also { assertFalse(input.isRecycled) }
        } finally { input.recycle() }
    }

    private fun load(store: ImageStore, name: String, edge: Int = 192): Probe {
        val view = onMain { Probe(base).also { store.loadThumbnail(name, it, edge) } }
        view.awaitResult()
        return view
    }

    private fun awaitDisk(done: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!done() && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue("未观察到后台缓存写入或淘汰", done())
    }

    @Test fun avatarAndSignatureSurviveReopeningAndCanBeReset() {
        val store = ProfileStore(isolatedContext())
        assertEquals(ProfileStore.Details("每一件喜欢，都值得被好好记住。"), store.load())
        val avatar = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        avatar.eraseColor(Color.MAGENTA)
        avatar.setPixel(5, 7, Color.TRANSPARENT)
        val signature = "春日衣橱 🌸"
        var saves = 0
        store.save(ProfileStore.Details(signature, avatar)) { saves++ }
        assertEquals(1, saves)
        val reopened = ProfileStore(isolatedContext()).load()
        assertEquals(signature, reopened.signature)
        val saved = requireNotNull(reopened.avatar)
        assertEquals(48, saved.width)
        assertEquals(Color.TRANSPARENT, saved.getPixel(5, 7))
        assertEquals(Color.MAGENTA, saved.getPixel(7, 5))
        assertFalse(avatar.isRecycled)
        store.save(ProfileStore.Details())
        assertEquals(ProfileStore.Details(), ProfileStore(isolatedContext()).load())
        assertFalse(File(root, "files/wardrobe_images").exists())
    }

    @Test fun nicknameFailureRestoresTheOldProfileWithoutChangingCollectionPhotos() {
        val images = ImageStore(isolatedContext())
        val name = capture(images)
        val original = images.file(name)!!.readBytes()
        val store = ProfileStore(isolatedContext())
        val avatar = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        store.save(ProfileStore.Details("原签名", avatar))
        val failure = IOException("模拟昵称写入失败")
        val error = runCatching { store.save(ProfileStore.Details("新签名")) { throw failure } }
        assertSame(failure, error.exceptionOrNull())
        val restored = ProfileStore(isolatedContext()).load()
        assertEquals("原签名", restored.signature)
        assertEquals(Color.RED, restored.avatar!!.getPixel(8, 8))
        assertArrayEquals(original, images.file(name)!!.readBytes())
        assertEquals(listOf(name), File(root, "files/wardrobe_images").list()!!.toList())
    }

    @Test fun invalidAvatarDoesNotPublishNicknameAndDamagedProfileIsRejected() {
        val store = ProfileStore(isolatedContext())
        val previous = ProfileStore.Details("原签名")
        store.save(previous)
        val large = Bitmap.createBitmap(513, 513, Bitmap.Config.ARGB_8888)
        try {
            val failure = runCatching { store.save(ProfileStore.Details("新签名", large)) { fail("不应提交昵称") } }
            assertTrue(failure.exceptionOrNull() is IOException)
            assertEquals(previous, store.load())
        } finally { large.recycle() }
        val file = File(root, "files/wardrobe_profile.bin")
        file.writeBytes(byteArrayOf(1, 0, 0, 1, 7))
        assertTrue(runCatching { store.load() }.exceptionOrNull() is IOException)
        RandomAccessFile(file, "rw").use { it.setLength(4L * 1024 * 1024 + 1) }
        assertTrue(runCatching { store.load() }.exceptionOrNull() is IOException)
    }

    @Test fun avatarCropUsesCoordinatesAfterClockwiseRotation() {
        val image = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888)
        image.eraseColor(Color.BLUE)
        val canvas = Canvas(image)
        val paint = Paint().apply { color = Color.RED }
        canvas.drawRect(0f, 0f, 64f, 32f, paint)
        paint.color = Color.YELLOW
        canvas.drawRect(0f, 32f, 64f, 64f, paint)
        val topHalf = ImageCropGeometry.Rect(0f, 0f, 1f, 0.5f)
        val avatar = ImageStore(isolatedContext()).cropAvatar(image, 1, topHalf)
        assertEquals(64, avatar.width)
        assertEquals(64, avatar.height)
        assertEquals(Color.YELLOW, avatar.getPixel(16, 32))
        assertEquals(Color.RED, avatar.getPixel(48, 32))
        assertFalse(image.isRecycled)
        assertEquals(Color.BLUE, image.getPixel(96, 32))
    }

    @Test fun avatarCropCapsTheSquareAndKeepsTheOriginal() {
        val image = Bitmap.createBitmap(1024, 640, Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(Color.GREEN)
            val avatar = ImageStore(isolatedContext()).cropAvatar(image, 0, ImageCropGeometry.Rect())
            assertEquals(512, avatar.width)
            assertEquals(512, avatar.height)
            assertEquals(Color.GREEN, avatar.getPixel(256, 256))
            assertFalse(image.isRecycled)
            assertFalse(File(root, "files/wardrobe_images").exists())
            avatar.recycle()
        } finally { image.recycle() }
    }

    @Test fun captureAndThumbnailPreserveTheOriginalAndFullPreview() {
        val name = capture(ImageStore(isolatedContext()))
        val store = onMain { ImageStore(isolatedContext()) }
        val thumb = load(store, name)
        assertEquals(192, thumb.bitmap!!.width)
        assertEquals(96, thumb.bitmap!!.height)
        val preview = onMain { Probe(base).also { store.loadInto(name, it) } }
        preview.awaitResult()
        assertEquals(768, preview.bitmap!!.width)
        assertEquals(name, onMain { preview.tag })
        assertEquals("image/jpeg", store.exportInfo(name).mimeType)
        assertEquals(File(root, "files/wardrobe_images/$name").canonicalFile, store.file(name))
        assertNull(store.file("../$name"))
        assertFalse(accessedOnMain)
    }

    @Test fun namedCaptureIsRecoverableAndCannotReplaceExistingFiles() {
        val store = ImageStore(isolatedContext())
        val name = "${UUID.randomUUID()}.img"
        val input = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        try {
            input.eraseColor(Color.RED)
            assertEquals(name, store.importCapture(input, name))
            val restored = ImageStore(isolatedContext())
            val original = restored.file(name)!!.readBytes()
            assertEquals("image/jpeg", restored.exportInfo(name).mimeType)
            input.eraseColor(Color.BLUE)
            assertTrue(runCatching { store.importCapture(input, name) }.exceptionOrNull() is IOException)
            assertTrue(runCatching { store.importCapture(input, "../$name") }.exceptionOrNull() is IllegalArgumentException)
            assertArrayEquals(original, restored.file(name)!!.readBytes())
            assertFalse(File(root, "files/wardrobe_images/$name.part").exists())
        } finally { input.recycle() }
    }

    @Test fun duplicateBindingsShareOneResultAndMemoryHitsSkipThePlaceholder() {
        val store = ImageStore(isolatedContext())
        val name = capture(store)
        val (a, b) = onMain {
            val first = Probe(base)
            val second = Probe(base)
            store.loadThumbnail(name, first, 192)
            store.loadThumbnail(name, second, 192)
            first to second
        }
        a.awaitResult(); b.awaitResult()
        assertSame(a.bitmap, b.bitmap)
        val cached = load(store, name)
        assertSame(a.bitmap, cached.bitmap)
        assertEquals(0, cached.placeholders)
        onMain { store.loadThumbnail(name, cached, 192) }
        assertEquals(1, cached.deliveries)
        assertEquals(96, load(store, name, 96).bitmap!!.width)
    }

    @Test fun reusingACardDoesNotDeliverThePreviousImage() {
        val store = ImageStore(isolatedContext())
        val first = capture(store)
        val second = capture(store, 384)
        val (card, observer) = onMain {
            val card = Probe(base)
            val observer = Probe(base)
            store.loadThumbnail(first, card, 192)
            store.loadThumbnail(first, observer, 192)
            store.loadThumbnail(second, card, 192)
            card to observer
        }
        observer.awaitResult(); card.awaitResult()
        assertEquals(96, observer.bitmap!!.height)
        assertEquals(192, card.bitmap!!.height)
        assertEquals(second, onMain { card.tag })
        assertEquals(1, card.deliveries)
    }

    @Test fun releasingOneTargetDoesNotCancelOtherTargetsOrPaintTheOldView() {
        val store = ImageStore(isolatedContext())
        val name = capture(store)
        val (offscreen, visible) = onMain {
            val first = Probe(base)
            val second = Probe(base)
            store.loadThumbnail(name, first, 192)
            store.loadThumbnail(name, second, 192)
            store.clear(first)
            first to second
        }
        visible.awaitResult()
        assertNotNull(visible.bitmap)
        onMain {
            assertNull(offscreen.drawable)
            assertNull(offscreen.tag)
            assertEquals(0, offscreen.deliveries)
            store.loadThumbnail(name, offscreen, 192)
            assertSame(visible.bitmap, offscreen.bitmap)
        }
    }

    @Test fun aBusyDiskWriterDoesNotBlockDecodingOrAccumulateBitmaps() {
        val store = ImageStore(isolatedContext())
        val names = List(9) { capture(store, 384) }
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        AppExecutors.thumbnailWrites.execute {
            entered.countDown()
            release.await(20, TimeUnit.SECONDS)
        }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val probes = onMain { names.map { name -> Probe(base).also { store.loadThumbnail(name, it, 96) } } }
            probes.forEach { it.awaitResult(); assertEquals(96, it.bitmap!!.width) }
            assertEquals(1L, release.count)
            assertTrue(AppExecutors.thumbnailWrites.queue.size <= 3)
            assertFalse(accessedOnMain)
        } finally { release.countDown() }
        awaitDisk { thumbnails.listFiles()?.any { it.extension == "thumb" } == true }
    }

    @Test fun rapidScrapAndRebindKeepsOnlyTheLastTarget() {
        val store = ImageStore(isolatedContext())
        val names = List(6) { capture(store, 384) }
        val last = capture(store, 768)
        val card = onMain {
            Probe(base).also { view ->
                repeat(5) {
                    for (name in names) {
                        store.loadThumbnail(name, view, 192)
                        store.clear(view)
                    }
                }
                store.loadThumbnail(last, view, 192)
            }
        }
        card.awaitResult()
        onMain {
            assertEquals(last, card.tag)
            assertEquals(96, card.bitmap!!.height)
            assertEquals(1, card.deliveries)
            assertEquals(0, card.errors)
        }
    }

    @Test fun failedBackgroundCanBeRetriedOnTheSameView() {
        val store = ImageStore(isolatedContext())
        val view = onMain { Probe(base).also { store.loadInto("recover.img", it) } }
        view.awaitResult()
        assertEquals(1, view.errors)
        assertNull(onMain { view.tag })
        val source = store.file(capture(store))!!
        source.copyTo(File(source.parentFile, "recover.img"))
        onMain {
            view.ready = CountDownLatch(1)
            store.loadInto("recover.img", view)
        }
        view.awaitResult()
        assertEquals("recover.img", onMain { view.tag })
        assertEquals(1, view.deliveries)
    }

    @Test fun missingFileShowsAnErrorAndCanLoadAfterRebinding() {
        val store = ImageStore(isolatedContext())
        val view = load(store, "missing.img")
        assertEquals(1, view.errors)
        assertNull(view.bitmap)
        val source = store.file(capture(store))!!
        source.copyTo(File(source.parentFile, "missing.img"))
        onMain {
            view.ready = CountDownLatch(1)
            store.loadThumbnail("missing.img", view, 192)
        }
        view.awaitResult()
        assertEquals(192, view.bitmap!!.width)
        onMain { store.loadThumbnail(null, view, 192) }
        assertNull(onMain { view.tag })
        assertEquals(1, view.errors)
    }

    @Test fun newMemoryScopeReadsDiskAndRecoversFromABrokenThumbnail() {
        val store = ImageStore(isolatedContext())
        val name = capture(store)
        val original = store.file(name)!!.readBytes()
        load(store, name)
        awaitDisk { thumbnails.listFiles()?.any { it.extension == "thumb" } == true }
        val cached = thumbnails.listFiles()!!.single { it.extension == "thumb" }
        // A small sentinel in this test's cache distinguishes a disk hit from a fresh decode.
        val sentinel = Bitmap.createBitmap(12, 6, Bitmap.Config.ARGB_8888)
        try {
            cached.outputStream().use { assertTrue(sentinel.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { sentinel.recycle() }
        assertEquals(12, load(ImageStore(isolatedContext()), name).bitmap!!.width)
        cached.writeText("broken")
        assertEquals(192, load(ImageStore(isolatedContext()), name).bitmap!!.width)
        awaitDisk { cached.length() > 6 }
        assertArrayEquals(original, store.file(name)!!.readBytes())
    }

    @Test fun diskEvictionLimitsCountAndBytesWithoutRemovingOtherFiles() {
        val store = ImageStore(isolatedContext())
        val name = capture(store)
        val original = store.file(name)!!.readBytes()
        assertTrue(thumbnails.mkdirs())
        val unrelated = File(thumbnails, "keep.img").apply { writeText("keep") }
        repeat(256) {
            File(thumbnails, "${UUID.randomUUID()}-192.thumb").apply { writeText("fixture"); setLastModified(1000L) }
        }
        load(store, name)
        awaitDisk {
            val entries = thumbnails.listFiles()!!.filter { it.extension == "thumb" }
            entries.size == 256 && entries.any { it.length() > 7 }
        }
        val large = File(thumbnails, "${UUID.randomUUID()}-192.thumb")
        RandomAccessFile(large, "rw").use { it.setLength(32L * 1024 * 1024) }
        assertTrue(large.setLastModified(2000L))
        load(store, name, 96)
        awaitDisk { !large.exists() && thumbnails.listFiles()!!.any { it.name.endsWith("-96.thumb") } }
        assertEquals("keep", unrelated.readText())
        assertArrayEquals(original, store.file(name)!!.readBytes())
    }
}
