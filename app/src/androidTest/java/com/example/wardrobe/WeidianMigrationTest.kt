package com.example.wardrobe

import android.graphics.BitmapFactory
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.wardrobe.data.RoomWardrobeStorage
import com.example.wardrobe.data.WardrobeDatabase
import com.example.wardrobe.data.WardrobeStore
import com.example.wardrobe.domain.PaymentCalculator
import com.example.wardrobe.model.PaymentEntry
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.WardrobeState
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID

/** One-time, opt-in import. Normal instrumentation runs must never modify the user's wardrobe. */
@RunWith(AndroidJUnit4::class)
class WeidianMigrationTest {
    // Observe only text and image labels from the foreground Weidian screen during a supervised run.
    @Test fun readCabinetScreen() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("weidian") == "readCabinet")
        val runner = InstrumentationRegistry.getInstrumentation()
        val automation = runner.uiAutomation
        val deadline = android.os.SystemClock.elapsedRealtime() + 15 * 60_000
        var sent = 0L
        var previous = ""
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (android.os.Build.VERSION.SDK_INT >= 33) automation.clearCache()
            val root = automation.rootInActiveWindow
            val rows = org.json.JSONArray()
            fun collect(node: android.view.accessibility.AccessibilityNodeInfo) {
                if (node.packageName?.toString() != "com.koudai.weidian.buyer") return
                val text = node.text?.toString().orEmpty().ifEmpty { node.contentDescription?.toString().orEmpty() }
                if (text.isNotBlank()) {
                    val r = android.graphics.Rect()
                    node.getBoundsInScreen(r)
                    rows.put(org.json.JSONArray().put(text).put(r.left).put(r.top).put(r.right).put(r.bottom)
                        .put(node.className?.toString()?.contains("Image") == true))
                }
                for (i in 0 until node.childCount) node.getChild(i)?.let { collect(it) }
            }
            if (root != null) collect(root)
            val value = rows.toString()
            val now = android.os.SystemClock.elapsedRealtime()
            if (previous != value || now - sent >= 750L) {
                val payload = android.util.Base64.encodeToString(value.toByteArray(), android.util.Base64.NO_WRAP)
                runner.sendStatus(2, android.os.Bundle().apply { putString("cabinet", payload) })
                previous = value
                sent = now
            }
            android.os.SystemClock.sleep(105L)
        }
    }

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val hashPattern = Regex("[a-f0-9]{64}")
    private val expected = listOf(
        Triple("我的汉服呀～", "汉服", 188),
        Triple("我的lo裙呀～", "Lolita", 67),
        Triple("我的lo鞋呀～", "Lo鞋", 16)
    )

    private fun stableId(key: String) = UUID.nameUUIDFromBytes("weidian:$key".toByteArray()).toString()

    private fun File.child(name: String) = File(this, name).also {
        check(it.canonicalFile == it && it.parentFile == this && !Files.isSymbolicLink(it.toPath()))
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private fun File.verify(hash: String) {
        val digest = MessageDigest.getInstance("SHA-256")
        inputStream().buffered().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = input.read(buffer)
                if (count == -1) break
                digest.update(buffer, 0, count)
            }
        }
        check(digest.digest().hex() == hash) { "图片校验失败 $name" }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        check(options.outWidth > 0 && options.outHeight > 0) { "图片尺寸无效 $name" }
        options.inJustDecodeBounds = false
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > 1024)
            options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
        checkNotNull(BitmapFactory.decodeFile(path, options)) { "图片解码失败 $name" }.recycle()
    }

    private fun JSONObject.number(key: String): Long {
        val value = get(key)
        require(value is Int || value is Long) { "需要整数 $key" }
        return (value as Number).toLong().also { require(it >= 0) }
    }

    private fun WardrobeItem.withPayments(row: JSONObject, unit: Long?, quantity: Long): WardrobeItem {
        if (row.isNull("depositCents") && row.isNull("balanceCents")) return this
        val deposit = row.number("depositCents")
        val balance = row.number("balanceCents")
        require(Math.addExact(deposit, balance) == unit) { "定金与尾款合计不等于单价" }
        fun payment(type: String, amount: Long): PaymentEntry {
            val entry = PaymentEntry(id = stableId("payment:$id:$type"), type = type,
                amountCents = Math.multiplyExact(amount, quantity))
            return entry.copy(paid = PaymentCalculator.isPaid(this, entry))
        }
        return copy(payments = listOf(payment("定金", deposit), payment("尾款", balance)))
    }

    private fun prepare(before: WardrobeState, manifest: JSONObject, images: MutableMap<String, String>): WardrobeState {
        check(before.wardrobes.size.toLong() == manifest.number("existingWardrobes"))
        check(before.items.size.toLong() == manifest.number("existingItems"))
        check(before.drafts.size.toLong() == manifest.number("existingDrafts"))
        val cabinets = manifest.getJSONArray("wardrobes")
        check(cabinets.length() == expected.size)
        val incoming = mutableListOf<WardrobeItem>()
        val ids = (before.items + before.drafts).mapTo(mutableSetOf()) { it.id }
        val imported = expected.mapIndexed { cabinetIndex, (name, category, count) ->
            val source = cabinets.getJSONObject(cabinetIndex)
            check(source.get("name") == name && source.get("category") == category)
            val wardrobe = Wardrobe(id = stableId("cabinet:$category"), name = name, category = category,
                order = before.wardrobes.size + cabinetIndex)
            check(before.wardrobes.none { it.id == wardrobe.id || it.name == name }) { "已存在微店衣柜，停止重复导入" }
            val rows = source.getJSONArray("items")
            check(rows.length() == count)
            repeat(count) { index ->
                val row = rows.getJSONObject(index)
                val quantity = row.number("quantity").also { require(it > 0) }
                val unit = if (row.get("unitCents") == JSONObject.NULL) null else row.number("unitCents")
                val notes = row.get("notes") as String
                val details = if (quantity == 1L) notes else listOf(notes,
                    "微店数量 $quantity，单价 ${PaymentCalculator.format(unit)}").filter { it.isNotEmpty() }.joinToString("\n")
                val photos = row.getJSONArray("images")
                check(photos.length() > 0) { "缺少图片 $category $index" }
                val files = List(photos.length()) {
                    val hash = photos.getString(it)
                    require(hashPattern.matches(hash))
                    images.getOrPut(hash) { stableId("photo:$hash") + ".img" }
                }
                val item = WardrobeItem(id = stableId("item:$category:$index"), wardrobeId = wardrobe.id,
                    name = row.get("name") as String, category = category, status = row.get("status") as String,
                    size = row.get("size") as String, shop = row.get("shop") as String, notes = details,
                    priceCents = unit?.let { Math.multiplyExact(it, quantity) },
                    platform = row.get("platform") as String, photos = files, order = index)
                    .withPayments(row, unit, quantity)
                check(ids.add(item.id) && item.name.isNotBlank())
                PaymentCalculator.calculate(item)
                incoming.add(item)
            }
            wardrobe
        }
        check(incoming.groupingBy { it.status }.eachCount() == mapOf("已拥有" to 263, "待发货" to 4, "待补尾款" to 4))
        val files = images.values.toSet()
        check(files.size == images.size && (before.items + before.drafts).none { it.photos.any(files::contains) })
        check(before.wardrobes.none { it.background in files || it.cover in files })
        return before.copy(wardrobes = before.wardrobes + imported, items = before.items + incoming)
    }

    private fun publishPhotos(folder: File, images: Map<String, String>) {
        val target = context.filesDir.canonicalFile.child("wardrobe_images")
        check(target.isDirectory || target.mkdir())
        images.forEach { (hash, name) ->
            val destination = target.child(name)
            if (!destination.exists()) {
                val temp = File.createTempFile("weidian-", ".part", target)
                FileOutputStream(temp).use { output ->
                    folder.child("$hash.img").inputStream().use { it.copyTo(output) }
                    output.fd.sync()
                }
                temp.verify(hash)
                Files.move(temp.toPath(), destination.toPath())
            } else destination.verify(hash)
        }
    }

    private fun append(db: WardrobeDatabase, revision: Long, before: WardrobeState, after: WardrobeState) {
        db.runInTransaction(Runnable {
            val storage = RoomWardrobeStorage(db)
            check(db.wardrobeDao().preferences()?.revision == revision) { "数据库修订号变化" }
            check(storage.open({ error("缺少既有衣柜") }, {}) == before) { "已有数据变动" }
            storage.commit(before, after)
            check(WardrobeStore(context, db).state == after) { "导入回读不一致，事务回滚" }
            check(db.wardrobeDao().preferences()?.revision == revision + 1)
        })
    }

    @Test fun importWardrobes() {
        val args = InstrumentationRegistry.getArguments()
        val mode = args.getString("weidian")
        val key = args.getString("manifestSha256").orEmpty()
        assumeTrue(mode in listOf("preview", "commit") && hashPattern.matches(key))
        val folder = context.cacheDir.canonicalFile.child("weidian-$key")
        val bytes = folder.child("manifest.json").readBytes()
        check(MessageDigest.getInstance("SHA-256").digest(bytes).hex() == key) { "导入清单摘要不匹配" }
        val manifest = JSONObject(bytes.toString(Charsets.UTF_8))
        val revision = manifest.number("revision")
        check(context.getDatabasePath("wardrobe.db").isFile)
        val db = WardrobeDatabase.open(context)
        try {
            check(db.wardrobeDao().preferences()?.revision == revision) { "请重新备份核对已有数据" }
            val before = RoomWardrobeStorage(db).open({ error("已有数据未初始化") }, {})
            val images = mutableMapOf<String, String>()
            val after = prepare(before, manifest, images)
            images.keys.forEach { folder.child("$it.img").verify(it) }
            val trial = Room.inMemoryDatabaseBuilder(context, WardrobeDatabase::class.java).build()
            try {
                RoomWardrobeStorage(trial).open({ before }, {})
                append(trial, 1L, before, after)
            } finally { trial.close() }
            if (mode == "commit") {
                publishPhotos(folder, images)
                append(db, revision, before, after)
            }
        } finally { db.close() }
    }
}
